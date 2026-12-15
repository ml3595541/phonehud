package com.dsh.phonehud;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

/** 开机/解锁后自启动 HUD；等系统稳定 8 秒，避免一开机就拉 Activity 闪退。 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "PhoneHUD";
    private static final AtomicBoolean LAUNCHING = new AtomicBoolean(false);

    @Override
    public void onReceive(Context context, Intent intent) {
        boolean enabled = context.getSharedPreferences("hud", Context.MODE_PRIVATE)
                .getBoolean("bootStart", true);
        if (!enabled) {
            return;
        }
        UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
        if (um != null && !um.isUserUnlocked()) {
            // 等 USER_UNLOCKED 再启动，避免读不到 credential 数据
            return;
        }
        if (!Settings.canDrawOverlays(context)) {
            Log.w(TAG, "boot start skipped: overlay permission not granted");
            return;
        }
        if (!LAUNCHING.compareAndSet(false, true)) {
            return;
        }
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(8000L);
                    Intent launch = new Intent(context, MainActivity.class);
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    context.startActivity(launch);
                } catch (Throwable t) {
                    Log.w(TAG, "boot start failed: " + t.getClass().getSimpleName());
                } finally {
                    LAUNCHING.set(false);
                    pending.finish();
                }
            }
        }, "hud-boot-start").start();
    }
}
