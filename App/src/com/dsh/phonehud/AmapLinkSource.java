package com.dsh.phonehud;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 高德 LinkSDK 数据源：直接绑定高德导出的 AmapLinkService，读取结构化导航数据。
 *
 * 这条路不修改高德 APK，不需要 root，原版/UCAR 签名的高德都能用；
 * 数据来自 Link 的 bizType=113 回调，type=4 是导航帧。
 *
 * 协议参考 fw867/hypercar 的 AmapLinkProbe / LinkEnvelope / LinkJson：
 *   ILinkSdkControl: 1=authenticate 2=execute 3=registerListener 4=unregisterListener
 *   ILinkSdkCallback: 1=onAmapCallback(String) 2=onAmapCallbackWithFd(String, fd)
 */
public class AmapLinkSource {

    private static final String TAG = "HudLink";

    private static final String PKG = "com.autonavi.minimap";
    private static final String SERVICE =
            "com.amap.bundle.wearable.connect.glass.AmapLinkService";
    private static final String ACTION = "com.autonavi.minimap.service.NAVIGATION_SERVICE";
    private static final String CONTROL = "com.amap.linksdk.aidldefine.ILinkSdkControl";
    private static final String CALLBACK = "com.amap.linksdk.aidldefine.ILinkSdkCallback";

    private static final int TX_AUTH = 1;
    private static final int TX_EXECUTE = 2;
    private static final int TX_REGISTER = 3;
    private static final int TX_UNREGISTER = 4;

    private static final int MAX_PAYLOAD = 4 * 1024 * 1024;
    private static final int MAX_STRING = 128 * 1024;

    public interface Listener {
        void onFrame();
    }

    private interface Writer {
        void write(Parcel parcel);
    }

    private final Context context;
    private final HudState state;
    private final Listener listener;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private volatile boolean closed;
    private volatile boolean authenticated;
    private volatile boolean registered;

    private boolean binding;
    private boolean bound;
    private IBinder remote;
    private int sourceUid = -1;
    private int attempts;
    private boolean loggedType4Keys;
    private boolean loggedQueryKeys;
    private final java.util.HashSet<Integer> loggedTypes = new java.util.HashSet<>();

