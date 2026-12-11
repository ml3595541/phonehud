package com.dsh.phonehud;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** 开机自启动 HUD。部分系统限制后台启动 Activity，失败时只记录日志。 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "PhoneHUD";

    @Override
    public void onReceive(Context context, Intent intent) {
        boolean enabled = context.getSharedPreferences("hud", Context.MODE_PRIVATE)
                .getBoolean("bootStart", true);
        if (!enabled) {
            return;
        }
        try {
            Intent launch = new Intent(context, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            context.startActivity(launch);
        } catch (Throwable t) {
            Log.w(TAG, "boot start failed: " + t.getClass().getSimpleName());
        }
    }
}
