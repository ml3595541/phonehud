package com.dsh.carbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/** 开机/闹钟兜底拉起前台服务。 */
public class KeepAliveReceiver extends BroadcastReceiver {

    private static final String TAG = "CarBridge";

    @Override
    public void onReceive(Context context, Intent intent) {
        Log.d(TAG, "keepalive action=" + (intent == null ? "null" : intent.getAction()));
        if (!context.getSharedPreferences("carbridge", Context.MODE_PRIVATE)
                .getBoolean("autoStart", true)) {
            KeepAlive.cancel(context);
            return;
        }
        Intent service = new Intent(context, BridgeService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(service);
            } else {
                context.startService(service);
            }
        } catch (Throwable t) {
            Log.w(TAG, "keepalive start failed", t);
        }
        KeepAlive.schedule(context);
    }
}
