package com.dsh.carbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Session file logger. Enabled and configured from the 设置 page. */
public final class BridgeLog {

    private static final String TAG = "CarBridge";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final long MAX_FILE_BYTES = 8L * 1024L * 1024L;
    private static final Object LOCK = new Object();
    private static Context appContext;
    private static OutputStream stream;
    private static Uri fileUri;
    private static String baseName;
    private static int fileIndex;
    private static long fileBytes;

    private BridgeLog() {
    }

    /** Creates a new per-session log in the currently selected SAF folder. */
    static boolean attach(Context context) {
        synchronized (LOCK) {
            closeLocked();
            appContext = context.getApplicationContext();
            SharedPreferences prefs = appContext.getSharedPreferences(
                    "carbridge", Context.MODE_PRIVATE);
            if (!prefs.getBoolean("loggingEnabled", false)) {
                return false;
            }
            String raw = prefs.getString("logTreeUri", "");
            if (raw == null || raw.trim().isEmpty()) {
                return false;
            }
            Uri tree = Uri.parse(raw);
            if (!hasWritePermission(appContext, tree)) {
                return false;
            }
            try {
                baseName = "CarBridge-" + new SimpleDateFormat(
                        "yyyyMMdd-HHmmss", Locale.US).format(new Date());
                fileIndex = 1;
                boolean ok = openFileLocked(tree);
                if (ok) {
                    Log.d(TAG, "log file created " + fileUri);
                    writeHeaderLocked();
                }
                return ok;
            } catch (Throwable t) {
                Log.w(TAG, "log attach failed", t);
                closeLocked();
                return false;
            }
        }
    }

    static String receiveBlockReason(Context context) {
        Context app = context.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences("carbridge", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("loggingEnabled", false)) {
            return "桥接端未开启日志获取";
        }
        String raw = prefs.getString("logTreeUri", "");
        if (raw == null || raw.trim().isEmpty()) {
            return "桥接端未选择日志保存目录";
        }
        if (!hasWritePermission(app, Uri.parse(raw))) {
            return "桥接端日志目录无写入权限";
        }
        return null;
    }

    static String saveHudLog(Context context, String name, long size, InputStream in, String sha)
            throws Exception {
        Context app = context.getApplicationContext();
        String blocked = receiveBlockReason(app);
        if (blocked != null) throw new Exception(blocked);
        if (name == null || !name.startsWith("PhoneHUD-") || !name.endsWith(".log")
                || name.contains("/") || name.contains("\\") || name.length() > 120) {
            throw new Exception("非法 HUD 日志文件名");
        }
        if (size <= 0L || size > 160L * 1024L * 1024L) {
            throw new Exception("HUD 日志大小无效");
        }
        if (sha == null || !sha.matches("[a-fA-F0-9]{64}")) {
            throw new Exception("缺少 HUD 日志 SHA-256");
        }
        SharedPreferences prefs = app.getSharedPreferences("carbridge", Context.MODE_PRIVATE);
        Uri tree = Uri.parse(prefs.getString("logTreeUri", ""));
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree,
                DocumentsContract.getTreeDocumentId(tree));
        Uri created = DocumentsContract.createDocument(
                app.getContentResolver(), parent, "text/plain", name);
        if (created == null) throw new Exception("无法创建 HUD 日志文件");
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (OutputStream out = app.getContentResolver().openOutputStream(created, "w")) {
            if (out == null) throw new Exception("无法写入 HUD 日志");
            byte[] buffer = new byte[64 * 1024];
            long remaining = size;
            while (remaining > 0L) {
                int n = in.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                if (n < 0) throw new Exception("HUD 日志传输中断");
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
                remaining -= n;
            }
            out.flush();
        } catch (Throwable t) {
            try { DocumentsContract.deleteDocument(app.getContentResolver(), created); }
            catch (Throwable ignored) { }
            if (t instanceof Exception) throw (Exception) t;
            throw new Exception(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
        }
        String actual = hex(digest.digest());
        if (!actual.equalsIgnoreCase(sha)) {
            try { DocumentsContract.deleteDocument(app.getContentResolver(), created); }
            catch (Throwable ignored) { }
            throw new Exception("HUD 日志 SHA-256 不一致");
        }
        return name;
    }