    private final Runnable retry = new Runnable() {
        @Override
        public void run() {
            bind();
        }
    };

    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!closed && !registered) {
                Log.w(TAG, "bind/auth timeout");
                teardown();
                scheduleRetry();
            }
        }
    };

    private final Binder callback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == 0x5f4e5446) { // INTERFACE_TRANSACTION
                if (reply != null) {
                    reply.writeString(CALLBACK);
                }
                return true;
            }
            if (code < 1 || code > 2) {
                return false;
            }
            if (sourceUid > 0 && Binder.getCallingUid() != sourceUid) {
                return false;
            }
            data.enforceInterface(CALLBACK);

            if (code == 1) {
                final String text = data.readString();
                if (authenticated && registered && text != null && text.length() <= MAX_STRING) {
                    try {
                        worker.execute(new Runnable() {
                            @Override
                            public void run() {
                                receive(text);
                            }
                        });
                    } catch (RejectedExecutionException ignored) {
                    }
                }
            } else {
                final String metadata = data.readString();
                final ParcelFileDescriptor fd = data.readInt() != 0
                        ? ParcelFileDescriptor.CREATOR.createFromParcel(data) : null;
                if (fd != null) {
                    try {
                        worker.execute(new Runnable() {
                            @Override
                            public void run() {
                                readFd(metadata, fd);
                            }
                        });
                    } catch (RejectedExecutionException e) {
                        closeQuietly(fd);
                    }
                }
            }
            if (reply != null) {
                reply.writeNoException();
            }
            return true;
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (closed) {
                return;
            }
            binding = false;
            bound = true;
            remote = service;
            Log.d(TAG, "service connected");
            try {
                worker.execute(new Runnable() {
                    @Override
                    public void run() {
                        register(remote);
                    }
                });
            } catch (RejectedExecutionException ignored) {
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.w(TAG, "service disconnected");
            authenticated = false;
            registered = false;
            remote = null;
            bound = false;
            scheduleRetry();
        }

        @Override
        public void onBindingDied(ComponentName name) {
            Log.w(TAG, "binding died");
            teardown();
            scheduleRetry();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            Log.w(TAG, "null binding");
            binding = false;
            bound = false;
            scheduleRetry();
        }
    };

    public AmapLinkSource(Context context, HudState state, Listener listener) {
        this.context = context.getApplicationContext();
        this.state = state;
        this.listener = listener;
    }

    public void start() {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!closed && (bound || binding)) {
                    return;
                }
                closed = false;
                attempts = 0;
                resolveUid();
                bind();
            }
        });
    }

    public void stop() {
        main.post(new Runnable() {
            @Override
            public void run() {
                closed = true;
                main.removeCallbacks(retry);
                main.removeCallbacks(watchdog);
                teardown();
            }
        });
    }

    public void destroy() {
        stop();
        worker.shutdownNow();
    }

    private void resolveUid() {
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(PKG, 0);
            sourceUid = info.uid;
            Log.d(TAG, "map uid=" + sourceUid);
        } catch (Throwable t) {
            sourceUid = -1;
            Log.w(TAG, "map not visible: " + t.getClass().getSimpleName());
        }
    }

    private void bind() {
        if (closed || bound || binding) {
            return;
        }
        if (sourceUid < 0) {
            resolveUid();
            if (sourceUid < 0) {
                scheduleRetry();
                return;
            }
        }
        main.removeCallbacks(watchdog);
        Intent intent = new Intent(ACTION);
        intent.setComponent(new ComponentName(PKG, SERVICE));
        try {
            binding = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            binding = false;
            Log.w(TAG, "bind failed: " + t.getClass().getSimpleName());
        }
        Log.d(TAG, "bind=" + binding + " attempt=" + attempts);
        if (binding) {
            main.postDelayed(watchdog, 10000);
        } else {
            scheduleRetry();
        }
    }

    private void scheduleRetry() {
        if (closed) {
            return;
        }
        attempts++;
        if (attempts > 8) {
            Log.w(TAG, "give up after 8 attempts; open Amap first / allow 关联启动");
            return;
        }
        long delay = Math.min(15000L, 2000L * attempts);
        main.removeCallbacks(retry);
        main.postDelayed(retry, delay);
        Log.d(TAG, "retry in " + delay + "ms");
    }

    private void teardown() {
        main.removeCallbacks(watchdog);
        if (remote != null && registered) {
            try {
                final IBinder svc = remote;
                worker.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Parcel rep = call(svc, TX_UNREGISTER, new Writer() {
                                @Override
                                public void write(Parcel parcel) {
                                    parcel.writeStrongBinder(callback);
                                }
                            });
                            rep.recycle();
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } catch (RejectedExecutionException ignored) {
            }
        }
        if (bound) {
            try {
                context.unbindService(connection);
            } catch (Throwable ignored) {
            }
        }
        bound = false;
        binding = false;
        registered = false;
        authenticated = false;
        remote = null;
    }

    private void register(IBinder service) {
        if (closed || service == null) {
            return;
        }
        try {
            String descriptor = service.getInterfaceDescriptor();
            if (!CONTROL.equals(descriptor)) {
                Log.w(TAG, "unexpected descriptor=" + descriptor);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        teardown();
                        scheduleRetry();
                    }
                });
                return;
            }

            Parcel authReply = call(service, TX_AUTH, null);
            String authText;
            try {
                authText = authReply.readString();
            } finally {
                authReply.recycle();
            }
            JSONObject auth = new JSONObject(authText == null ? "{}" : authText);
            boolean ok = "success".equals(auth.optString("status"));
            Log.d(TAG, "authenticate=" + (ok ? "success" : "not-success")
                    + " code=" + auth.optInt("errorCode", 0));
            if (!ok) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        teardown();
                        scheduleRetry();
                    }
                });
                return;
            }
            authenticated = true;

            Parcel regReply = call(service, TX_REGISTER, new Writer() {
                @Override
                public void write(Parcel parcel) {
                    parcel.writeStrongBinder(callback);
                }
            });
            boolean accepted;
            try {
                accepted = regReply.readInt() != 0;
            } finally {
                regReply.recycle();
            }
            registered = accepted;
            Log.d(TAG, "registered=" + accepted);
            if (!accepted) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        teardown();
                        scheduleRetry();
                    }
                });
                return;
            }
            attempts = 0;
            main.removeCallbacks(watchdog);

            String token = "";
            JSONObject data = auth.optJSONObject("data");
            if (data != null) {
                token = data.optString("token", "");
            }
            if (!token.isEmpty()) {
                execute(service, 7, token);
                execute(service, 5, token);
            }
        } catch (Throwable t) {
            Log.w(TAG, "register error: " + t.getClass().getSimpleName());
            main.post(new Runnable() {
                @Override
                public void run() {
                    teardown();
                    scheduleRetry();
                }
            });
        }
    }

    private void execute(IBinder service, int cmd, String token) {
        try {
            JSONObject request = new JSONObject();
            request.put("cmd", cmd);
            request.put("requestId", (int) (System.nanoTime() % 900000 + 100000));
            request.put("token", token);
            request.put("sessionId", "phonehud-" + cmd);
            final String text = request.toString();
            Parcel reply = call(service, TX_EXECUTE, new Writer() {
                @Override
                public void write(Parcel parcel) {
                    parcel.writeString(text);
                }
            });
            String result;
            try {
                result = reply.readString();
            } finally {
                reply.recycle();
            }
            JSONObject json = new JSONObject(result == null ? "{}" : result);
            Log.d(TAG, "cmd=" + cmd + " status=" + json.optString("status")
                    + " error=" + json.optInt("errorCode", 0)
                    + " keys=" + (loggedQueryKeys ? "" : keys(json))
                    + " len=" + (result == null ? 0 : result.length()));
            loggedQueryKeys = true;
        } catch (Throwable t) {
            Log.w(TAG, "cmd=" + cmd + " failed: " + t.getClass().getSimpleName());
        }
    }

    private Parcel call(IBinder service, int code, Writer writer) throws Exception {
        Parcel request = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            request.writeInterfaceToken(CONTROL);
            if (writer != null) {
                writer.write(request);
            }
            if (!service.transact(code, request, reply, 0)) {
                throw new IllegalStateException("transact " + code + " returned false");
            }
            reply.readException();
            return reply;
        } catch (Throwable t) {
            reply.recycle();
            throw t;
        } finally {
            request.recycle();
        }
    }

    private void readFd(String metadata, ParcelFileDescriptor fd) {
        try {
            JSONObject descriptor = new JSONObject(metadata == null ? "{}" : metadata);
            long expected = descriptor.optLong("dataLength", -1);
            InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) >= 0) {
                if (out.size() + n > MAX_PAYLOAD) {
                    throw new IllegalStateException("payload too large");
                }
                out.write(buffer, 0, n);
            }
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            if (expected > 0 && text.length() != expected) {
                Log.w(TAG, "fd length mismatch expected=" + expected + " got=" + text.length());
            }
            receive(text);
        } catch (Throwable t) {
            Log.w(TAG, "fd payload error: " + t.getClass().getSimpleName());
        } finally {
            closeQuietly(fd);
        }
    }

    private void receive(String raw) {
        try {
            String text = decodeEnvelope(raw);
            if (text == null) {
                Log.w(TAG, "envelope invalid len=" + (raw == null ? 0 : raw.length()));
                return;
            }
            JSONObject root = new JSONObject(text);
            if (root.optInt("bizType", 0) != 113) {
                return;
            }
            JSONArray items = asArray(root.opt("datas"));
            if (items == null) {
                int type = root.optInt("type", -1);
                JSONObject data = asObject(root.opt("data"));
                handleItem(type, data);
                return;
            }
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                handleItem(item.optInt("type", -1), asObject(item.opt("data")));
            }
        } catch (Throwable t) {
            Log.w(TAG, "receive error: " + t.getClass().getSimpleName());
        }
    }

    private void handleItem(int type, JSONObject data) {
        if (data != null && loggedTypes.add(type)) {
            Log.d(TAG, "type=" + type + " keys=" + keys(data));
        }
        useSpeed(data);
        if (type == 4) {
            if (data == null) {
                return;
            }
            if (!loggedType4Keys) {
                loggedType4Keys = true;
                Log.d(TAG, "type4 keys=" + keys(data)
                        + " curLinkSpeed=" + data.opt("curLinkSpeed")
                        + " linkSpeed=" + data.opt("linkSpeed")
                        + " speedLimit=" + data.opt("speedLimit")
                        + " limitedSpeed=" + data.opt("limitedSpeed")
                        + " speed=" + data.opt("speed")
                        + " gpsSpeed=" + data.opt("gpsSpeed")
                        + " curSpeed=" + data.opt("curSpeed")
                        + " carSpeed=" + data.opt("carSpeed")
                        + " velocity=" + data.opt("velocity"));
            }
            int icon = data.optInt("curManeuverID", -1);
            if (icon >= 0) {
                state.maneuver = mapManeuver(icon);
            }
            int segment = data.optInt("segmentRemainDist", -1);
            if (segment >= 0) {
                state.distanceM = segment;
            }
            String nextRoad = data.optString("nextRouteName", "");
            String curRoad = data.optString("curRouteName", "");
            if (nextRoad != null && !nextRoad.isEmpty()) {
                state.road = nextRoad;
            } else if (curRoad != null && !curRoad.isEmpty()) {
                state.road = curRoad;
            }
            state.next = "";
            int routeDistance = data.optInt("routeRemainDist", -1);
            if (routeDistance >= 0) {
                state.remainKm = routeDistance / 1000f;
            }
            int routeTime = data.optInt("routeRemainTime", -1);
            if (routeTime > 0) {
                state.etaMin = Math.max(1, Math.round(routeTime / 60f));
            }
            int limit = data.optInt("speedLimit",
                    data.optInt("limitedSpeed", data.optInt("maxSpeed", -1)));
            if (limit > 0) {
                state.limit = limit;
                state.limitKnown = true;
            }
            state.source = "link";
            state.demo = false;
            state.navLinked = true;
            state.trafficKm = null;
            state.incident = "";
            state.lastLinkFrameMs = SystemClock.elapsedRealtime();
            if (listener != null) {
                listener.onFrame();
            }
            Log.d(TAG, "nav icon=" + icon + " seg=" + segment
                    + " roadLen=" + (state.road == null ? 0 : state.road.length())
                    + " remain=" + state.remainKm + " eta=" + state.etaMin);
        } else if (type == 100 || type == 200) {
            state.navLinked = false;
            state.linkSpeedValid = false;
            if (listener != null) {
                listener.onFrame();
            }
            Log.d(TAG, "nav end type=" + type);
        }
    }

    /**
     * 高德 Link 如果带车辆速度，优先用高德速度；单位用 GPS 速度做参照自动判断 km/h 还是 m/s。
     */
    private void useSpeed(JSONObject data) {
        if (data == null) {
            return;
        }
        float raw = optFloat(data, "speed");
        if (raw <= 0f) {
            raw = optFloat(data, "gpsSpeed");
        }
        if (raw <= 0f) {
            raw = optFloat(data, "curSpeed");
        }
        if (raw <= 0f) {
            raw = optFloat(data, "carSpeed");
        }
        if (raw <= 0f) {
            raw = optFloat(data, "vehicleSpeed");
        }
        if (raw <= 0f) {
            raw = optFloat(data, "realSpeed");
        }
        if (raw <= 0f) {
            raw = optFloat(data, "velocity");
        }
        if (raw <= 0f || raw > 300f) {
            return;
        }
        float kmh = raw;
        float gps = state.gpsSpeedKmh;
        if (gps > 5f) {
            // 高德 Link 可能用 m/s；和 GPS 的 km/h 比一下，哪种单位更接近就用哪种
            float asKmh = Math.abs(raw - gps);
            float asMs = Math.abs(raw * 3.6f - gps);
            if (asMs < asKmh) {
                kmh = raw * 3.6f;
            }
        }
        if (kmh <= 0f || kmh > 300f) {
            return;
        }
        state.linkSpeedKmh = kmh;
        state.lastLinkSpeedMs = SystemClock.elapsedRealtime();
        state.linkSpeedValid = true;
        state.speedKmh = kmh;
    }

    private static float optFloat(JSONObject data, String key) {
        try {
            Object value = data.opt(key);
            if (value instanceof Number) {
                return ((Number) value).floatValue();
            }
            if (value instanceof String) {
                return Float.parseFloat((String) value);
            }
        } catch (Throwable ignored) {
        }
        return 0f;
    }

    private static JSONArray asArray(Object value) {
        try {
            if (value instanceof JSONArray) {
                return (JSONArray) value;
            }
            if (value instanceof String) {
                String text = ((String) value).trim();
                if (text.startsWith("%")) {
                    text = URLDecoder.decode(text, "UTF-8");
                }
                Object parsed = new JSONTokener(text).nextValue();
                if (parsed instanceof JSONArray) {
                    return (JSONArray) parsed;
                }
                if (parsed instanceof String) {
                    return asArray(parsed);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static JSONObject asObject(Object value) {
        if (value instanceof JSONObject) {
            return (JSONObject) value;
        }
        if (value instanceof String) {
            return objectValue((String) value);
        }
        return null;
    }

    private static JSONObject objectValue(String raw) {
        try {
            String text = raw.trim();
            for (int i = 0; i < 4; i++) {
                if (text.startsWith("%7B") || text.startsWith("%22") || text.startsWith("%5B")) {
                    text = URLDecoder.decode(text, "UTF-8");
                }
                Object value = new JSONTokener(text).nextValue();
                if (value instanceof JSONObject) {
                    return (JSONObject) value;
                }
                if (value instanceof String) {
                    String next = ((String) value).trim();
                    if (next.equals(text)) {
                        return null;
                    }
                    text = next;
                } else {
                    return null;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Link 回调可能是明文 JSON，也可能是 AES-GCM 信封：
     * int idSize + id + int keySize + key + 12B nonce + ciphertext，AAD=id。
     */
    private static String decodeEnvelope(String raw) {
        try {
            String content = raw == null ? "" : raw.trim();
            if (content.startsWith("{")) {
                JSONObject json = new JSONObject(content);
                if (!json.optBoolean("encrypted", false)) {
                    return content;
                }
                content = json.getString("content");
            }
            byte[] bytes = Base64.decode(content.replaceAll("\\s", ""), Base64.DEFAULT);
            if (bytes.length < 36 || bytes.length > MAX_PAYLOAD) {
                return null;
            }
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            int idSize = buffer.getInt();
            if (idSize < 1 || idSize > 99 || buffer.remaining() < idSize + 4) {
                return null;
            }
            byte[] id = new byte[idSize];
            buffer.get(id);
            int keySize = buffer.getInt();
            if (!(keySize == 16 || keySize == 24 || keySize == 32)
                    || buffer.remaining() < keySize + 28) {
                return null;
            }
            byte[] key = new byte[keySize];
            buffer.get(key);
            byte[] nonce = new byte[12];
            buffer.get(nonce);
            byte[] cipherText = new byte[buffer.remaining()];
            buffer.get(cipherText);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            cipher.updateAAD(id);
            String plain = new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
            JSONObject object = new JSONObject(plain);
            if (object.length() == 1 && object.has("data")
                    && object.opt("data") instanceof String) {
                return object.getString("data");
            }
            return plain;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String keys(JSONObject object) {
        StringBuilder builder = new StringBuilder();
        java.util.Iterator<String> iterator = object.keys();
        while (iterator.hasNext()) {
            if (builder.length() > 0) {
                builder.append(',');
            }
            builder.append(iterator.next());
        }
        return builder.toString();
    }

    private static void closeQuietly(ParcelFileDescriptor fd) {
        try {
            fd.close();
        } catch (Throwable ignored) {
        }
    }

    private static String mapManeuver(int icon) {
        switch (icon) {
            case 0x02: // TurnLeft
            case 0x06: // TurnHardLeft
            case 0x11: // EntryLeftRing
            case 0x12: // LeaveLeftRing
            case 0x19: // EntryLeftRingLeft
                return "left";
            case 0x04: // SlightLeft
                return "keep_left";
            case 0x03: // TurnRight
            case 0x07: // TurnHardRight
            case 0x15: // EntryRingLeft
            case 0x16: // EntryRingRight
            case 0x1a: // EntryLeftRingRight
                return "right";
            case 0x05: // SlightRight
                return "keep_right";
            case 0x08: // UTurn
            case 0x1c: // EntryLeftRingUTurn
                return "uturn";
            default:
                return "straight";
        }
    }
}
