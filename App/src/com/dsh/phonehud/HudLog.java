package com.dsh.phonehud;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** HUD-side session file logger, prefix PhoneHUD-. */
public final class HudLog {

    public static final class LogFile {
        public final String name;
        public final Uri uri;
        public final long size;

        LogFile(String name, Uri uri, long size) {
            this.name = name;
            this.uri = uri;
            this.size = size;
        }
    }

    private static final String TAG = "PhoneHUD";
    private static final String PREF = "hud";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final long MAX_FILE_BYTES = 8L * 1024L * 1024L;
    private static final Object LOCK = new Object();
    private static Context appContext;
    private static OutputStream stream;
    private static Uri fileUri;
    private static String baseName;
    private static int fileIndex;
    private static long fileBytes;

    private HudLog() {
    }

    static boolean attach(Context context) {
        synchronized (LOCK) {
            closeLocked();
            appContext = context.getApplicationContext();
            SharedPreferences prefs = appContext.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            if (!prefs.getBoolean("hudLogEnabled", false)) return false;
            String raw = prefs.getString("hudLogTreeUri", "");
            if (raw == null || raw.trim().isEmpty()) return false;
            Uri tree = Uri.parse(raw);
            if (!hasWritePermission(appContext, tree)) return false;
            try {
                baseName = "PhoneHUD-" + new SimpleDateFormat(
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

    static boolean ensureAttached(Context context) {
        synchronized (LOCK) {
            if (stream != null) return true;
            return attach(context);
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

    static boolean isAttached() {
        synchronized (LOCK) {
            return stream != null;
        }
    }

    static boolean hasWritePermission(Context context, Uri tree) {
        try {
            for (UriPermission permission : context.getContentResolver()
                    .getPersistedUriPermissions()) {
                if (permission.getUri().equals(tree) && permission.isWritePermission()) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    static String folderName(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        String name = prefs.getString("hudLogFolderName", "");
        return name == null ? "" : name;
    }

    static Uri folderUri(Context context) {
        String raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString("hudLogTreeUri", "");
        return raw == null || raw.trim().isEmpty() ? null : Uri.parse(raw);
    }

    static List<LogFile> listLogFiles(Context context) {
        List<LogFile> result = new ArrayList<>();
        Uri tree = folderUri(context);
        if (tree == null) return result;
        Cursor cursor = null;
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
            cursor = context.getContentResolver().query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_SIZE
            }, null, null, null);
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String childId = cursor.getString(0);
                    String name = cursor.getString(1);
                    long size = cursor.isNull(2) ? 0L : cursor.getLong(2);
                    if (name == null || !name.startsWith("PhoneHUD-")
                            || !name.endsWith(".log")) continue;
                    result.add(new LogFile(name,
                            DocumentsContract.buildDocumentUriUsingTree(tree, childId), size));
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "list log files failed", t);
        } finally {
            if (cursor != null) try { cursor.close(); } catch (Throwable ignored) { }
        }
        Collections.sort(result, new Comparator<LogFile>() {
            @Override
            public int compare(LogFile a, LogFile b) {
                return a.name.compareTo(b.name);
            }
        });
        return result;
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
        String name = fileIndex <= 1 ? baseName + ".log" : baseName + "-" + fileIndex + ".log";
        Uri created = DocumentsContract.createDocument(
                appContext.getContentResolver(), parent, "text/plain", name);
        if (created == null) return false;
        OutputStream raw = appContext.getContentResolver().openOutputStream(created, "w");
        if (raw == null) return false;
        fileUri = created;
        fileBytes = 0L;
        stream = new BufferedOutputStream(raw, 64 * 1024);
        return true;
    }

    private static void writeHeaderLocked() {
        appendLocked("PhoneHUD 日志开始");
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
                Uri tree = folderUri(appContext);
                if (tree != null) {
                    closeStreamLocked();
                    fileIndex++;
                    if (openFileLocked(tree)) writeContinuationLocked();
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

    private static void writeContinuationLocked() {
        appendLocked("PhoneHUD 日志续 " + fileIndex + "  " + new SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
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
