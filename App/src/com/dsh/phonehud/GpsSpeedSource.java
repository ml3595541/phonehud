package com.dsh.phonehud;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

/**
 * 读取 GPS 车速与卫星数。没有定位权限或没有定位信号时由 MainActivity 回退到演示车速。
 */
public class GpsSpeedSource implements LocationListener {

    public interface Listener {
        void onSpeed(float kmh, int sats, int satsUsed, boolean fix);
    }

    private final Context context;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LocationManager lm;
    private GnssStatus.Callback gnssCallback;
    private Location last;
    private long lastFixMs;
    private float lastSpeedKmh;
    private long lastSpeedMs;
    private int sats;
    private int satsUsed;
    private boolean started;

    public GpsSpeedSource(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    /** @return true 表示权限和定位服务都可用，已开始监听。 */
    public boolean start() {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            return false;
        }
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 400L, 0f, this,
                        Looper.getMainLooper());
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1500L, 0f, this,
                        Looper.getMainLooper());
            }
            gnssCallback = new GnssStatus.Callback() {
                @Override
                public void onSatelliteStatusChanged(GnssStatus status) {
                    int total = status.getSatelliteCount();
                    int used = 0;
                    for (int i = 0; i < total; i++) {
                        if (status.usedInFix(i)) {
                            used++;
                        }
                    }
                    sats = total;
                    satsUsed = used;
                    push();
                }
            };
            lm.registerGnssStatusCallback(gnssCallback, handler);
        } catch (SecurityException | IllegalArgumentException e) {
            stop();
            return false;
        }
        started = true;
        return true;
    }

    public void stop() {
        started = false;
        if (lm != null) {
            try {
                lm.removeUpdates(this);
            } catch (Exception ignored) {
            }
            if (gnssCallback != null) {
                try {
                    lm.unregisterGnssStatusCallback(gnssCallback);
                } catch (Exception ignored) {
                }
                gnssCallback = null;
            }
        }
    }

    public boolean isStarted() {
        return started;
    }

    @Override
    public void onLocationChanged(Location location) {
        // 只信 GPS 的速度；网络定位没有可靠速度，混进来会让 HUD 在 0 和正常值之间跳
        if (LocationManager.GPS_PROVIDER.equals(location.getProvider())) {
            last = location;
            lastFixMs = System.currentTimeMillis();
        }
        push();
    }

    @Override
    public void onProviderEnabled(String provider) {
    }

    @Override
    public void onProviderDisabled(String provider) {
    }

    @Override
    public void onStatusChanged(String provider, int status, Bundle extras) {
    }

    private void push() {
        long now = System.currentTimeMillis();
        boolean fix = last != null && now - lastFixMs < 5000L;
        float kmh;
        if (fix && last.hasSpeed()) {
            kmh = last.getSpeed() * 3.6f;
            if (Float.isNaN(kmh) || Float.isInfinite(kmh) || kmh < 0f) {
                kmh = 0f;
            }
            lastSpeedKmh = kmh;
            lastSpeedMs = now;
        } else if (lastSpeedMs > 0L && now - lastSpeedMs < 15000L) {
            // 短隧道/丢星时保持上一段速度，避免 0 和正常值来回跳
            kmh = lastSpeedKmh;
        } else {
            kmh = 0f;
        }
        listener.onSpeed(kmh, sats, satsUsed, fix);
    }
}
