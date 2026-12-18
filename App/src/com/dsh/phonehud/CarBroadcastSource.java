package com.dsh.phonehud;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 接收高德车机版协议广播（AUTONAVI_STANDARD_BROADCAST_SEND / KEY_TYPE=10001）。
 * 数据来源可以是官方高德车机版，也可以是本项目的改包高德。
 */
public class CarBroadcastSource {

    public static final String ACTION = "AUTONAVI_STANDARD_BROADCAST_SEND";
    private static final String TAG = "HudCar";

    public interface Listener {
        void onFrame();
    }

    private final Context context;
    private final HudState state;
    private final Listener listener;
    private boolean registered;
    private File captureFile;
    private FileOutputStream captureOut;
    private long captureBytes;
    private static final long MAX_CAPTURE = 2L * 1024L * 1024L;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            handle(intent);
        }
    };

    public CarBroadcastSource(Context context, HudState state, Listener listener) {
        this.context = context;
        this.state = state;
        this.listener = listener;
    }

    public boolean isRegistered() {
        return registered;
    }

    public void start() {
        if (registered) {
            return;
        }
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            context.registerReceiver(receiver, filter);
        }
        registered = true;
        Log.d(TAG, "receiver registered");
    }

    public void stop() {
        if (!registered) {
            return;
        }
        try {
            context.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
        registered = false;
        try {
            if (captureOut != null) {
                captureOut.close();
            }
        } catch (Throwable ignored) {
        }
        captureOut = null;
    }

    public File getCaptureFile() {
        return captureFile;
    }

    private void capture(Intent intent, int type) {
        try {
            if (captureOut == null) {
                File dir = context.getExternalFilesDir("capture");
                if (dir == null) {
                    return;
                }
                if (!dir.exists() && !dir.mkdirs()) {
                    return;
                }
                captureFile = new File(dir, "car-"
                        + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date())
                        + ".jsonl");
                captureOut = new FileOutputStream(captureFile, true);
                captureBytes = 0L;
            }
            if (captureBytes > MAX_CAPTURE) {
                return;
            }
            JSONObject object = new JSONObject();
            object.put("t", System.currentTimeMillis());
            object.put("key", type);
            JSONObject extras = new JSONObject();
            Bundle bundle = intent.getExtras();
            if (bundle != null) {
                for (String key : bundle.keySet()) {
                    extras.put(key, String.valueOf(bundle.get(key)));
                }
            }
            object.put("extras", extras);
            byte[] line = (object.toString() + "\n").getBytes("UTF-8");
            captureOut.write(line);
            captureOut.flush();
            captureBytes += line.length;
        } catch (Throwable t) {
            Log.w(TAG, "capture failed", t);
        }
    }

    private void handle(Intent intent) {
        try {
            int type = getInt(intent, "KEY_TYPE");
            capture(intent, type);
            if (type == 60073) {
                BridgeFrameParser.parseLightsFromIntent(intent, state);
                return;
            }
            if (type == 13011) {
                BridgeFrameParser.parseTmcFromIntent(intent, state);
                return;
            }
            if (type == 13012) {
                BridgeFrameParser.parseLanesFromIntent(intent, state);
                return;
            }
            if (type == 10019) {
                BridgeFrameParser.parseNavStateFromIntent(intent, state);
                return;
            }
            if (type != 10001) {
                if (type == 13011 || type == 13012 || type == 60073) {
                    Log.d(TAG, "extra frame type=" + type);
                }
                return;
            }
            long now = SystemClock.elapsedRealtime();
            state.source = "car";
            state.demo = false;
            state.navLinked = true;
            state.lastCarFrameMs = now;
            state.lastNavFrameMs = now;
            state.navEndPendingMs = 0L;

            state.lastIcon = getInt(intent, "ICON");
            state.lastNewIcon = getInt(intent, "NEW_ICON");
            int icon = state.lastNewIcon;
            if (icon == 0) {
                icon = state.lastIcon;
            }
            String exitName = getString(intent, "EXIT_NAME_INFO");
            String exitDir = getString(intent, "EXIT_DIRECTION_INFO");
            state.lastExitName = exitName;
            state.lastExitDir = exitDir;
            if (icon == 0) {
                state.cruise = true;
                state.lastCruiseFrameMs = now;
                state.cruiseHoldUntilMs = now + 10000L;
            } else if (now > state.cruiseHoldUntilMs) {
                state.cruise = false;
            }
            boolean exit = !exitName.isEmpty() || !exitDir.isEmpty();
            boolean exitLeft = exitDir.contains("左")
                    || exitDir.toLowerCase().contains("left");
            state.maneuver = exit ? (exitLeft ? "exit_left" : "exit_right")
                    : mapIcon(icon);
            state.distanceM = getInt(intent, "SEG_REMAIN_DIS");

            String next = getString(intent, "NEXT_ROAD_NAME");
            String cur = getString(intent, "CUR_ROAD_NAME");
            state.currentRoad = cur;
            state.road = next.isEmpty() ? cur : next;
            if (exit) {
                if (!exitName.isEmpty()) {
                    state.road = exitName;
                }
                state.next = "";
            }
            state.lastRoad = state.road;

            String nextNext = getString(intent, "NEXT_NEXT_ROAD_NAME");
            state.next = nextNext.isEmpty() ? "" : "然后 " + nextNext;
            if (exit) {
                state.next = "";
            }

            int routeDis = getInt(intent, "ROUTE_REMAIN_DIS");
            state.remainKm = routeDis / 1000f;
            int routeTime = getInt(intent, "ROUTE_REMAIN_TIME");
            state.etaMin = Math.max(1, Math.round(routeTime / 60f));

            int limit = getInt(intent, "LIMITED_SPEED");
            if (limit > 0) {
                state.limit = limit;
                state.limitKnown = true;
            }
            int curSpeed = getInt(intent, "CUR_SPEED");
            if (curSpeed >= 0 && curSpeed < 300) {
                // 只存车机速度，由 MainActivity 的 ticker 统一选显示来源
                state.carSpeedKmh = curSpeed;
                state.carSpeedValid = true;
                state.lastCarSpeedMs = now;
                if (curSpeed > 0) {
                    state.lastNonZeroCarSpeedMs = now;
                }
            }
            int camera = getInt(intent, "CAMERA_DIST");
            if (camera > 0) {
                state.cameraDistM = camera;
            }

            // 车机广播没有事故文字；TMC 由 13011 单独更新，不能在这里清空
            state.incident = "";

            Log.d(TAG, "frame icon=" + icon + " seg=" + state.distanceM
                    + " road=" + state.road + " remain=" + state.remainKm
                    + " eta=" + state.etaMin);

            if (listener != null) {
                listener.onFrame();
            }
        } catch (Throwable t) {
            Log.w(TAG, "bad frame", t);
        }
    }

    private static Object extra(Intent intent, String key) {
        Bundle b = intent.getExtras();
        return b == null ? null : b.get(key);
    }

    private static int getInt(Intent intent, String key) {
        Object o = extra(intent, key);
        if (o instanceof Number) {
            return ((Number) o).intValue();
        }
        if (o != null) {
            try {
                return Integer.parseInt(String.valueOf(o));
            } catch (Throwable ignored) {
            }
            try {
                return Math.round(Float.parseFloat(String.valueOf(o)));
            } catch (Throwable ignored) {
            }
        }
        return 0;
    }

    private static String getString(Intent intent, String key) {
        Object o = extra(intent, key);
        return o == null ? "" : String.valueOf(o);
    }

    static String mapIcon(int icon) {
        // 高德车机版新版广播码表（Navi-Link 实测）：
        // 2 左转 / 3 右转 / 4 左前方 / 5 右前方 / 8 掉头 / 9 直行
        // 10 途经点 / 11 进入匝道 / 12 驶出匝道 / 15 到达
        switch (icon) {
            case 1:
            case 2:
                return "left";
            case 3:
                return "right";
            case 4:
                return "keep_left";
            case 5:
                return "keep_right";
            case 8:
                return "uturn";
            case 11:
                return "ramp_in";
            case 12:
                return "exit_right";
            case 9:
            case 10:
            case 15:
            default:
                return "straight";
        }
    }
}
