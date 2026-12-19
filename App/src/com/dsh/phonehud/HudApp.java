package com.dsh.phonehud;

import android.app.Application;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 记录 HUD 未捕获异常，方便定位开机后闪退。 */
public class HudApp extends Application {

    private static final String TAG = "PhoneHUD";

    @Override
    public void onCreate() {
        super.onCreate();
        HudLog.ensureAttached(this);
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                try {
                    File dir = getExternalFilesDir(null);
                    if (dir == null) dir = getFilesDir();
                    File file = new File(dir, "crash.txt");
                    PrintWriter out = new PrintWriter(new FileWriter(file, true));
                    out.println("=== " + new SimpleDateFormat(
                            "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()) + " ===");
                    error.printStackTrace(out);
                    out.close();
                } catch (Throwable ignored) {
                }
                HudLog.error("crash", "uncaught", error);
                Log.e(TAG, "uncaught", error);
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                }
            }
        });
    }
}
