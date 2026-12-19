package com.dsh.carbridge;

import android.app.Application;
import android.os.Process;
import android.util.Log;

/** Installs the crash logger before any Activity or Service starts. */
public class BridgeApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        BridgeLogServer.start(this);
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                try {
                    BridgeLog.log("CRASH", "thread=" + thread.getName() + "\n"
                            + Log.getStackTraceString(error));
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                } else {
                    Process.killProcess(Process.myPid());
                    System.exit(10);
                }
            }
        });
    }
}
