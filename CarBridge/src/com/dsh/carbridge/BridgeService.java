package com.dsh.carbridge;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 前台服务：动态监听高德车机版广播，交给 BluetoothServer 发到手机。
 */
public class BridgeService extends Service {

    public static final String ACTION = "AUTONAVI_STANDARD_BROADCAST_SEND";
    public static final String ACTION_START_BT = "com.dsh.carbridge.START_BT";
    private static final String TAG = "CarBridge";
    private static final String CHANNEL = "carbridge";

    public static volatile boolean running = false;
    public static volatile String status = "未启动";
    public static volatile String btStatus = "未启动";
    public static volatile String wifiStatus = "未启动";
    public static volatile String lastFrame = "";
    public static volatile int lightFrames = 0;
    public static volatile String lastLightFrame = "";

    private BluetoothServer server;
    private WifiClient wifi;
    private DiscoveryResponder discovery;
    private BroadcastReceiver receiver;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private HookTcpClient hookClient;
    private SharedPreferences.OnSharedPreferenceChangeListener prefListener;
    private Handler requestHandler;
    private Runnable requestTask;
    private Handler obdHandler;
    private Runnable obdTask;
    private volatile String lastLoggedStatus = "";

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        status = "正在启动";
        BridgeLogServer.start(this);
        BridgeLog.log("service", "onCreate/start");
        startForegroundNotification();
        ObdManager.startAuto(this);
        KeepAlive.schedule(this);
        try {
            WifiManager wifiManager = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifiManager != null) {
                wifiLock = wifiManager.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF, "CarBridge::wifi");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
            PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (power != null) {
                wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "CarBridge::service");
                wakeLock.acquire(12L * 60L * 60L * 1000L);
            }
        } catch (Throwable t) {
            BridgeLog.error("service", "init WiFi/PowerManager failed", t);
        }

        btStatus = "启动中";
        wifiStatus = "启动中";
        startBluetoothServer();

        wifi = new WifiClient(new WifiClient.Listener() {
            @Override
            public void onStatus(String text) {
                wifiStatus = text;
                publishStatus();
            }
        });
        android.content.SharedPreferences prefs =
                getSharedPreferences("carbridge", MODE_PRIVATE);
        if (!prefs.getBoolean("autoDiscoverV1", false)) {
            prefs.edit().putString("phoneIp", "auto")
                    .putBoolean("autoDiscoverV1", true).apply();
        }
        String phoneIp = prefs.getString("phoneIp", "auto");
        int phonePort = prefs.getInt("phonePort", 19800);
        wifi.start(phoneIp, phonePort);

        obdHandler = new Handler(Looper.getMainLooper());
        obdTask = new Runnable() {
            @Override
            public void run() {
                sendObdToPhone();
                if (obdHandler != null) {
                    obdHandler.postDelayed(this, 50L);
                }
            }
        };
        obdHandler.post(obdTask);

        discovery = new DiscoveryResponder();
        discovery.start();

        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                int key = intent.getIntExtra("KEY_TYPE", 0);
                android.os.Bundle rxBundle = intent.getExtras();
                BridgeLog.log("amap-rx", "KEY=" + key + " "
                        + (rxBundle == null ? "" : rxBundle.toString()));
                if (key == 60073) {
                    lightFrames++;
                    android.os.Bundle bundle = intent.getExtras();
                    String data = bundle == null ? "" : bundle.toString();
                    if (data.length() > 600) {
                        data = data.substring(0, 600) + "...";
                    }
                    lastLightFrame = "n=" + lightFrames + " " + data;
                }
                if (key == 10001) {
                    lastFrame = "ICON=" + intent.getIntExtra("ICON", 0)
                            + " NEW_ICON=" + intent.getIntExtra("NEW_ICON", 0)
                            + " NEXT=" + intent.getStringExtra("NEXT_ROAD_NAME")
                            + " EXIT_NAME=" + intent.getStringExtra("EXIT_NAME_INFO")
                            + " EXIT_DIR=" + intent.getStringExtra("EXIT_DIRECTION_INFO")
                            + " LIMIT=" + intent.getIntExtra("LIMITED_SPEED", 0)
                            + " SPEED=" + intent.getIntExtra("CUR_SPEED", 0);
                }
                intent.putExtra("NAV_VENDOR", "amap");
                // WiFi 稳定时只走 WiFi；WiFi 断开时自动回退到蓝牙
                boolean wifiConnected = wifi != null && wifi.isConnected();
                if (wifi != null) {
                    wifi.send(intent);
                }
                if (!wifiConnected && server != null) {
                    server.send(intent);
                }
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(receiver, filter);
            }
            Log.d(TAG, "receiver registered");
            startAmapRequests();
            startHookClient();
            prefListener = new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
                    if ("navSource".equals(key)) {
                        stopHookClient();
                        startHookClient();
                    }
                }
            };
            getSharedPreferences("carbridge", MODE_PRIVATE)
                    .registerOnSharedPreferenceChangeListener(prefListener);
        } catch (Throwable t) {
            status = "注册广播失败: " + t.getClass().getSimpleName();
            BridgeLog.error("service", status, t);
            Log.w(TAG, "register receiver failed", t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        KeepAlive.schedule(this);
        ObdManager.startAuto(this);
        if (intent != null && ACTION_START_BT.equals(intent.getAction())) {
            startBluetoothServer();
        }
        return START_STICKY;
    }

    private boolean hasBtPermission() {
        return android.os.Build.VERSION.SDK_INT < 31
                || checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void startBluetoothServer() {
        if (!hasBtPermission()) {
            btStatus = "未授予附近设备/蓝牙权限";
            BridgeLog.log("bt", btStatus);
            publishStatus();
            return;
        }
        if (server != null) {
            server.stop();
        }
        server = new BluetoothServer(new BluetoothServer.Listener() {
            @Override
            public void onStatus(String text) {
                btStatus = text;
                publishStatus();
            }
        });
        server.start();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        KeepAlive.schedule(this);
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        BridgeLog.log("service", "onDestroy/stop");
        running = false;
        status = "已停止";
        KeepAlive.cancel(this);
        if (wifiLock != null) {
            try {
                if (wifiLock.isHeld()) {
                    wifiLock.release();
                }
            } catch (Throwable ignored) {
            }
            wifiLock = null;
        }
        if (wakeLock != null) {
            try {
                if (wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (Throwable ignored) {
            }
            wakeLock = null;
        }
        stopHookClient();
        if (prefListener != null) {
            getSharedPreferences("carbridge", MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(prefListener);
            prefListener = null;
        }
        if (requestHandler != null && requestTask != null) {
            requestHandler.removeCallbacks(requestTask);
            requestHandler = null;
            requestTask = null;
        }
        if (receiver != null) {
            try {
                unregisterReceiver(receiver);
            } catch (Throwable ignored) {
            }
            receiver = null;
        }
        if (server != null) {
            server.stop();
            server = null;
        }
        if (wifi != null) {
            wifi.stop();
            wifi = null;
        }
        if (discovery != null) {
            discovery.stop();
            discovery = null;
        }
        try {
            stopForeground(true);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void stopHookClient() {
        if (hookClient != null) {
            hookClient.stop();
            hookClient = null;
        }
    }

    private void startHookClient() {
        stopHookClient();
        int source = getSharedPreferences("carbridge", MODE_PRIVATE).getInt("navSource", 0);
        if (source == 1) {
            return;
        }
        hookClient = new HookTcpClient(new HookTcpClient.Listener() {
            @Override
            public void onLine(String line) {
                BridgeLog.log("hook-rx", line);
                handleHookLine(line);
            }
        });
        hookClient.start();
    }

    private void handleHookLine(String line) {
        try {
            JSONObject root = new JSONObject(line);
            String type = root.optString("type", "");
            if ("interval_camera".equals(type)) {
                Intent interval = new Intent(ACTION);
                interval.putExtra("KEY_TYPE", 12110);
                interval.putExtra("NAV_VENDOR", "houge");
                interval.putExtra("EXTRA_STATE", root.optInt("state", 0));
                interval.putExtra("AVERAGE_SPEED", root.optInt("averageSpeed", 0));
                interval.putExtra("LIMITED_SPEED", root.optInt("limitSpeed", 0));
                interval.putExtra("CAMERA_TYPE", root.optInt("cameraType", 0));
                interval.putExtra("START_DISTANCE", (float) root.optDouble("startDistance", 0));
                interval.putExtra("END_DISTANCE", (float) root.optDouble("endDistance", 0));
                interval.putExtra("INTERVAL_DISTANCE", (float) root.optDouble("intervalDistance", 0));
                interval.putExtra("START_DISTANCE_TEXT", root.optString("startDistanceText", ""));
                interval.putExtra("END_DISTANCE_TEXT", root.optString("endDistanceText", ""));
                interval.putExtra("INTERVAL_DISTANCE_TEXT", root.optString("intervalDistanceText", ""));
                boolean wifiConnected = wifi != null && wifi.isConnected();
                if (wifi != null) {
                    wifi.send(interval);
                }
                if (!wifiConnected && server != null) {
                    server.send(interval);
                }
                return;
            }
            if (!"traffic_light_schedule".equals(type)
                    && !"traffic_light_coords".equals(type)
                    && !"traffic_light_facility".equals(type)
                    && !"traffic_incident".equals(type)) {
                return;
            }
            Intent intent = new Intent(ACTION);
            intent.putExtra("KEY_TYPE", 65001);
            intent.putExtra("NAV_VENDOR", "houge");
            intent.putExtra("HOOK_TYPE", type);
            intent.putExtra("HOOK_JSON", line);
            boolean wifiConnected = wifi != null && wifi.isConnected();
            if (wifi != null) {
                wifi.send(intent);
            }
            if (!wifiConnected && server != null) {
                server.send(intent);
            }
        } catch (Throwable t) {
            BridgeLog.error("hook", "hook line", t);
            Log.w(TAG, "hook line: " + t.getClass().getSimpleName());
        }
    }

    private void startAmapRequests() {
        if (requestHandler != null) {
            return;
        }
        requestHandler = new Handler(Looper.getMainLooper());
        requestTask = new Runnable() {
            @Override
            public void run() {
                requestAmap(10062, null, 0);
                requestAmap(60073, null, 0);
                requestAmap(12011, "EXIT_INFO_TYPE", 1);
                if (requestHandler != null) {
                    requestHandler.postDelayed(this, 1500L);
                }
            }
        };
        requestHandler.post(requestTask);
    }

    private void requestAmap(int keyType, String extraKey, int extraValue) {
        try {
            Intent intent = new Intent("AUTONAVI_STANDARD_BROADCAST_RECV");
            intent.setPackage("com.autonavi.amapauto");
            intent.putExtra("KEY_TYPE", keyType);
            if (extraKey != null) {
                intent.putExtra(extraKey, extraValue);
            }
            sendBroadcast(intent);
        } catch (Throwable ignored) {
        }
    }

    private void sendObdToPhone() {
        if (!ObdStore.fresh()) {
            return;
        }
        try {
            Intent intent = new Intent(ACTION);
            intent.putExtra("KEY_TYPE", 90001);
            intent.putExtra("NAV_VENDOR", "obd");
            intent.putExtra("OBD_SPEED", ObdStore.speedKmh);
            intent.putExtra("OBD_RPM", ObdStore.rpm);
            intent.putExtra("OBD_COOLANT", ObdStore.coolantC);
            intent.putExtra("OBD_VOLTAGE", ObdStore.voltageV);
            intent.putExtra("OBD_AVG_FUEL", ObdStore.avgFuelL100);
            intent.putExtra("OBD_FUEL_RATE", ObdStore.fuelRateLph);
            intent.putExtra("OBD_FUEL_LEVEL", ObdStore.fuelLevelPct);
            intent.putExtra("OBD_RPM_MAX", ObdStore.rpmMax);
            intent.putExtra("OBD_MAP", ObdStore.mapKpa);
            intent.putExtra("OBD_IAT", ObdStore.iatC);
            intent.putExtra("OBD_AMBIENT", ObdStore.ambientC);
            intent.putExtra("OBD_CABIN", ObdStore.cabinC);
            intent.putExtra("OBD_TPMS_P1", ObdStore.tpmsKpa[0]);
            intent.putExtra("OBD_TPMS_P2", ObdStore.tpmsKpa[1]);
            intent.putExtra("OBD_TPMS_P3", ObdStore.tpmsKpa[2]);
            intent.putExtra("OBD_TPMS_P4", ObdStore.tpmsKpa[3]);
            intent.putExtra("OBD_TPMS_T1", ObdStore.tpmsTempC[0]);
            intent.putExtra("OBD_TPMS_T2", ObdStore.tpmsTempC[1]);
            intent.putExtra("OBD_TPMS_T3", ObdStore.tpmsTempC[2]);
            intent.putExtra("OBD_TPMS_T4", ObdStore.tpmsTempC[3]);
            intent.putExtra("OBD_SPEED_VALID", ObdManager.values[0] != null);
            intent.putExtra("OBD_RPM_VALID", ObdManager.values[1] != null);
            intent.putExtra("OBD_COOLANT_VALID", ObdManager.values[2] != null);
            intent.putExtra("OBD_VOLTAGE_VALID", ObdManager.values[7] != null);
            intent.putExtra("OBD_MAP_VALID", ObdManager.values[8] != null);
            intent.putExtra("OBD_IAT_VALID", ObdManager.values[9] != null);
            intent.putExtra("OBD_AMBIENT_VALID", ObdStore.ambientValid);
            intent.putExtra("OBD_CABIN_VALID", ObdStore.cabinValid);
            intent.putExtra("OBD_TPMS_VALID", ObdStore.tpmsValid);
            intent.putExtra("OBD_AVG_VALID",
                    (ObdManager.values[5] != null || ObdManager.values[6] != null
                            || ObdManager.values[8] != null)
                            && ObdManager.lastFastAt > 0L
                            && ObdManager.value(0) > 2f
                            && ObdManager.tripKm > 0.1f
                            && ObdManager.avgFuel > 0f);
            intent.putExtra("OBD_FUEL_RATE_VALID", ObdStore.fuelRateLph > 0.01f);
            intent.putExtra("OBD_FUEL_LEVEL_VALID", ObdManager.values[4] != null);
            boolean wifiConnected = wifi != null && wifi.isConnected();
            if (wifi != null) {
                wifi.send(intent);
            }
            if (!wifiConnected && server != null) {
                server.send(intent);
            }
        } catch (Throwable t) {
            BridgeLog.error("service", "send obd failed", t);
            Log.w(TAG, "send obd failed", t);
        }
    }

    private void publishStatus() {
        status = "BT: " + btStatus + " | WiFi: " + wifiStatus;
        if (!status.equals(lastLoggedStatus)) {
            lastLoggedStatus = status;
            BridgeLog.log("service", status);
        }
        Log.d(TAG, "status=" + status);
        updateNotification();
    }

    private void startForegroundNotification() {
        try {
            startForeground(1, buildNotification());
        } catch (Throwable t) {
            BridgeLog.error("service", "startForeground failed", t);
            Log.w(TAG, "startForeground failed", t);
        }
    }

    private void updateNotification() {
        try {
            NotificationManager manager =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.notify(1, buildNotification());
            }
        } catch (Throwable t) {
            BridgeLog.error("service", "updateNotification failed", t);
        }
    }

    private Notification buildNotification() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), flags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL, "HUD 车机桥", NotificationManager.IMPORTANCE_LOW);
                manager.createNotificationChannel(channel);
            }
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setContentTitle("HUD 车机桥")
                .setContentText(status)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(pending)
                .build();
    }
}
