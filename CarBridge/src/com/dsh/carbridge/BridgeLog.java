package com.dsh.carbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.OutputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Session file logger. Enabled and configured from the 设置 page. */
public final class BridgeLog {

    private static final String TAG = "CarBridge";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Object LOCK = new Object();
    private static Context appContext;
    private static Uri fileUri;

    private BridgeLog() {
    }

    /** Creates a new per-session log in the currently selected SAF folder. */
    static boolean attach(Context context) {
        synchronized (LOCK) {
            appContext = context.getApplicationContext();
            SharedPreferences prefs = appContext.getSharedPreferences("carbridge", Context.MODE_PRIVATE);
            if (!prefs.getBoolean("loggingEnabled", false)) {
                fileUri = null;
                return false;
            }
            String raw = prefs.getString("logTreeUri", "");
            if (raw == null || raw.trim().isEmpty()) {
                fileUri = null;
                return false;
            }
            Uri tree = Uri.parse(raw);
            if (!hasWritePermission(appContext, tree)) {
                fileUri = null;
                return false;
            }
            try {
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree,
                        DocumentsContract.getTreeDocumentId(tree));
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                        .format(new Date());
                Uri created = DocumentsContract.createDocument(
                        appContext.getContentResolver(), parent, "text/plain",
                        "CarBridge-" + stamp + ".log");
                if (created == null) {
                    fileUri = null;
                    return false;
                }
                fileUri = created;
                Log.d(TAG, "log file created " + created);
                append("CarBridge 日志开始");
                append("时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(new Date()));
                try {
                    PackageInfo info = appContext.getPackageManager()
                            .getPackageInfo(appContext.getPackageName(), 0);
                    append("版本：" + info.versionName + " (" + info.versionCode + ")");
                } catch (Throwable ignored) {
                }
                append("----------------------------------------");
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "log attach failed", t);
                fileUri = null;
                return false;
            }
        }
    }

    static void detach() {
        synchronized (LOCK) {
            fileUri = null;
        }
    }

    static boolean hasWritePermission(Context context, Uri tree) {
        try {
            for (UriPermission permission : context.getContentResolver().getPersistedUriPermissions()) {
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
            append(line);
        }
    }

    private static void append(String line) {
        if (fileUri == null || appContext == null) return;
        try (OutputStream out = appContext.getContentResolver()
                .openOutputStream(fileUri, "wa")) {
            if (out == null) return;
            out.write((line + "\n").getBytes(UTF8));
            out.flush();
        } catch (Throwable t) {
            Log.w(TAG, "log write failed", t);
        }
    }
}
