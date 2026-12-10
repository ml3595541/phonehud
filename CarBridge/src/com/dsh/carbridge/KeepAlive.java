package com.dsh.carbridge;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

/** 定时闹钟兜底：服务被系统杀掉后，最多两分钟拉起来一次。 */
final class KeepAlive {

    static final String ACTION = "com.dsh.carbridge.KEEPALIVE";
    private static final int REQUEST = 0x51;

    private KeepAlive() {
    }

    static void schedule(Context context) {
        try {
            AlarmManager manager =
                    (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (manager == null) {
                return;
            }
            Intent intent = new Intent(context, KeepAliveReceiver.class);
            intent.setAction(ACTION);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                    context, REQUEST, intent, flags);
            manager.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 60_000L, 120_000L, pending);
        } catch (Throwable ignored) {
        }
    }

    static void cancel(Context context) {
        try {
            AlarmManager manager =
                    (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (manager == null) {
                return;
            }
            Intent intent = new Intent(context, KeepAliveReceiver.class);
            intent.setAction(ACTION);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                    context, REQUEST, intent, flags);
            manager.cancel(pending);
        } catch (Throwable ignored) {
        }
    }
}
