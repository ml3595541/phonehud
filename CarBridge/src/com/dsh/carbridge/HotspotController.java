package com.dsh.carbridge;

import android.content.Context;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Method;

/** 车机热点自动开启：优先厂商/隐藏 API，然后 root，最后提示手动。 */
public final class HotspotController {

    public interface Callback {
        void onResult(boolean ok, String message);
    }

    private HotspotController() {
    }

    public static void enable(final Context context, final Callback callback) {
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String via = "";
                boolean ok = false;
                try {
                    ok = reflection(app);
                    if (ok) via = "系统接口";
                } catch (Throwable ignored) {
                }
                if (!ok) {
                    try {
                        ok = root(app);
                        if (ok) via = "root";
                    } catch (Throwable ignored) {
                    }
                }
                final boolean result = ok;
                final String message = ok
                        ? "车机热点已开启（" + via + "）"
                        : "无法自动开启热点，请手动打开车机热点";
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        if (callback != null) callback.onResult(result, message);
                    }
                });
            }
        }, "hotspot-enable").start();
    }

    @SuppressWarnings("deprecation")
    private static boolean reflection(Context context) throws Exception {
        WifiManager wm = (WifiManager) context.getSystemService(Context.WIFI_SERVICE);
        if (wm == null) return false;
        try {
            Method m = WifiManager.class.getMethod("setWifiApEnabled",
                    WifiConfiguration.class, boolean.class);
            m.setAccessible(true);
            Object result = m.invoke(wm, null, true);
            return !(result instanceof Boolean) || (Boolean) result;
        } catch (NoSuchMethodException e) {
            Method m = WifiManager.class.getMethod("setWifiApEnabled", boolean.class);
            m.setAccessible(true);
            Object result = m.invoke(wm, true);
            return !(result instanceof Boolean) || (Boolean) result;
        }
    }

    private static boolean root(Context context) throws Exception {
        Process p = Runtime.getRuntime().exec(new String[]{"su", "-c",
                "cmd wifi start-tether"});
        int code = p.waitFor();
        return code == 0;
    }
}
