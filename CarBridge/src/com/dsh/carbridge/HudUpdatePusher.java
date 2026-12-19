package com.dsh.carbridge;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** Push a PhoneHUD APK from CarBridge to the HUD update receiver. */
public final class HudUpdatePusher {

    public static final int UPDATE_PORT = 19802;
    public static final String HUD_PACKAGE = "com.dsh.phonehud";
    private static final String TAG = "CarBridge";
    private static final long MAX_APK_BYTES = 160L * 1024L * 1024L;
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    public interface Callback {
        void onProgress(String text);
        void onFinished(boolean ok, String message);
    }

    private HudUpdatePusher() {
    }

    public static void push(final Context context, final Uri uri, final Callback callback) {
        if (!BUSY.compareAndSet(false, true)) {
            if (callback != null) callback.onFinished(false, "正在推送另一个更新包");
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                File temp = null;
                try {
                    BridgeLog.log("update", "push start");
                    progress(callback, "正在读取 HUD 更新包…");
                    String displayName = queryName(context, uri);
                    temp = new File(context.getCacheDir(), "hud-update-push.apk");
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    long total = copyToFile(context, uri, temp, digest);
                    if (total <= 0L) throw new Exception("更新包是空文件");
                    String sha = hex(digest.digest());

                    // Fail early for an obviously wrong package. The HUD still does
                    // the authoritative package/signature/version checks.
                    android.content.pm.PackageInfo archive = null;
                    try {
                        archive = context.getPackageManager().getPackageArchiveInfo(
                                temp.getAbsolutePath(), 0);
                    } catch (Throwable ignored) {
                    }
                    if (archive != null && !HUD_PACKAGE.equals(archive.packageName)) {
                        throw new Exception("不是手机端 HUD 安装包（包名 " + archive.packageName + "）");
                    }
                    progress(callback, "已读取 " + formatSize(total) + "，正在连接 HUD…");

                    String host = context.getSharedPreferences("carbridge", Context.MODE_PRIVATE)
                            .getString("phoneIp", "auto");
                    int port = UPDATE_PORT;
                    if (host == null || host.trim().isEmpty() || "auto".equalsIgnoreCase(host.trim())) {
                        progress(callback, "正在搜索手机 HUD…");
                        PhoneDiscovery.Device found = PhoneDiscovery.discover(2000);
                        if (found != null) {
                            host = found.ip;
                            port = found.updatePort > 0 ? found.updatePort : UPDATE_PORT;
                        } else {
                            host = "192.168.43.1";
                        }
                    } else {
                        host = host.trim();
                    }

                    Socket socket = new Socket();
                    try {
                        socket.setTcpNoDelay(true);
                        socket.connect(new InetSocketAddress(host, port), 5000);
                        socket.setSoTimeout(60000);
                        OutputStream out = socket.getOutputStream();
                        String header = "HUD_UPDATE/1\n"
                                + "name64=" + Base64.encodeToString(
                                        (displayName == null ? "HUD-update.apk" : displayName)
                                                .getBytes(Charset.forName("UTF-8")), Base64.NO_WRAP)
                                + "\nsize=" + total
                                + "\nsha256=" + sha + "\n\n";
                        BridgeLog.log("update-tx", header.replace("\n", " "));
                        out.write(header.getBytes(Charset.forName("US-ASCII")));
                        out.flush();
                        progress(callback, "正在推送 HUD 更新包…");
                        long sent = 0L;
                        int lastPercent = -1;
                        FileInputStream in = new FileInputStream(temp);
                        try {
                            byte[] buffer = new byte[64 * 1024];
                            int n;
                            while ((n = in.read(buffer)) != -1) {
                                out.write(buffer, 0, n);
                                sent += n;
                                int percent = (int) (sent * 100L / total);
                                if (percent != lastPercent) {
                                    lastPercent = percent;
                                    progress(callback, "正在推送 HUD 更新包… " + percent + "%");
                                }
                            }
                        } finally {
                            try { in.close(); } catch (Throwable ignored) { }
                        }
                        out.flush();
                        progress(callback, "HUD 正在校验签名与安装包…");
                        BufferedReader reader = new BufferedReader(new InputStreamReader(
                                socket.getInputStream(), Charset.forName("UTF-8")));
                        String response = reader.readLine();
                        if (response == null) throw new Exception("HUD 没有返回校验结果");
                        if (response.startsWith("OK")) {
                            finish(callback, true, "HUD 校验通过，等待手机端确认是否更新");
                        } else if (response.startsWith("ERR")) {
                            finish(callback, false, response.length() > 4
                                    ? response.substring(4).trim() : "HUD 校验失败");
                        } else {
                            finish(callback, false, "HUD 返回：" + response);
                        }
                    } finally {
                        try { socket.close(); } catch (Throwable ignored) { }
                    }
                } catch (Throwable t) {
                    BridgeLog.error("update", "push failed", t);
                    Log.w(TAG, "hud update push failed", t);
                    String msg = t.getMessage();
                    if (msg == null || msg.trim().isEmpty()) {
                        msg = t.getClass().getSimpleName();
                    }
                    finish(callback, false, "推送失败：" + msg);
                } finally {
                    if (temp != null && temp.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                    }
                    BUSY.set(false);
                }
            }
        }, "hud-update-push").start();
    }

    private static String queryName(Context context, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = context.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = cursor.getString(idx);
                    if (name != null && !name.trim().isEmpty()) return name;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Throwable ignored) { }
            }
        }
        return "HUD-update.apk";
    }

    private static long copyToFile(Context context, Uri uri, File target, MessageDigest digest)
            throws Exception {
        InputStream in = context.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法读取所选更新包");
        FileOutputStream out = new FileOutputStream(target);
        long total = 0L;
        try {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > MAX_APK_BYTES) throw new Exception("更新包超过 160 MB");
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
            }
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
            try { out.close(); } catch (Throwable ignored) { }
        }
        return total;
    }

    private static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            b.append(String.format(Locale.US, "%02x", value & 0xff));
        }
        return b.toString();
    }

    private static String formatSize(long bytes) {
        return String.format(Locale.US, "%.2f MB", bytes / 1024f / 1024f);
    }

    private static void progress(Callback callback, String text) {
        BridgeLog.log("update", text);
        if (callback != null) callback.onProgress(text);
    }

    private static void finish(Callback callback, boolean ok, String text) {
        BridgeLog.log("update", (ok ? "OK " : "FAIL ") + text);
        if (callback != null) callback.onFinished(ok, text);
    }
}
