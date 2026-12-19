package com.dsh.phonehud;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Receives an HUD APK over TCP from CarBridge, verifies it, then asks the
 * Activity to show the user an install-choice dialog.
 */
public final class HudUpdateServer {

    public static final int PORT = 19802;
    private static final String TAG = "HudUpdate";
    private static final long MAX_APK_BYTES = 160L * 1024L * 1024L;
    private static final String HEADER = "HUD_UPDATE/1";
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public interface Listener {
        void onUpdateReady(File file, PackageInfo info);
        void onUpdateRejected(String reason);
    }

    private final Context context;
    private final Listener listener;
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private volatile boolean running;
    private ServerSocket server;
    private Thread thread;

    public HudUpdateServer(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() { acceptLoop(); }
        }, "hud-update-server");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (server != null) {
            try { server.close(); } catch (Throwable ignored) { }
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void acceptLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(PORT));
            server = ss;
            Log.i(TAG, "listening on " + PORT);
            while (running) {
                final Socket socket = ss.accept();
                if (!running) {
                    closeQuietly(socket);
                    break;
                }
                new Thread(new Runnable() {
                    @Override
                    public void run() { handleConnection(socket); }
                }, "hud-update-client").start();
            }
        } catch (Throwable t) {
            if (running) Log.w(TAG, "accept: " + t.getClass().getSimpleName());
        }
    }

    private void handleConnection(Socket socket) {
        if (!busy.compareAndSet(false, true)) {
            send(socket, "ERR 正在接收另一个更新包");
            closeQuietly(socket);
            return;
        }
        File tmp = new File(updateDir(), "PhoneHUD-update.tmp.apk");
        try {
            socket.setSoTimeout(60000);
            InputStream in = socket.getInputStream();
            String first = readLine(in);
            if (!HEADER.equals(first)) throw new Exception("更新协议不匹配");
            String name = "HUD-update.apk";
            long size = -1L;
            String sha = "";
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                if (line.startsWith("name64=")) {
                    try {
                        name = new String(Base64.decode(
                                line.substring("name64=".length()), Base64.DEFAULT), UTF8);
                    } catch (Throwable ignored) { }
                } else if (line.startsWith("size=")) {
                    try { size = Long.parseLong(line.substring(5).trim()); }
                    catch (Throwable ignored) { size = -1L; }
                } else if (line.startsWith("sha256=")) {
                    sha = line.substring(7).trim();
                }
            }
            if (size <= 0L || size > MAX_APK_BYTES) throw new Exception("更新包大小无效");
            if (!sha.matches("[a-fA-F0-9]{64}")) throw new Exception("缺少 SHA-256 校验值");

            File dir = updateDir();
            if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建更新目录");
            if (tmp.exists()) tmp.delete();
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buffer = new byte[64 * 1024];
                long remaining = size;
                while (remaining > 0L) {
                    int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                    if (n < 0) throw new Exception("更新包传输中断");
                    digest.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                    remaining -= n;
                }
                out.flush();
            } finally {
                try { out.close(); } catch (Throwable ignored) { }
            }
            String actualSha = hex(digest.digest());
            if (!actualSha.equalsIgnoreCase(sha)) throw new Exception("更新包 SHA-256 不一致");

            PackageManager pm = context.getPackageManager();
            int signFlags = PackageManager.GET_SIGNATURES;
            if (Build.VERSION.SDK_INT >= 28) {
                signFlags |= PackageManager.GET_SIGNING_CERTIFICATES;
            }
            PackageInfo current = pm.getPackageInfo(context.getPackageName(), signFlags);
            PackageInfo archive = pm.getPackageArchiveInfo(tmp.getAbsolutePath(), signFlags);
            if (archive == null) throw new Exception("不是有效的 APK 安装包");
            if (!context.getPackageName().equals(archive.packageName)) {
                throw new Exception("不是手机端 HUD 安装包（包名 " + archive.packageName + "）");
            }
            if (archive.versionCode < current.versionCode) {
                throw new Exception("版本低于当前 HUD，不能降级");
            }
            if (!sameSignatures(signatures(current), signatures(archive))) {
                throw new Exception("APK 签名与当前 HUD 不一致");
            }

            File target = new File(dir, "PhoneHUD-update.apk");
            if (target.exists()) target.delete();
            if (!tmp.renameTo(target)) throw new Exception("保存更新包失败");
            String version = archive.versionName == null ? String.valueOf(archive.versionCode)
                    : archive.versionName;
            send(socket, "OK " + version);
            if (listener != null) listener.onUpdateReady(target, archive);
        } catch (Throwable t) {
            String reason = t.getMessage();
            if (reason == null || reason.trim().isEmpty()) {
                reason = t.getClass().getSimpleName();
            }
            if (tmp.exists()) tmp.delete();
            send(socket, "ERR " + reason.replace('\n', ' '));
            if (listener != null) listener.onUpdateRejected(reason);
        } finally {
            busy.set(false);
            closeQuietly(socket);
        }
    }

    private File updateDir() {
        return new File(context.getCacheDir(), "updates");
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 8192) throw new IOException("更新请求头过大");
        }
        if (c == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), UTF8);
    }

    private static Signature[] signatures(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28 && info != null && info.signingInfo != null) {
            Signature[] signers = info.signingInfo.getApkContentsSigners();
            if (signers != null && signers.length > 0) return signers;
        }
        return info == null ? null : info.signatures;
    }

    private static boolean sameSignatures(Signature[] a, Signature[] b) throws Exception {
        if (a == null || b == null || a.length == 0 || b.length == 0) return false;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        Set<String> left = new HashSet<>();
        for (Signature signature : a) {
            digest.reset();
            left.add(hex(digest.digest(signature.toByteArray())));
        }
        Set<String> right = new HashSet<>();
        for (Signature signature : b) {
            digest.reset();
            right.add(hex(digest.digest(signature.toByteArray())));
        }
        return left.equals(right);
    }

    private static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            b.append(String.format(Locale.US, "%02x", value & 0xff));
        }
        return b.toString();
    }

    private static void send(Socket socket, String line) {
        try {
            OutputStream out = socket.getOutputStream();
            out.write((line + "\n").getBytes(UTF8));
            out.flush();
        } catch (Throwable ignored) {
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try { socket.close(); } catch (Throwable ignored) { }
        }
    }
}
