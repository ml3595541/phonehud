package com.dsh.phonehud;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.admin.DevicePolicyManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.net.wifi.WifiManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity implements HudView.Listener {

    private static final int REQ_LOCATION = 1001;
    private static final int REQ_EXPORT = 1002;
    private static final int REQ_BT = 1003;
    private static final int REQ_HUD_LOG_DIR = 1004;
    private static final int SRC_DEMO = 0;
    private static final int SRC_CAR = 1;
    private static final int SRC_NONE = 2;
    private static final int SRC_LINK = 3;
    private static final int SRC_BT = 4;
    private static final int SRC_WIFI = 5;
    private static final int SRC_AUTO = 6;
    private static final int SRC_HOOK = 7;
    private static final int NAV_VENDOR_AUTO = 0;
    private static final int NAV_VENDOR_AMAP = 1;
    private static final int NAV_VENDOR_HOUGE = 2;
    private static final String[] SETTINGS_PAGE_TITLES = {
            "显示", "数据源", "校准", "启动与电源", "权限", "日志", "维护"
    };
    private static final String[] SETTINGS_PAGE_SUBS = {
            "镜像、调试显示与 HUD 预览",
            "接入方式、导航来源与连接",
            "红绿灯读秒与 OBD 车速补偿",
            "开机启动、自动熄屏与设备权限",
            "定位、蓝牙、悬浮窗与更新安装",
            "HUD 日志获取、文件夹与分享",
            "导出、更新、诊断与版本"
    };

    private HudState state;
    private HudView hud;
    private MockNavSource nav;
    private GpsSpeedSource gps;
    private CarBroadcastSource carSource;
    private AmapLinkSource linkSource;
    private BluetoothNavSource btSource;
    private WifiNavSource wifiSource;
    private HookTcpSource hookSource;
    private String btMac = "";
    private String wifiHost = "";
    private int wifiPort = 19800;
    private boolean pendingBtPick;
    private SharedPreferences prefs;
    private int sourceMode = SRC_DEMO;
    private int navVendor = NAV_VENDOR_AUTO;
    private final int[] speedComp = new int[]{2, 3, 4, 5, 6};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastTick;
    private long tripStartElapsed;
    private float tripMeters;
    private boolean gpsRunning;
    private boolean batteryRegistered;
    private WifiManager.WifiLock wifiLock;
    private HudUpdateServer updateServer;
    private File pendingUpdateFile;
    private DevicePolicyManager dpm;
    private ComponentName screenAdmin;
    private PowerManager.WakeLock wakeLock;
    private boolean screenOffByApp;
    private boolean everConnected;
    private long disconnectedSince;
    private CheckBox hudLogCheck;
    private TextView hudLogStatus;
    private Button hudLogShareButton;
    private boolean hudLogEnablePick;
    private SettingsPageHost settingsPages;
    private ScrollView settingsScroll;
    private TextView settingsPageTitle;
    private TextView settingsPageSub;
    private final TextView[] settingsNavItems = new TextView[7];

    private class SettingsPageHost extends LinearLayout {
        final LinearLayout[] pages = new LinearLayout[7];
        int current;

        SettingsPageHost(Context context) {
            super(context);
            for (int i = 0; i < pages.length; i++) {
                LinearLayout page = new LinearLayout(context);
                page.setOrientation(LinearLayout.VERTICAL);
                page.setPadding(dp(4), dp(8), dp(4), dp(16));
                pages[i] = page;
            }
        }

        @Override
        public void addView(View child) {
            pages[current].addView(child);
        }
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            if (lastTick == 0L) {
                lastTick = now - 100L;
            }
            float dt = Math.min(0.25f, (now - lastTick) / 1000f);
            lastTick = now;

            // 有车机 OBD 速度时最优先；否则沿用原车机/GPS 逻辑。
            if (sourceMode != SRC_DEMO && sourceMode != SRC_NONE
                    && sourceMode != SRC_LINK) {
                boolean obdOk = state.obdSpeedValid && state.lastObdMs > 0L
                        && SystemClock.elapsedRealtime() - state.lastObdMs < 5000L;
                if (obdOk) {
                    state.speedKmh = applySpeedComp(state.obdSpeedKmh);
                } else {
                    boolean carOk = state.carSpeedValid
                            && SystemClock.elapsedRealtime() - state.lastCarSpeedMs < 10000L;
                    if (carOk) {
                        state.speedKmh = state.carSpeedKmh;
                    } else if (!state.cruise) {
                        // 等待数据/导航阶段：车机暂未发速度时用 GPS 兜底
                        state.speedKmh = state.gpsSpeedKmh;
                    } else if (carLinkConnected()) {
                        state.speedKmh = 0f;
                    } else {
                        state.speedKmh = state.gpsSpeedKmh;
                    }
                }
            }

            long noFixMs = now - state.lastGpsMs;
            // 演示车速只在“演示数据”模式生效；车机/蓝牙/WiFi/Link 等真实来源等待数据时
            // 不能自己编一个速度出来，否则 HUD 会一直跳。
            boolean useDemoSpeed = sourceMode == SRC_DEMO
                    && (!gpsRunning || (state.demoSpeed && noFixMs > 30000L));
            if (useDemoSpeed) {
                state.speedKmh = (float) (72.0 + Math.sin(now / 9000.0) * 18.0);
                state.gpsOn = false;
            }

            // 演示模式也填满 OBD 相关 UI，避免顶部数据栏/转速表显示 --
            if (sourceMode == SRC_DEMO) {
                state.obdSpeedKmh = state.speedKmh;
                state.obdRpm = (float) (4200.0 + Math.sin(now / 1700.0) * 2200.0);
                state.obdRpmMax = 6500f;
                state.obdCoolantC = 86f;
                state.obdVoltageV = 12.6f;
                state.obdAvgFuelL100 = 7.8f;
                state.obdSpeedValid = true;
                state.obdRpmValid = true;
                state.obdCoolantValid = true;
                state.obdVoltageValid = true;
                state.obdAvgValid = true;
                state.lastObdMs = SystemClock.elapsedRealtime();
            }

            nav.tick(dt, state.speedKmh);
            tripMeters += Math.max(0f, state.speedKmh) / 3.6f * dt;
            state.tripKm = tripMeters / 1000f;
            if (tripStartElapsed == 0L) {
                tripStartElapsed = SystemClock.elapsedRealtime();
            }
            state.tripTime = formatDuration(
                    SystemClock.elapsedRealtime() - tripStartElapsed);

            Calendar cal = Calendar.getInstance();
            state.clock = String.format(Locale.US, "%02d:%02d",
                    cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));

            // 没有收到车机 10019 时，按手机本地时间兜底；收到后 5 分钟内以车机为准。
            if (state.lastDayNightMs == 0L
                    || SystemClock.elapsedRealtime() - state.lastDayNightMs > 300000L) {
                int hour = cal.get(Calendar.HOUR_OF_DAY);
                state.nightMode = hour >= 18 || hour < 6;
            }

            if (sourceMode == SRC_CAR && state.navLinked
                    && SystemClock.elapsedRealtime() - state.lastCarFrameMs > 20000L) {
                state.navLinked = false;
            }
            if (sourceMode == SRC_LINK && state.navLinked
                    && SystemClock.elapsedRealtime() - state.lastLinkFrameMs > 15000L) {
                state.navLinked = false;
            }
            if (sourceMode == SRC_BT && state.navLinked
                    && SystemClock.elapsedRealtime() - state.lastBtFrameMs > 20000L) {
                state.navLinked = false;
            }
            if (sourceMode == SRC_WIFI && state.navLinked
                    && SystemClock.elapsedRealtime() - state.lastWifiFrameMs > 20000L) {
                state.navLinked = false;
            }
            if (sourceMode == SRC_AUTO && state.navLinked) {
                long nowMs = SystemClock.elapsedRealtime();
                boolean btAlive = nowMs - state.lastBtFrameMs <= 20000L;
                boolean wifiAlive = nowMs - state.lastWifiFrameMs <= 20000L;
                if (!btAlive && !wifiAlive) {
                    state.navLinked = false;
                }
            }

            checkScreenPolicy();
            hud.invalidate();
            handler.postDelayed(this, 100L);
        }
    };

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0 && scale > 0) {
                state.battery = Math.round(level * 100f / scale);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = getSharedPreferences("hud", MODE_PRIVATE);
        for (int i = 0; i < speedComp.length; i++) {
            int v = prefs.getInt("speedComp" + i, 2 + i);
            speedComp[i] = Math.max(-5, Math.min(15, v));
        }
        logLifecycle("onCreate");
        initHudLoggingOnLaunch();
        HudLog.log("app", "onCreate");
        dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        screenAdmin = new ComponentName(this, ScreenAdminReceiver.class);
        state = new HudState();
        state.mirror = prefs.getBoolean("mirror", false);
        state.demoSpeed = prefs.getBoolean("demospeed", true);
        if (!prefs.getBoolean("autoDefaultV1", false)) {
            sourceMode = SRC_AUTO;
            prefs.edit().putInt("srcMode", SRC_AUTO)
                    .putBoolean("autoDefaultV1", true).apply();
        } else {
            sourceMode = prefs.getInt("srcMode", SRC_AUTO);
            navVendor = prefs.getInt("navVendor", NAV_VENDOR_AUTO);
            state.navVendorPref = navVendor;
        }

        state.lightDebug = prefs.getBoolean("lightDebug", false);
        if (!prefs.getBoolean("lightOffsetDefaultV3", false)) {
            state.lightOffsetSec = -3;
            prefs.edit().putInt("lightOffset", -3)
                    .putBoolean("lightOffsetDefaultV3", true).apply();
        } else {
            state.lightOffsetSec = prefs.getInt("lightOffset", -3);
        }

        nav = new MockNavSource(state);
        hud = new HudView(this, state, this);
        carSource = new CarBroadcastSource(this, state, new CarBroadcastSource.Listener() {
            @Override
            public void onFrame() {
                hud.invalidate();
            }
        });
        linkSource = new AmapLinkSource(this, state, new AmapLinkSource.Listener() {
            @Override
            public void onFrame() {
                hud.postInvalidate();
            }
        });
        btSource = new BluetoothNavSource(this, state, new BluetoothNavSource.Listener() {
            @Override
            public void onFrame() {
                maybeWakeForConnection();
                hud.postInvalidate();
            }

            @Override
            public void onStatus(boolean connected) {
                state.btConnected = connected;
                if (connected) {
                    maybeWakeForConnection();
                }
                hud.postInvalidate();
            }
        });
        hookSource = new HookTcpSource(state, new HookTcpSource.Listener() {
            @Override
            public void onData() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        hud.invalidate();
                    }
                });
            }
        });
        wifiSource = new WifiNavSource(state, new WifiNavSource.Listener() {
            @Override
            public void onFrame() {
                maybeWakeForConnection();
                hud.postInvalidate();
            }

            @Override
            public void onStatus(boolean connected, String text) {
                state.wifiConnected = connected;
                state.wifiStatus = text;
                if (connected) {
                    state.source = "wifi";
                    maybeWakeForConnection();
                }
                hud.postInvalidate();
            }
        });
        updateServer = new HudUpdateServer(this, new HudUpdateServer.Listener() {
            @Override
            public void onUpdateReady(final File file, final PackageInfo info) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() { showUpdateReadyDialog(file, info); }
                });
            }

            @Override
            public void onUpdateRejected(final String reason) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() { showUpdateRejectedDialog(reason); }
                });
            }
        });
        updateServer.start();
        btMac = prefs.getString("btMac", "");
        wifiHost = prefs.getString("wifiHost", "");
        wifiPort = 19800;
        prefs.edit().putInt("wifiPort", wifiPort).apply();
        setContentView(hud);
        applySource();

        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.screenBrightness = 1.0f;
        if (Build.VERSION.SDK_INT >= 28) {
            // HUD 内容贴近边缘，宁可让系统在刘海侧留黑边，也不让文字被裁掉
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;
        }
        window.setAttributes(lp);

        tripStartElapsed = SystemClock.elapsedRealtime();

        if (!prefs.getBoolean("hint", false)) {
            prefs.edit().putBoolean("hint", true).apply();
            Toast.makeText(this, "双击切换镜像 · 长按打开设置", Toast.LENGTH_LONG).show();
        }

        ensureLocation();
    }

    @Override
    protected void onResume() {
        super.onResume();
        logLifecycle("onResume");
        hideSystemUi();
        lastTick = 0L;
        handler.removeCallbacks(ticker);
        handler.post(ticker);

        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(batteryReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(batteryReceiver, filter);
        }
        batteryRegistered = true;

        if (sourceMode == SRC_CAR) {
            carSource.start();
        }
        if (sourceMode == SRC_LINK) {
            linkSource.start();
        }
        if (sourceMode == SRC_BT) {
            startBt();
        }
        if (sourceMode == SRC_WIFI || sourceMode == SRC_AUTO) {
            startWifi();
        }
        if (sourceMode == SRC_HOOK) {
            hookSource.start();
            // 本机魔改版同时监听普通广播，补 12110 区间测速和 10001 摄像头
            carSource.start();
        }
        if (sourceMode == SRC_AUTO && btMac != null && !btMac.isEmpty()) {
            startBt();
        }

        if (!gpsRunning
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            startGps();
        }
        maybeInstallPendingUpdate();
    }

    @Override
    protected void onPause() {
        super.onPause();
        logLifecycle("onPause");
        handler.removeCallbacks(ticker);
        if (carSource != null) {
            carSource.stop();
        }
        if (linkSource != null) {
            linkSource.stop();
        }
        // 蓝牙/WiFi 数据源不随 Activity 暂停而断开：HUD 切后台/熄屏再回来时
        // 不再出现“断开-重连”导致两端在已连接/等待之间跳。
        if (gps != null) {
            gps.stop();
            gps = null;
        }
        gpsRunning = false;
        if (batteryRegistered) {
            try {
                unregisterReceiver(batteryReceiver);
            } catch (Exception ignored) {
            }
            batteryRegistered = false;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (linkSource != null) {
            linkSource.destroy();
        }
        if (btSource != null) {
            btSource.stop();
        }
        if (wifiSource != null) {
            wifiSource.stop();
        }
        if (updateServer != null) {
            updateServer.stop();
            updateServer = null;
        }
        if (hookSource != null) {
            hookSource.stop();
        }
        releaseWifiLock();
        if (gps != null) {
            gps.stop();
            gps = null;
        }
        HudLog.log("app", "onDestroy");
        HudLog.detach();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    // ------------------------------------------------------------ location

    private void ensureLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOCATION);
        } else {
            startGps();
        }
    }

    private void checkScreenPolicy() {
        boolean enabled = prefs.getBoolean("screenOff", false);
        boolean relevant = sourceMode == SRC_AUTO || sourceMode == SRC_WIFI
                || sourceMode == SRC_BT;
        if (!enabled || !relevant) {
            screenOffByApp = false;
            disconnectedSince = 0L;
            return;
        }
        boolean connected = state.wifiConnected || state.btConnected;
        if (connected) {
            everConnected = true;
            disconnectedSince = 0L;
            if (screenOffByApp) {
                wakeScreen();
                screenOffByApp = false;
            }
            return;
        }
        if (!everConnected) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (disconnectedSince == 0L) {
            disconnectedSince = now;
            return;
        }
        int delaySec = prefs.getInt("screenOffDelay", 60);
        if (delaySec < 0) {
            return;
        }
        if (!screenOffByApp && now - disconnectedSince >= delaySec * 1000L) {
            try {
                if (dpm != null && screenAdmin != null && dpm.isAdminActive(screenAdmin)) {
                    dpm.lockNow();
                    screenOffByApp = true;
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private void maybeWakeForConnection() {
        if (screenOffByApp && (state.wifiConnected || state.btConnected)) {
            wakeScreen();
            screenOffByApp = false;
            disconnectedSince = 0L;
        }
    }

    private void wakeScreen() {
        try {
            if (wakeLock == null) {
                PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
                if (power == null) {
                    return;
                }
                wakeLock = power.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "PhoneHUD:wake");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire(5000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean carLinkConnected() {
        switch (sourceMode) {
            case SRC_BT:
                return state.btConnected;
            case SRC_WIFI:
                return state.wifiConnected;
            case SRC_AUTO:
                return state.wifiConnected || state.btConnected;
            case SRC_CAR:
            case SRC_HOOK:
                // 同机高德/本机魔改没有独立连接状态，用是否已收到导航帧判断
                return state.navLinked;
            default:
                return false;
        }
    }

    private void startGps() {
        if (gpsRunning) {
            return;
        }
        gps = new GpsSpeedSource(this, new GpsSpeedSource.Listener() {
            @Override
            public void onSpeed(float kmh, int sats, int satsUsed, boolean fix) {
                state.gpsSpeedKmh = kmh;
                // GPS 速度只保留在调试字段，不再写入显示速度
                state.sats = sats;
                state.satsUsed = satsUsed;
                state.gpsOn = fix;
                if (fix) {
                    state.lastGpsMs = System.currentTimeMillis();
                }
            }
        });
        gpsRunning = gps.start();
        if (!gpsRunning) {
            Toast.makeText(this, "定位不可用，车速为演示数据", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startGps();
            } else {
                Toast.makeText(this, "未授权定位，车速为演示数据", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_BT) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingBtPick) {
                    pendingBtPick = false;
                    pickBluetoothDevice();
                } else if (sourceMode == SRC_BT) {
                    startBt();
                }
            } else {
                pendingBtPick = false;
                Toast.makeText(this, "没有蓝牙权限，无法连接车机", Toast.LENGTH_LONG).show();
            }
        }
    }

    // ------------------------------------------------------------ HUD events

    @Override
    public void onToggleDemoCruise() {
        if (sourceMode != SRC_DEMO) {
            return;
        }
        state.cruise = !state.cruise;
        state.navLinked = true;
        state.navEndPendingMs = 0L;
        hud.invalidate();
        Toast.makeText(this, state.cruise ? "演示：巡航模式" : "演示：导航模式",
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onToggleMirror() {
        state.mirror = !state.mirror;
        prefs.edit().putBoolean("mirror", state.mirror).apply();
        hud.invalidate();
        Toast.makeText(this, state.mirror ? "镜像已开启（前挡风反射）" : "镜像已关闭",
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onOpenSettings() {
        showSettings();
    }

    private void showUpdateReadyDialog(final File file, final PackageInfo info) {
        if (isFinishing()) return;
        String version = info.versionName == null ? String.valueOf(info.versionCode)
                : info.versionName + " (" + info.versionCode + ")";
        new AlertDialog.Builder(this)
                .setTitle("HUD 更新包校验通过")
                .setMessage("新版本：" + version
                        + "\n包名：" + info.packageName
                        + "\n签名：与当前 HUD 一致"
                        + "\n\n是否更新？")
                .setPositiveButton("更新", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        requestInstallUpdate(file);
                    }
                })
                .setNegativeButton("暂不更新", null)
                .show();
    }

    private void showUpdateRejectedDialog(final String reason) {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle("HUD 更新包校验失败")
                .setMessage(reason == null ? "更新包不符合要求" : reason)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void requestInstallUpdate(final File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "更新包文件不存在", Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 26
                && !getPackageManager().canRequestPackageInstalls()) {
            pendingUpdateFile = file;
            new AlertDialog.Builder(this)
                    .setTitle("需要允许安装未知应用")
                    .setMessage("请允许 PhoneHUD 安装更新包，返回后会继续安装。")
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            try {
                                startActivity(new Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + getPackageName())));
                            } catch (Throwable t) {
                                Toast.makeText(MainActivity.this,
                                        "请在系统设置里允许本应用安装未知应用",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    })
                    .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            pendingUpdateFile = null;
                        }
                    })
                    .show();
            return;
        }
        launchPackageInstaller(file);
    }

    private void maybeInstallPendingUpdate() {
        if (pendingUpdateFile == null) return;
        if (Build.VERSION.SDK_INT >= 26
                && !getPackageManager().canRequestPackageInstalls()) {
            return;
        }
        File file = pendingUpdateFile;
        pendingUpdateFile = null;
        launchPackageInstaller(file);
    }

    private void launchPackageInstaller(File file) {
        if (file == null || !file.exists()) {
            Toast.makeText(this, "更新包文件不存在", Toast.LENGTH_LONG).show();
            return;
        }
        Uri uri = UpdateFileProvider.uriFor(file);
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(uri, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        install.setClipData(ClipData.newRawUri("hud-update", uri));
        try {
            startActivity(install);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开系统安装界面：" + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void initHudLoggingOnLaunch() {
        if (!prefs.getBoolean("hudLogEnabled", false)) {
            HudLog.detach();
            return;
        }
        if (!HudLog.ensureAttached(this)) {
            prefs.edit().putBoolean("hudLogEnabled", false)
                    .putBoolean("hudLogFolderPromptPending", false).apply();
        }
    }

    private void pickHudLogFolder() {
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(pick, REQ_HUD_LOG_DIR);
        } catch (Throwable t) {
            hudLogEnablePick = false;
            Toast.makeText(this, "无法打开文件夹选择器", Toast.LENGTH_LONG).show();
        }
    }

    private String hudLogFolderName(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            Cursor cursor = getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (cursor != null) {
                try {
                    if (cursor.moveToFirst()) {
                        String name = cursor.getString(0);
                        if (name != null && !name.trim().isEmpty()) return name;
                    }
                } finally {
                    cursor.close();
                }
            }
        } catch (Throwable ignored) {
        }
        return tree.getLastPathSegment() == null ? "已选文件夹" : tree.getLastPathSegment();
    }

    private void handleHudLogFolderResult(int resultCode, Intent data) {
        boolean wasPick = hudLogEnablePick;
        hudLogEnablePick = false;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            if (wasPick) {
                prefs.edit().putBoolean("hudLogEnabled", false).apply();
                if (hudLogCheck != null) hudLogCheck.setChecked(false);
                refreshHudLogUi();
                Toast.makeText(this, "未选择日志文件夹，HUD 日志未开启", Toast.LENGTH_LONG).show();
            }
            return;
        }
        Uri tree = data.getData();
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (flags == 0) {
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        }
        try {
            getContentResolver().takePersistableUriPermission(tree, flags);
        } catch (Throwable ignored) {
        }
        prefs.edit().putString("hudLogTreeUri", tree.toString())
                .putString("hudLogFolderName", hudLogFolderName(tree))
                .putBoolean("hudLogEnabled", true)
                .putBoolean("hudLogFolderPromptPending", false)
                .apply();
        boolean ok = HudLog.attach(this);
        if (!ok) {
            prefs.edit().putBoolean("hudLogEnabled", false).apply();
            if (hudLogCheck != null) hudLogCheck.setChecked(false);
            Toast.makeText(this, "日志文件夹不可写，请重新选择", Toast.LENGTH_LONG).show();
        } else {
            HudLog.log("app", "HUD 日志目录已选择：" + tree);
            Toast.makeText(this, "HUD 日志已开启", Toast.LENGTH_SHORT).show();
        }
        refreshHudLogUi();
    }

    private void refreshHudLogUi() {
        if (hudLogStatus == null) return;
        boolean enabled = prefs.getBoolean("hudLogEnabled", false);
        String folder = prefs.getString("hudLogFolderName", "");
        if (!enabled) {
            hudLogStatus.setText("HUD 日志已关闭");
            hudLogStatus.setTextColor(0xFF7E94A8);
        } else if (folder == null || folder.trim().isEmpty()) {
            hudLogStatus.setText("等待选择日志文件夹");
            hudLogStatus.setTextColor(0xFFFFBA28);
        } else {
            hudLogStatus.setText("日志目录：" + folder);
            hudLogStatus.setTextColor(0xFF00D67A);
        }
    }

    private void showHudLogShareMenu() {
        if (HudLog.folderUri(this) == null) {
            Toast.makeText(this, "请先开启 HUD 日志并选择文件夹", Toast.LENGTH_LONG).show();
            return;
        }
        String[] items = new String[]{"进入日志文件夹", "分享给桥接端"};
        new AlertDialog.Builder(this)
                .setTitle("HUD 日志分享")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) openHudLogFolder();
                        else confirmHudLogShareToBridge();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void openHudLogFolder() {
        Uri tree = HudLog.folderUri(this);
        if (tree == null) {
            Toast.makeText(this, "尚未选择 HUD 日志文件夹", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree,
                    DocumentsContract.getTreeDocumentId(tree));
            Intent open = new Intent(Intent.ACTION_VIEW);
            open.setDataAndType(dir, DocumentsContract.Document.MIME_TYPE_DIR);
            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivity(open);
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开日志文件夹，请在文件管理器中查看", Toast.LENGTH_LONG).show();
        }
    }

    private void confirmHudLogShareToBridge() {
        new AlertDialog.Builder(this)
                .setTitle("分享给桥接端")
                .setMessage("桥接端也需要开启日志获取，才能正常接收。\n\n是否确认已经开启？")
                .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        shareHudLogsToBridge();
                    }
                })
                .setNegativeButton("返回", null)
                .show();
    }

    private void shareHudLogsToBridge() {
        if (hudLogShareButton != null) hudLogShareButton.setEnabled(false);
        if (hudLogStatus != null) {
            hudLogStatus.setTextColor(0xFF7E94A8);
            hudLogStatus.setText("正在检查桥接端日志状态…");
        }
        HudLogSharer.share(this, new HudLogSharer.Callback() {
            @Override
            public void onProgress(final String text) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (hudLogStatus != null) hudLogStatus.setText(text);
                    }
                });
            }

            @Override
            public void onFinished(final boolean ok, final String message) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (hudLogShareButton != null) hudLogShareButton.setEnabled(true);
                        refreshHudLogUi();
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(ok ? "HUD 日志已分享" : "HUD 日志分享失败")
                                .setMessage(message)
                                .setPositiveButton("知道了", null)
                                .show();
                    }
                });
            }
        });
    }

    private LinearLayout buildSettingsSidebar(final AlertDialog[] dialogRef) {
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(10), dp(14), dp(10), dp(12));
        side.setBackgroundColor(0xFF060C12);

        TextView kicker = new TextView(this);
        kicker.setText("PHONE HUD");
        kicker.setTextSize(10f);
        kicker.setTextColor(0xFF3AE2FF);
        kicker.setTypeface(android.graphics.Typeface.MONOSPACE);
        kicker.setPadding(dp(8), 0, 0, 0);
        side.addView(kicker);

        TextView brand = new TextView(this);
        brand.setText("设置");
        brand.setTextSize(23f);
        brand.setTextColor(0xFFECF6FF);
        brand.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        brand.setPadding(dp(8), dp(2), 0, 0);
        side.addView(brand);

        TextView version = new TextView(this);
        version.setText("3.5.37");
        version.setTextSize(11f);
        version.setTextColor(0xFF586C80);
        version.setTypeface(android.graphics.Typeface.MONOSPACE);
        version.setPadding(dp(8), dp(2), 0, dp(12));
        side.addView(version);

        View line = new View(this);
        line.setBackgroundColor(0x552A5366);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lp.bottomMargin = dp(8);
        side.addView(line, lp);

        ScrollView navScroll = new ScrollView(this);
        navScroll.setVerticalScrollBarEnabled(true);
        navScroll.setScrollbarFadingEnabled(false);
        navScroll.setFillViewport(false);
        LinearLayout navList = new LinearLayout(this);
        navList.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < SETTINGS_PAGE_TITLES.length; i++) {
            final int index = i;
            TextView item = new TextView(this);
            item.setText(SETTINGS_PAGE_TITLES[i]);
            item.setTextSize(16f);
            item.setTextColor(0xFF7E94A8);
            item.setGravity(android.view.Gravity.CENTER_VERTICAL);
            item.setPadding(dp(16), 0, dp(8), 0);
            item.setClickable(true);
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showSettingsPage(index);
                }
            });
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(46));
            ip.bottomMargin = dp(4);
            settingsNavItems[i] = item;
            navList.addView(item, ip);
        }
        navScroll.addView(navList, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        side.addView(navScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        Button back = new Button(this);
        back.setText("← 返回 HUD");
        back.setTextColor(0xFF3AE2FF);
        back.setTextSize(13f);
        back.setBackgroundColor(0xFF0B1620);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (dialogRef[0] != null) dialogRef[0].dismiss();
            }
        });
        side.addView(back, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
        return side;
    }

    private void showSettingsPage(int index) {
        if (settingsPages == null || settingsScroll == null) return;
        index = Math.max(0, Math.min(SETTINGS_PAGE_TITLES.length - 1, index));
        settingsScroll.removeAllViews();
        settingsScroll.addView(settingsPages.pages[index], new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        settingsScroll.scrollTo(0, 0);
        if (settingsPageTitle != null) settingsPageTitle.setText(SETTINGS_PAGE_TITLES[index]);
        if (settingsPageSub != null) settingsPageSub.setText(SETTINGS_PAGE_SUBS[index]);
        for (int i = 0; i < settingsNavItems.length; i++) {
            boolean active = i == index;
            TextView item = settingsNavItems[i];
            if (item == null) continue;
            item.setTextColor(active ? 0xFFECF6FF : 0xFF7E94A8);
            item.setBackground(active ? pillBackground() : null);
        }
    }

    private GradientDrawable pillBackground() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF0A2530);
        g.setCornerRadius(dp(10));
        g.setStroke(dp(1), 0xFF1E4D5E);
        return g;
    }

    private void showSettings() {
        final AlertDialog[] dialogRef = new AlertDialog[1];
        SettingsPageHost box = new SettingsPageHost(this);
        settingsPages = box;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF04070B);
        root.addView(buildSettingsSidebar(dialogRef), new LinearLayout.LayoutParams(
                dp(196), LinearLayout.LayoutParams.MATCH_PARENT));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), 0, dp(18), 0);
        root.addView(content, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        TextView kicker = new TextView(this);
        kicker.setText("PHONE HUD // SETTINGS");
        kicker.setTextColor(0xFF3AE2FF);
        kicker.setTextSize(10f);
        kicker.setTypeface(android.graphics.Typeface.MONOSPACE);
        content.addView(kicker);

        settingsPageTitle = new TextView(this);
        settingsPageTitle.setTextSize(26f);
        settingsPageTitle.setTextColor(0xFFECF6FF);
        settingsPageTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        content.addView(settingsPageTitle);

        settingsPageSub = new TextView(this);
        settingsPageSub.setTextSize(12f);
        settingsPageSub.setTextColor(0xFF7E94A8);
        settingsPageSub.setPadding(0, 0, 0, dp(8));
        content.addView(settingsPageSub);

        View divider = new View(this);
        divider.setBackgroundColor(0xFF1C3A4A);
        content.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        settingsScroll = new ScrollView(this);
        settingsScroll.setFillViewport(true);
        settingsScroll.setVerticalScrollBarEnabled(true);
        settingsScroll.setBackgroundColor(0xFF04070B);
        content.addView(settingsScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        Button crashTop = new Button(this);
        crashTop.setText("崩溃 / 闪退日志（点此查看/分享）");
        crashTop.setTextColor(0xFFECF6FF);
        crashTop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCrashLog();
            }
        });
        box.current = 5;
        box.addView(crashTop);

        TextView sectionLog = new TextView(this);
        sectionLog.setText("日志");
        sectionLog.setTextColor(0xFF3AE2FF);
        sectionLog.setTextSize(14f);
        sectionLog.setPadding(0, dp(14), 0, dp(2));
        box.addView(sectionLog);

        hudLogCheck = new CheckBox(this);
        hudLogCheck.setText("开启 HUD 日志获取");
        hudLogCheck.setTextColor(0xFFECF6FF);
        hudLogCheck.setTextSize(15f);
        hudLogCheck.setChecked(prefs.getBoolean("hudLogEnabled", false));
        hudLogCheck.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    hudLogEnablePick = true;
                    HudLog.detach();
                    prefs.edit().remove("hudLogTreeUri").remove("hudLogFolderName").apply();
                    pickHudLogFolder();
                } else {
                    hudLogEnablePick = false;
                    prefs.edit().putBoolean("hudLogEnabled", false)
                            .putBoolean("hudLogFolderPromptPending", false).apply();
                    HudLog.detach();
                    refreshHudLogUi();
                    Toast.makeText(MainActivity.this, "HUD 日志已关闭", Toast.LENGTH_SHORT).show();
                }
            }
        });
        box.addView(hudLogCheck);

        TextView hudLogHint = new TextView(this);
        hudLogHint.setText("勾选后选择日志文件夹；开启后 HUD 写入 PhoneHUD-*.log。");
        hudLogHint.setTextColor(0xFF7E94A8);
        hudLogHint.setTextSize(12f);
        hudLogHint.setPadding(0, 0, 0, dp(6));
        box.addView(hudLogHint);

        Button hudLogPick = new Button(this);
        hudLogPick.setText("选择日志文件夹");
        hudLogPick.setTextColor(0xFFECF6FF);
        hudLogPick.setTextSize(14f);
        hudLogPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!prefs.getBoolean("hudLogEnabled", false)) {
                    Toast.makeText(MainActivity.this, "请先勾选开启 HUD 日志获取", Toast.LENGTH_SHORT).show();
                    return;
                }
                hudLogEnablePick = false;
                pickHudLogFolder();
            }
        });
        box.addView(hudLogPick);

        hudLogShareButton = new Button(this);
        hudLogShareButton.setText("日志分享");
        hudLogShareButton.setTextColor(0xFFECF6FF);
        hudLogShareButton.setTextSize(14f);
        hudLogShareButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { showHudLogShareMenu(); }
        });
        box.addView(hudLogShareButton);

        hudLogStatus = new TextView(this);
        hudLogStatus.setTextSize(12f);
        hudLogStatus.setTextColor(0xFF7E94A8);
        hudLogStatus.setPadding(0, dp(4), 0, dp(4));
        box.addView(hudLogStatus);
        refreshHudLogUi();

        TextView sectionDisplay = new TextView(this);
        sectionDisplay.setText("显示与数据源");
        sectionDisplay.setTextColor(0xFF3AE2FF);
        sectionDisplay.setTextSize(14f);
        sectionDisplay.setPadding(0, dp(14), 0, dp(2));
        box.current = 0;
        box.addView(sectionDisplay);

        CheckBox mirror = new CheckBox(this);
        mirror.setText("镜像模式（前挡风反射）");
        mirror.setTextColor(0xFFECF6FF);
        mirror.setTextSize(15f);
        mirror.setChecked(state.mirror);
        mirror.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                state.mirror = isChecked;
                prefs.edit().putBoolean("mirror", isChecked).apply();
                hud.invalidate();
            }
        });

        RadioGroup sourceGroup = new RadioGroup(this);
        sourceGroup.setOrientation(RadioGroup.VERTICAL);
        final int[] sourceModes = new int[]{SRC_AUTO, SRC_HOOK, SRC_DEMO, SRC_CAR, SRC_BT, SRC_WIFI, SRC_LINK, SRC_NONE};
        String[] sourceLabels = new String[]{
                "自动（WiFi + 蓝牙）",
                "本机猴哥魔改高德（直连 45231）",
                "演示数据（无需高德）",
                "车机版广播（同机高德）",
                "蓝牙车机（车机版采集）",
                "WiFi 车机（手机热点）",
                "高德 LinkSDK（原版高德）",
                "不接入"
        };
        for (int i = 0; i < sourceLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(3000 + i);
            rb.setText(sourceLabels[i]);
            rb.setTextColor(0xFFECF6FF);
            rb.setTextSize(15f);
            final int mode = sourceModes[i];
            rb.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    if (mode == SRC_BT) {
                        Toast.makeText(MainActivity.this,
                                "长按选蓝牙：重新选择车机蓝牙", Toast.LENGTH_SHORT).show();
                        pickBluetoothDevice();
                        return true;
                    }
                    if (mode == SRC_WIFI) {
                        Toast.makeText(MainActivity.this,
                                "长按 WiFi：查看手机热点 IP", Toast.LENGTH_SHORT).show();
                        showWifiInfoDialog();
                        return true;
                    }
                    return false;
                }
            });
            sourceGroup.addView(rb);
        }
        int checkedIndex = 0;
        for (int i = 0; i < sourceModes.length; i++) {
            if (sourceModes[i] == sourceMode) {
                checkedIndex = i;
            }
        }
        ((RadioButton) sourceGroup.getChildAt(checkedIndex)).setChecked(true);
        sourceGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int index = checkedId - 3000;
                if (index < 0 || index >= sourceModes.length) {
                    return;
                }
                sourceMode = sourceModes[index];
                prefs.edit().putInt("srcMode", sourceMode).apply();
                applySource();
            }
        });

        TextView navVendorTitle = new TextView(this);
        navVendorTitle.setText("导航数据来源");
        navVendorTitle.setTextColor(0xFF3AE2FF);
        navVendorTitle.setTextSize(14f);
        navVendorTitle.setPadding(0, dp(12), 0, dp(2));
        box.current = 1;
        box.addView(navVendorTitle);

        RadioGroup navVendorGroup = new RadioGroup(this);
        navVendorGroup.setOrientation(RadioGroup.VERTICAL);
        final int[] navVendors = new int[]{
                NAV_VENDOR_AUTO, NAV_VENDOR_AMAP, NAV_VENDOR_HOUGE
        };
        String[] navVendorLabels = new String[]{
                "自动识别（原版/魔改都接）",
                "高德原版",
                "猴哥魔改版高德"
        };
        for (int i = 0; i < navVendorLabels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(3100 + i);
            rb.setText(navVendorLabels[i]);
            rb.setTextColor(0xFFECF6FF);
            rb.setTextSize(15f);
            navVendorGroup.addView(rb);
        }
        int navChecked = 0;
        for (int i = 0; i < navVendors.length; i++) {
            if (navVendors[i] == navVendor) {
                navChecked = i;
            }
        }
        ((RadioButton) navVendorGroup.getChildAt(navChecked)).setChecked(true);
        navVendorGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                int index = checkedId - 3100;
                if (index < 0 || index >= navVendors.length) {
                    return;
                }
                navVendor = navVendors[index];
                state.navVendorPref = navVendor;
                prefs.edit().putInt("navVendor", navVendor).apply();
            }
        });
        box.current = 1;
        box.addView(navVendorGroup);

        CheckBox lightDebug = new CheckBox(this);
        lightDebug.setText("显示红绿灯原始数据（调试）");
        lightDebug.setTextColor(0xFFECF6FF);
        lightDebug.setTextSize(14f);
        lightDebug.setChecked(state.lightDebug);
        lightDebug.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                state.lightDebug = isChecked;
                prefs.edit().putBoolean("lightDebug", isChecked).apply();
                hud.invalidate();
            }
        });
        box.current = 0;
        box.addView(lightDebug);

        TextView lightOffsetLabel = new TextView(this);
        lightOffsetLabel.setTextColor(0xFFECF6FF);
        lightOffsetLabel.setTextSize(14f);
        lightOffsetLabel.setText("红绿灯补偿：" + signedSeconds(state.lightOffsetSec));
        box.current = 2;
        box.addView(lightOffsetLabel);

        android.widget.SeekBar lightOffsetBar = new android.widget.SeekBar(this);
        lightOffsetBar.setMax(20);
        lightOffsetBar.setProgress(state.lightOffsetSec + 10);
        lightOffsetBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar seekBar, int progress, boolean fromUser) {
                int value = progress - 10;
                state.lightOffsetSec = value;
                prefs.edit().putInt("lightOffset", value).apply();
                lightOffsetLabel.setText("红绿灯补偿：" + signedSeconds(value));
                hud.invalidate();
            }

            @Override public void onStartTrackingTouch(android.widget.SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar seekBar) { }
        });
        box.current = 2;
        box.addView(lightOffsetBar);

        TextView speedCompTitle = new TextView(this);
        speedCompTitle.setText("OBD 车速补偿（km/h）");
        speedCompTitle.setTextColor(0xFF3AE2FF);
        speedCompTitle.setTextSize(14f);
        speedCompTitle.setPadding(0, dp(14), 0, dp(2));
        box.current = 2;
        box.addView(speedCompTitle);

        TextView speedCompNote = new TextView(this);
        speedCompNote.setText("仅作用于 OBD 表显；边界值 30/60/90/120 归入前一档；平均油耗仍用原始车速。");
        speedCompNote.setTextColor(0xFF7E94A8);
        speedCompNote.setTextSize(12f);
        box.current = 2;
        box.addView(speedCompNote);

        String[] speedRanges = {"10-30", "30-60", "60-90", "90-120", "120-150"};
        for (int i = 0; i < speedComp.length; i++) {
            final int idx = i;
            final TextView label = new TextView(this);
            label.setText("  " + speedRanges[i] + " km/h：" + signedKmh(speedComp[i]));
            label.setTextColor(0xFFECF6FF);
            label.setTextSize(14f);
            box.current = 2;
            box.addView(label);

            android.widget.SeekBar bar = new android.widget.SeekBar(this);
            bar.setMax(20);
            bar.setProgress(speedComp[i] + 5);
            bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(android.widget.SeekBar seekBar, int progress,
                                              boolean fromUser) {
                    int value = progress - 5;
                    speedComp[idx] = value;
                    prefs.edit().putInt("speedComp" + idx, value).apply();
                    label.setText("  " + speedRanges[idx] + " km/h：" + signedKmh(value));
                    hud.invalidate();
                }

                @Override public void onStartTrackingTouch(android.widget.SeekBar seekBar) { }
                @Override public void onStopTrackingTouch(android.widget.SeekBar seekBar) { }
            });
            box.current = 2;
            box.addView(bar);
        }

        CheckBox demoSpeed = new CheckBox(this);
        demoSpeed.setText("无 GPS 时演示车速");
        demoSpeed.setTextColor(0xFFECF6FF);
        demoSpeed.setTextSize(15f);
        demoSpeed.setChecked(state.demoSpeed);
        demoSpeed.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                state.demoSpeed = isChecked;
                prefs.edit().putBoolean("demospeed", isChecked).apply();
            }
        });

        Button btPick = new Button(this);
        btPick.setText("选择车机蓝牙");
        btPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickBluetoothDevice();
            }
        });

        Button wifiPick = new Button(this);
        wifiPick.setText("设置车机 WiFi");
        wifiPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWifiInfoDialog();
            }
        });

        Button export = new Button(this);
        export.setText("导出车机广播采集");
        export.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportCapture();
            }
        });

        Button crashLog = new Button(this);
        crashLog.setText("崩溃 / 闪退日志");
        crashLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCrashLog();
            }
        });

        Button next = new Button(this);
        next.setText("下一个路口（调试）");
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nav.nextManeuver();
                hud.invalidate();
            }
        });

        TextView note = new TextView(this);
        note.setText("导航来源：自动（WiFi+蓝牙）/ 演示 / 同机车机广播 / 蓝牙 / WiFi / LinkSDK。\n"
                + "自动模式会同时开 WiFi 服务和蓝牙；有哪个数据就用哪个。\n"
                + "手机开热点，HUD 监听 19800；CarBridge 里填手机 IP + 19800。\n"
                + "最近帧：ICON=" + state.lastIcon + " NEW_ICON=" + state.lastNewIcon
                + " NEXT=" + state.lastRoad
                + " EXIT_NAME=" + state.lastExitName
                + " EXIT_DIR=" + state.lastExitDir
                + " LIGHT=" + state.lastLightRaw
                + " N=" + state.lights.size()
                + " LIGHT_N=" + state.lightFrames
                + " LIGHT_DATA=" + state.lastLightData
                + " LIMIT=" + (state.limitKnown ? state.limit : "无")
                + " SPEED=" + Math.round(state.speedKmh)
                + " GPS=" + Math.round(state.gpsSpeedKmh)
                + " CAR_MS=" + (state.lastCarSpeedMs > 0
                    ? (SystemClock.elapsedRealtime() - state.lastCarSpeedMs) : -1)
                + " NIGHT=" + (state.nightMode ? 1 : 0)
                + " DN_MS=" + (state.lastDayNightMs > 0
                    ? (SystemClock.elapsedRealtime() - state.lastDayNightMs) : -1));
        note.setTextColor(0xFF7E94A8);
        note.setTextSize(13f);
        note.setPadding(0, dp(12), 0, 0);

        CheckBox bootStart = new CheckBox(this);
        bootStart.setText("开机自动启动 HUD");
        bootStart.setTextColor(0xFFECF6FF);
        bootStart.setTextSize(15f);
        bootStart.setChecked(prefs.getBoolean("bootStart", true));
        bootStart.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                prefs.edit().putBoolean("bootStart", isChecked).apply();
            }
        });

        box.current = 0;
        box.addView(mirror);

        TextView sectionBoot = new TextView(this);
        sectionBoot.setText("开机与权限");
        sectionBoot.setTextColor(0xFF3AE2FF);
        sectionBoot.setTextSize(14f);
        sectionBoot.setPadding(0, dp(14), 0, dp(2));
        box.current = 3;
        box.addView(sectionBoot);
        box.current = 3;
        box.addView(bootStart);

        TextView bootNote = new TextView(this);
        bootNote.setText("开机自启需要「显示在其他应用上层」权限；否则 Android 会拦截后台启动 HUD。");
        bootNote.setTextColor(0xFF7E94A8);
        bootNote.setTextSize(12f);
        bootNote.setPadding(0, 0, 0, dp(6));
        box.current = 3;
        box.addView(bootNote);

        Button overlay = new Button(this);
        overlay.setText("授予后台弹出/悬浮窗权限");
        overlay.setTextColor(0xFFECF6FF);
        overlay.setTextSize(14f);
        overlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this,
                            "请在系统设置里允许显示在其他应用上层", Toast.LENGTH_LONG).show();
                }
            }
        });
        box.current = 4;
        box.addView(overlay);

        Button locPerm = new Button(this);
        boolean locOk = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        locPerm.setText(locOk ? "定位权限：已授权" : "定位权限：未授权，点击授权");
        locPerm.setTextColor(0xFFECF6FF);
        locPerm.setTextSize(14f);
        locPerm.setEnabled(!locOk);
        locPerm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                }, REQ_LOCATION);
            }
        });
        box.current = 4;
        box.addView(locPerm);

        Button btPerm = new Button(this);
        boolean btOk = Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
        btPerm.setText(btOk ? "蓝牙权限：已授权" : "蓝牙权限：未授权，点击授权");
        btPerm.setTextColor(0xFFECF6FF);
        btPerm.setTextSize(14f);
        btPerm.setEnabled(!btOk);
        btPerm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT >= 31) {
                    requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
                } else {
                    pickBluetoothDevice();
                }
            }
        });
        box.current = 4;
        box.addView(btPerm);

        TextView sectionPower = new TextView(this);
        sectionPower.setText("断开与电源");
        sectionPower.setTextColor(0xFF3AE2FF);
        sectionPower.setTextSize(14f);
        sectionPower.setPadding(0, dp(14), 0, dp(2));
        box.current = 3;
        box.addView(sectionPower);

        CheckBox screenOff = new CheckBox(this);
        screenOff.setText("WiFi+蓝牙都断开后自动熄屏");
        screenOff.setTextColor(0xFFECF6FF);
        screenOff.setTextSize(15f);
        screenOff.setChecked(prefs.getBoolean("screenOff", false));
        screenOff.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                prefs.edit().putBoolean("screenOff", isChecked).apply();
            }
        });
        box.current = 3;
        box.addView(screenOff);

        LinearLayout delayRow = new LinearLayout(this);
        delayRow.setOrientation(LinearLayout.HORIZONTAL);
        delayRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView delayLabel = new TextView(this);
        delayLabel.setText("断开后等待");
        delayLabel.setTextColor(0xFF7E94A8);
        delayLabel.setTextSize(14f);
        delayRow.addView(delayLabel);

        final int[] delays = new int[]{60, 120, 300, 600, -1};
        Spinner delaySpinner = new Spinner(this);
        String[] delayTexts = new String[]{"60 秒", "2 分钟", "5 分钟", "10 分钟", "永不"};
        ArrayAdapter<String> delayAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, delayTexts);
        delaySpinner.setAdapter(delayAdapter);
        int savedDelay = prefs.getInt("screenOffDelay", 60);
        int selected = 0;
        for (int i = 0; i < delays.length; i++) {
            if (delays[i] == savedDelay) {
                selected = i;
            }
        }
        delaySpinner.setSelection(selected);
        delaySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                prefs.edit().putInt("screenOffDelay", delays[position]).apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        delayRow.addView(delaySpinner);
        box.current = 3;
        box.addView(delayRow);

        Button admin = new Button(this);
        boolean active = dpm != null && dpm.isAdminActive(screenAdmin);
        admin.setText(active ? "自动熄屏权限：已授权" : "授予自动熄屏权限（设备管理员）");
        admin.setTextColor(0xFFECF6FF);
        admin.setTextSize(14f);
        admin.setEnabled(!active);
        admin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
                    intent.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, screenAdmin);
                    intent.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                            "仅用于车机断开后自动锁定/熄屏");
                    startActivity(intent);
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "无法打开设备管理员设置",
                            Toast.LENGTH_LONG).show();
                }
            }
        });
        box.current = 4;
        box.addView(admin);

        TextView sectionSource = new TextView(this);
        sectionSource.setText("导航数据源");
        sectionSource.setTextColor(0xFF3AE2FF);
        sectionSource.setTextSize(14f);
        sectionSource.setPadding(0, dp(14), 0, dp(2));
        box.current = 1;
        box.addView(sectionSource);
        box.current = 1;
        box.addView(sourceGroup);
        box.current = 1;
        box.addView(demoSpeed);
        box.current = 1;
        box.addView(btPick);
        box.current = 1;
        box.addView(wifiPick);
        box.current = 6;
        box.addView(export);
        box.current = 6;
        box.addView(next);
        box.current = 6;
        box.addView(note);

        String laneData = state.lastLaneData == null ? "" : state.lastLaneData;
        if (laneData.length() > 180) {
            laneData = laneData.substring(0, 180) + "...";
        }
        TextView laneNote = new TextView(this);
        laneNote.setText("LANE_N=" + state.laneFrames + "\nLANE_DATA=" + laneData);
        laneNote.setTextColor(0xFF6E8496);
        laneNote.setTextSize(11f);
        laneNote.setPadding(0, dp(8), 0, 0);
        box.current = 6;
        box.addView(laneNote);

        TextView sectionAbout = new TextView(this);
        sectionAbout.setText("关于");
        sectionAbout.setTextColor(0xFF3AE2FF);
        sectionAbout.setTextSize(14f);
        sectionAbout.setPadding(0, dp(14), 0, dp(2));
        box.current = 6;
        box.addView(sectionAbout);

        TextView about = new TextView(this);
        about.setText("PhoneHUD 3.5.37\nHUD 更新接收：19802（等待 CarBridge 推送）");
        about.setTextColor(0xFFB8D8E8);
        about.setTextSize(14f);
        box.current = 6;
        box.addView(about);

        AlertDialog dialog = new AlertDialog.Builder(this,
                android.R.style.Theme_Material_NoActionBar_Fullscreen)
                .setView(root)
                .create();
        dialogRef[0] = dialog;
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                hideSystemUi();
            }
        });
        dialog.show();
        showSettingsPage(0);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF04070B));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
        }
    }

    private void logLifecycle(String event) {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.File file = new java.io.File(dir, "lifecycle.txt");
            if (file.length() > 64 * 1024) file.delete();
            java.io.FileWriter out = new java.io.FileWriter(file, true);
            out.write(new java.text.SimpleDateFormat("MM-dd HH:mm:ss",
                    java.util.Locale.US).format(new java.util.Date()) + " " + event + "\n");
            out.close();
        } catch (Throwable ignored) {
        }
    }

    private void showCrashLog() {
        StringBuilder text = new StringBuilder();
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir != null) {
                java.io.File crash = new java.io.File(dir, "crash.txt");
                java.io.File life = new java.io.File(dir, "lifecycle.txt");
                if (crash.exists()) {
                    text.append("==== crash.txt ====\n");
                    text.append(readText(crash, 12000));
                }
                if (life.exists()) {
                    text.append("\n==== lifecycle.txt ====\n");
                    text.append(readText(life, 4000));
                }
            }
        } catch (Throwable t) {
            text.append(t);
        }
        if (text.length() == 0) {
            text.append("暂无崩溃日志。\n如果只是被系统杀进程，crash.txt 不会产生，需要看 lifecycle.txt。");
        }
        final String logText = text.toString();
        new AlertDialog.Builder(this)
                .setTitle("崩溃 / 闪退日志")
                .setMessage(logText)
                .setPositiveButton("关闭", null)
                .setNeutralButton("分享日志", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        try {
                            Intent share = new Intent(Intent.ACTION_SEND);
                            share.setType("text/plain");
                            share.putExtra(Intent.EXTRA_SUBJECT, "PhoneHUD 崩溃日志");
                            share.putExtra(Intent.EXTRA_TEXT, logText);
                            startActivity(Intent.createChooser(share, "分享日志"));
                        } catch (Throwable ignored) {
                        }
                    }
                })
                .show();
    }

    private static String readText(java.io.File file, int max) throws java.io.IOException {
        java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.FileReader(file));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null && sb.length() < max) {
            sb.append(line).append('\n');
        }
        reader.close();
        return sb.toString();
    }

    private void applySource() {
        HudLog.log("source", "apply sourceMode=" + sourceMode);
        releaseWifiLock();
        carSource.stop();
        linkSource.stop();
        if (btSource != null) {
            btSource.stop();
        }
        if (wifiSource != null) {
            wifiSource.stop();
        }
        nav.setEnabled(false);
        state.demo = false;
        state.navLinked = false;
        state.trafficKm = null;
        state.incident = "";
        state.limitKnown = false;
        state.carSpeedValid = false;
        state.autoMode = false;
        state.cruise = false;

        if (sourceMode == SRC_CAR) {
            state.source = "car";
            carSource.start();
        } else if (sourceMode == SRC_LINK) {
            state.source = "link";
            state.linkSpeedValid = false;
            state.lastLinkFrameMs = 0L;
            linkSource.start();
        } else if (sourceMode == SRC_BT) {
            state.source = "bt";
            state.lastBtFrameMs = 0L;
            if (btMac == null || btMac.isEmpty()) {
                Toast.makeText(this, "先选择车机蓝牙", Toast.LENGTH_LONG).show();
                pickBluetoothDevice();
            } else {
                startBt();
            }
        } else if (sourceMode == SRC_WIFI) {
            state.source = "wifi";
            state.lastWifiFrameMs = 0L;
            startWifi();
        } else if (sourceMode == SRC_AUTO) {
            state.source = "auto";
            state.autoMode = true;
            state.lastBtFrameMs = 0L;
            state.lastWifiFrameMs = 0L;
            startWifi();
            if (btMac != null && !btMac.isEmpty()) {
                startBt();
            }
        } else if (sourceMode == SRC_HOOK) {
            state.source = "hook";
            carSource.start();
            hookSource.start();
        } else if (sourceMode == SRC_DEMO) {
            state.source = "demo";
            state.limitKnown = true;
            nav.setEnabled(true);
        } else {
            state.source = "none";
        }
        hud.invalidate();
    }

    // ------------------------------------------------------------ window

    private void hideSystemUi() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private boolean ensureBtPermission() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
            return false;
        }
        return true;
    }

    private void startBt() {
        if (btMac == null || btMac.isEmpty()) {
            return;
        }
        if (!ensureBtPermission()) {
            return;
        }
        if (btSource != null) {
            btSource.start(btMac);
        }
    }

    private void pickBluetoothDevice() {
        if (!ensureBtPermission()) {
            pendingBtPick = true;
            return;
        }
        pendingBtPick = false;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            Toast.makeText(this, "手机没有蓝牙", Toast.LENGTH_LONG).show();
            return;
        }
        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (Throwable t) {
            Toast.makeText(this, "读取已配对设备失败: " + t.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (bonded == null || bonded.isEmpty()) {
            Toast.makeText(this, "先在系统蓝牙里和车机配对，再回来选", Toast.LENGTH_LONG).show();
            return;
        }
        final List<String> labels = new ArrayList<>();
        final List<String> macs = new ArrayList<>();
        for (BluetoothDevice device : bonded) {
            String name;
            String address;
            try {
                name = device.getName();
                address = device.getAddress();
            } catch (Throwable t) {
                continue;
            }
            labels.add((name == null ? "未命名" : name) + "\n" + address);
            macs.add(address);
        }
        if (macs.isEmpty()) {
            Toast.makeText(this, "没有可用的已配对设备", Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("选择车机蓝牙")
                .setItems(labels.toArray(new String[0]),
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                btMac = macs.get(which);
                                prefs.edit().putString("btMac", btMac).apply();
                                Toast.makeText(MainActivity.this,
                                        "已选择: " + btMac, Toast.LENGTH_SHORT).show();
                                if (sourceMode == SRC_BT) {
                                    startBt();
                                }
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    private void startWifi() {
        acquireWifiLock();
        if (wifiSource != null) {
            wifiSource.start(wifiPort);
        }
    }

    private void acquireWifiLock() {
        try {
            if (wifiLock == null) {
                WifiManager manager = (WifiManager) getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                if (manager == null) {
                    return;
                }
                wifiLock = manager.createWifiLock(
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PhoneHUD:wifi");
                wifiLock.setReferenceCounted(false);
            }
            if (!wifiLock.isHeld()) {
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWifiLock() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Throwable ignored) {
        }
    }

    private void showWifiInfoDialog() {
        String ip = WifiDiscovery.localIp();
        new AlertDialog.Builder(this)
                .setTitle("手机热点 WiFi")
                .setMessage("手机 IP：" + (ip == null ? "未连接" : ip)
                        + "\n监听端口：" + WifiNavSource.PORT
                        + "\n\n车机 CarBridge 里填这个手机 IP 和端口。"
                        + "\n手机开热点，车机连手机热点最稳。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showWifiDialog() {
        int pad = dp(18);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(box);

        TextView hostLabel = new TextView(this);
        hostLabel.setText("车机 IP（CarBridge 界面显示的 WiFi 地址）");
        hostLabel.setTextColor(0xFFECF6FF);
        hostLabel.setTextSize(14f);
        box.addView(hostLabel);

        final EditText host = new EditText(this);
        host.setHint("192.168.43.1");
        host.setText(wifiHost);
        host.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(host);

        TextView portLabel = new TextView(this);
        portLabel.setText("端口（默认 8765）");
        portLabel.setTextColor(0xFFECF6FF);
        portLabel.setTextSize(14f);
        portLabel.setPadding(0, dp(10), 0, 0);
        box.addView(portLabel);

        final EditText port = new EditText(this);
        port.setText(String.valueOf(wifiPort));
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        box.addView(port);

        Button scan = new Button(this);
        scan.setText("自动扫描车机");
        box.addView(scan);
        scan.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scan.setEnabled(false);
                scan.setText("扫描中…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final List<WifiDiscovery.Device> devices =
                                WifiDiscovery.discover(2500);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                scan.setEnabled(true);
                                scan.setText("自动扫描车机");
                                if (devices.isEmpty()) {
                                    String ip = WifiDiscovery.localIp();
                                    Toast.makeText(MainActivity.this,
                                            "没扫到车机。手机 WiFi IP: "
                                                    + (ip == null ? "未连接" : ip)
                                                    + "\n确认车机在同一 WiFi、关闭 AP 隔离，"
                                                    + "或手动填 CarBridge 显示的 IP",
                                            Toast.LENGTH_LONG).show();
                                    return;
                                }
                                if (devices.size() == 1) {
                                    WifiDiscovery.Device device = devices.get(0);
                                    host.setText(device.ip);
                                    port.setText(String.valueOf(device.port));
                                    Toast.makeText(MainActivity.this,
                                            "已找到: " + device.name + " " + device.ip,
                                            Toast.LENGTH_SHORT).show();
                                    return;
                                }
                                final String[] labels = new String[devices.size()];
                                for (int i = 0; i < devices.size(); i++) {
                                    WifiDiscovery.Device device = devices.get(i);
                                    labels[i] = device.name + "\n" + device.ip
                                            + ":" + device.port;
                                }
                                new AlertDialog.Builder(MainActivity.this,
                                        android.R.style.Theme_Material_Dialog_Alert)
                                        .setTitle("选择车机")
                                        .setItems(labels,
                                                new android.content.DialogInterface.OnClickListener() {
                                                    @Override
                                                    public void onClick(
                                                            android.content.DialogInterface dialog,
                                                            int which) {
                                                        WifiDiscovery.Device device =
                                                                devices.get(which);
                                                        host.setText(device.ip);
                                                        port.setText(String.valueOf(device.port));
                                                    }
                                                })
                                        .setNegativeButton("取消", null)
                                        .show();
                            }
                        });
                    }
                }).start();
            }
        });

        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("车机 WiFi")
                .setView(scroll)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String hostText = host.getText().toString().trim();
                        int portValue;
                        try {
                            portValue = Integer.parseInt(port.getText().toString().trim());
                        } catch (Throwable t) {
                            portValue = 8765;
                        }
                        if (hostText.isEmpty() || portValue <= 0 || portValue > 65535) {
                            Toast.makeText(MainActivity.this, "IP 或端口不正确",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        wifiHost = hostText;
                        wifiPort = portValue;
                        prefs.edit().putString("wifiHost", wifiHost)
                                .putInt("wifiPort", wifiPort).apply();
                        if (sourceMode == SRC_WIFI) {
                            wifiSource.stop();
                            startWifi();
                        }
                        Toast.makeText(MainActivity.this,
                                "已保存: " + wifiHost + ":" + wifiPort, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void exportCapture() {
        File file = carSource == null ? null : carSource.getCaptureFile();
        if (file == null || !file.exists() || file.length() == 0L) {
            Toast.makeText(this, "还没有车机广播采集，先切到车机广播跑一段", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, file.getName());
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (Throwable t) {
            Toast.makeText(this, "没有文件选择器: " + t.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_HUD_LOG_DIR) {
            handleHudLogFolderResult(resultCode, data);
            return;
        }
        if (requestCode != REQ_EXPORT || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        File file = carSource == null ? null : carSource.getCaptureFile();
        if (file == null || !file.exists()) {
            return;
        }
        try {
            InputStream in = new FileInputStream(file);
            OutputStream out = getContentResolver().openOutputStream(data.getData());
            if (out == null) {
                in.close();
                return;
            }
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                out.write(buffer, 0, n);
            }
            in.close();
            out.close();
            Toast.makeText(this, "采集已导出，可以发给开发者", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "导出失败: " + t.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static String formatDuration(long ms) {
        long total = Math.max(0L, ms / 1000L);
        long h = total / 3600L;
        long m = (total % 3600L) / 60L;
        long s = total % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }
    private static String signedSeconds(int value) {
        return value > 0 ? "+" + value + " 秒" : (value + " 秒");
    }

    private static String signedKmh(int value) {
        return value > 0 ? "+" + value : String.valueOf(value);
    }

    private float applySpeedComp(float raw) {
        if (raw <= 0f) return 0f;
        if (raw < 10f) return raw;
        int idx;
        if (raw <= 30f) idx = 0;
        else if (raw <= 60f) idx = 1;
        else if (raw <= 90f) idx = 2;
        else if (raw <= 120f) idx = 3;
        else idx = 4;
        return Math.max(0f, raw + speedComp[idx]);
    }
}
