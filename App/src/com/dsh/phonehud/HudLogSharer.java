package com.dsh.phonehud;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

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
import java.util.List;
import java.util.Locale;

/** Sends the HUD PhoneHUD-*.log files to CarBridge port 19803 after checking its logging state. */
final class HudLogSharer {

    private static final int DEFAULT_LOG_PORT = 19803;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    interface Callback {
        void onProgress(String text);
        void onFinished(boolean ok, String message);
    }

    private HudLogSharer() {
    }

    static void share(final Context context, final Callback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Context app = context.getApplicationContext();
                try {
                    progress(callback, "正在寻找桥接端…");
                    String host = null;
                    int port = DEFAULT_LOG_PORT;
                    List<WifiDiscovery.Device> devices = WifiDiscovery.discover(2500);
                    if (!devices.isEmpty()) {
                        WifiDiscovery.Device device = devices.get(0);
                        host = device.ip;
                        port = device.logPort > 0 ? device.logPort : DEFAULT_LOG_PORT;
                    } else {
                        SharedPreferences prefs = app.getSharedPreferences("hud", Context.MODE_PRIVATE);
                        String saved = prefs.getString("wifiHost", "");
                        if (saved != null && !saved.trim().isEmpty()) host = saved.trim();
                    }
                    if (host == null) {
                        finish(callback, false, "未找到桥接端：请确认车机 CarBridge 已启动、手机和车机在同一 WiFi");
                        return;
                    }
                    progress(callback, "正在询问桥接端日志状态…");
                    String status = queryStatus(host, port);
                    if (!status.startsWith("OK")) {
                        finish(callback, false, status.startsWith("ERR")
                                ? status.substring(3).trim() : "桥接端没有正确响应");
                        return;
                    }
                    List<HudLog.LogFile> files = HudLog.listLogFiles(app);
                    if (files.isEmpty()) {
                        finish(callback, false, "没有可分享的 HUD 日志文件");
                        return;
                    }
                    int index = 0;
                    for (HudLog.LogFile file : files) {
                        index++;
                        progress(callback, "正在备份 HUD 日志 " + index + "/" + files.size()
                                + "：" + file.name);
                        File temp = new File(app.getCacheDir(), "hud-log-share.tmp");
                        MessageDigest digest = MessageDigest.getInstance("SHA-256");
                        long size = copyToFile(app, file.uri, temp, digest);
                        String sha = hex(digest.digest());
                        progress(callback, "正在发送 HUD 日志 " + index + "/" + files.size()
                                + "：" + file.name);
                        sendFile(host, port, file.name, temp, size, sha);
                        //noinspection ResultOfMethodCallIgnored
                        temp.delete();
                    }
                    finish(callback, true, "已分享 " + files.size() + " 个 HUD 日志到桥接端");
                } catch (Throwable t) {
                    String msg = t.getMessage();
                    finish(callback, false, "分享失败：" + (msg == null || msg.trim().isEmpty()
                            ? t.getClass().getSimpleName() : msg));
                }
            }
        }, "hud-log-share").start();
    }

    private static String queryStatus(String host, int port) throws Exception {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(8000);
            OutputStream out = socket.getOutputStream();
            out.write("HUD_LOG_STATUS\n".getBytes(UTF8));
            out.flush();
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), UTF8));
            String line = reader.readLine();
            if (line == null) throw new Exception("桥接端没有返回状态");
            return line;
        } finally {
            try { socket.close(); } catch (Throwable ignored) { }
        }
    }

    private static void sendFile(String host, int port, String name, File file,
                                 long size, String sha) throws Exception {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 5000);
            socket.setSoTimeout(60000);
            OutputStream out = socket.getOutputStream();
            String header = "HUD_LOG_FILE/1\n"
                    + "name64=" + Base64.encodeToString(name.getBytes(UTF8), Base64.NO_WRAP)
                    + "\nsize=" + size + "\nsha256=" + sha + "\n\n";
            out.write(header.getBytes(Charset.forName("US-ASCII")));
            out.flush();
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            } finally {
                try { in.close(); } catch (Throwable ignored) { }
            }
            out.flush();
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), UTF8));
            String response = reader.readLine();
            if (response == null) throw new Exception("桥接端没有返回接收结果");
            if (response.startsWith("OK")) return;
            if (response.startsWith("ERR")) {
                throw new Exception(response.substring(3).trim());
            }
            throw new Exception("桥接端返回：" + response);
        } finally {
            try { socket.close(); } catch (Throwable ignored) { }
        }
    }

    private static long copyToFile(Context app, Uri uri, File target, MessageDigest digest)
            throws Exception {
        InputStream in = app.getContentResolver().openInputStream(uri);
        if (in == null) throw new Exception("无法读取日志文件");
        FileOutputStream out = new FileOutputStream(target);
        long total = 0L;
        try {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
                total += n;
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
        for (byte value : bytes) b.append(String.format(Locale.US, "%02x", value & 0xff));
        return b.toString();
    }

    private static void progress(Callback callback, String text) {
        if (callback != null) callback.onProgress(text);
    }

    private static void finish(Callback callback, boolean ok, String text) {
        if (callback != null) callback.onFinished(ok, text);
    }
}