    static boolean isAttached() {
        synchronized (LOCK) {
            return stream != null;
        }
    }

    static void detach() {
        synchronized (LOCK) {
            closeLocked();
            appContext = null;
            fileUri = null;
            baseName = null;
        }
    }

    static boolean hasWritePermission(Context context, Uri tree) {
        try {
            for (UriPermission permission : context.getContentResolver()
                    .getPersistedUriPermissions()) {
                if (permission.getUri().equals(tree) && permission.isWritePermission()) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static void log(String tag, String message) {
        String msg = message == null ? "" : message;
        Log.d(TAG, "[" + tag + "] " + msg);
        synchronized (LOCK) {
            String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date()) + " [" + tag + "] " + msg;
            appendLocked(line);
        }
    }

    static void error(String tag, String message, Throwable error) {
        String msg = message == null ? "" : message;
        Log.w(TAG, "[" + tag + "] " + msg, error);
        synchronized (LOCK) {
            String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date()) + " [" + tag + "] ERROR " + msg
                    + (error == null ? "" : "\n" + Log.getStackTraceString(error));
            appendLocked(line);
        }
    }

    private static boolean openFileLocked(Uri tree) throws Exception {
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree,
                DocumentsContract.getTreeDocumentId(tree));
        String name = fileIndex <= 1 ? baseName + ".log"
                : baseName + "-" + fileIndex + ".log";
        Uri created = DocumentsContract.createDocument(
                appContext.getContentResolver(), parent, "text/plain", name);
        if (created == null) {
            return false;
        }
        OutputStream raw = appContext.getContentResolver().openOutputStream(created, "w");
        if (raw == null) {
            return false;
        }
        fileUri = created;
        fileBytes = 0L;
        stream = new BufferedOutputStream(raw, 64 * 1024);
        return true;
    }

    private static void writeHeaderLocked() {
        appendLocked("CarBridge 日志开始");
        appendLocked("时间：" + new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        try {
            PackageInfo info = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0);
            appendLocked("版本：" + info.versionName + " (" + info.versionCode + ")");
        } catch (Throwable ignored) {
        }
        appendLocked("----------------------------------------");
    }

    private static void appendLocked(String line) {
        if (stream == null) return;
        try {
            byte[] bytes = (line + "\n").getBytes(UTF8);
            if (fileBytes > 0L && fileBytes + bytes.length > MAX_FILE_BYTES) {
                Uri tree = fileUri == null ? null : parseTree();
                if (tree != null) {
                    closeStreamLocked();
                    fileIndex++;
                    if (openFileLocked(tree)) {
                        writeContinuationHeaderLocked();
                    }
                }
            }
            if (stream == null) return;
            stream.write(bytes);
            stream.flush();
            fileBytes += bytes.length;
        } catch (Throwable t) {
            Log.w(TAG, "log write failed", t);
            closeStreamLocked();
        }
    }

    private static void writeContinuationHeaderLocked() {
        appendLocked("CarBridge 日志续 " + fileIndex + "  " + new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
    }

    private static Uri parseTree() {
        try {
            String raw = appContext.getSharedPreferences("carbridge", Context.MODE_PRIVATE)
                    .getString("logTreeUri", "");
            return raw == null || raw.trim().isEmpty() ? null : Uri.parse(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            b.append(String.format(Locale.US, "%02x", value & 0xff));
        }
        return b.toString();
    }

    private static void closeStreamLocked() {
        if (stream != null) {
            try { stream.close(); } catch (Throwable ignored) { }
            stream = null;
        }
    }

    private static void closeLocked() {
        closeStreamLocked();
    }
}
