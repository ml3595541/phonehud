package com.dsh.phonehud;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.wifi.WifiManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import android.widget.ScrollView;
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
    private static final int SRC_DEMO = 0;
    private static final int SRC_CAR = 1;
    private static final int SRC_NONE = 2;
    private static final int SRC_LINK = 3;
    private static final int SRC_BT = 4;
    private static final int SRC_WIFI = 5;
    private static final int SRC_AUTO = 6;

    private HudState state;
    private HudView hud;
    private MockNavSource nav;
    private GpsSpeedSource gps;
    private CarBroadcastSource carSource;
    private AmapLinkSource linkSource;
    private BluetoothNavSource btSource;
    private WifiNavSource wifiSource;
    private String btMac = "";
    private String wifiHost = "";
    private int wifiPort = 19800;
    private boolean pendingBtPick;
    private SharedPreferences prefs;
    private int sourceMode = SRC_DEMO;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastTick;
    private long tripStart;
    private float tripMeters;
    private boolean gpsRunning;
    private boolean batteryRegistered;
    private WifiManager.WifiLock wifiLock;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            long now = System.currentTimeMillis();
            if (lastTick == 0L) {
                lastTick = now - 160L;
            }
            float dt = Math.min(0.25f, (now - lastTick) / 1000f);
            lastTick = now;

            long noFixMs = now - state.lastGpsMs;
            // 演示车速只在“演示数据”模式生效；车机/蓝牙/WiFi/Link 等真实来源等待数据时
            // 不能自己编一个速度出来，否则 HUD 会一直跳。
            boolean useDemoSpeed = sourceMode == SRC_DEMO
                    && (!gpsRunning || (state.demoSpeed && noFixMs > 30000L));
            if (useDemoSpeed) {
                state.speedKmh = (float) (72.0 + Math.sin(now / 9000.0) * 18.0);
                state.gpsOn = false;
            }

            nav.tick(dt, state.speedKmh);
            tripMeters += Math.max(0f, state.speedKmh) / 3.6f * dt;
            state.tripKm = tripMeters / 1000f;
            state.tripTime = formatDuration(now - tripStart);

            Calendar cal = Calendar.getInstance();
            state.clock = String.format(Locale.US, "%02d:%02d",
                    cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));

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

            hud.invalidate();
            handler.postDelayed(this, 160L);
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
        state = new HudState();
        state.mirror = prefs.getBoolean("mirror", false);
        state.demoSpeed = prefs.getBoolean("demospeed", true);
        if (!prefs.getBoolean("autoDefaultV1", false)) {
            sourceMode = SRC_AUTO;
            prefs.edit().putInt("srcMode", SRC_AUTO)
                    .putBoolean("autoDefaultV1", true).apply();
        } else {
            sourceMode = prefs.getInt("srcMode", SRC_AUTO);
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
                hud.postInvalidate();
            }
        });
        wifiSource = new WifiNavSource(state, new WifiNavSource.Listener() {
            @Override
            public void onFrame() {
                hud.postInvalidate();
            }

            @Override
            public void onStatus(boolean connected, String text) {
                state.wifiConnected = connected;
                state.wifiStatus = text;
                if (connected) {
                    state.source = "wifi";
                }
                hud.postInvalidate();
            }
        });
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

        tripStart = System.currentTimeMillis();

        if (!prefs.getBoolean("hint", false)) {
            prefs.edit().putBoolean("hint", true).apply();
            Toast.makeText(this, "双击切换镜像 · 长按打开设置", Toast.LENGTH_LONG).show();
        }

        ensureLocation();
    }

    @Override
    protected void onResume() {
        super.onResume();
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
        if (sourceMode == SRC_AUTO && btMac != null && !btMac.isEmpty()) {
            startBt();
        }

        if (!gpsRunning
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED) {
            startGps();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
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
        releaseWifiLock();
        if (gps != null) {
            gps.stop();
            gps = null;
        }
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

    private void startGps() {
        if (gpsRunning) {
            return;
        }
        gps = new GpsSpeedSource(this, new GpsSpeedSource.Listener() {
            @Override
            public void onSpeed(float kmh, int sats, int satsUsed, boolean fix) {
                state.gpsSpeedKmh = kmh;
                boolean carSpeed = (sourceMode == SRC_CAR || sourceMode == SRC_BT
                        || sourceMode == SRC_WIFI || sourceMode == SRC_AUTO)
                        && state.carSpeedValid
                        && SystemClock.elapsedRealtime() - state.lastCarSpeedMs < 3000L;
                boolean linkSpeed = sourceMode == SRC_LINK && state.linkSpeedValid
                        && SystemClock.elapsedRealtime() - state.lastLinkSpeedMs < 3000L;
                if (!carSpeed && !linkSpeed) {
                    state.speedKmh = kmh;
                }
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

    private void showSettings() {
        int pad = dp(20);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(box);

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
        final int[] sourceModes = new int[]{SRC_AUTO, SRC_DEMO, SRC_CAR, SRC_BT, SRC_WIFI, SRC_LINK, SRC_NONE};
        String[] sourceLabels = new String[]{
                "自动（WiFi + 蓝牙）",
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
                + " LIMIT=" + (state.limitKnown ? state.limit : "无"));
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

        box.addView(mirror);
        box.addView(bootStart);

        TextView bootNote = new TextView(this);
        bootNote.setText("开机自启需要「显示在其他应用上层」权限；否则 Android 会拦截后台启动 HUD。");
        bootNote.setTextColor(0xFF7E94A8);
        bootNote.setTextSize(12f);
        bootNote.setPadding(0, 0, 0, dp(6));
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
        box.addView(overlay);

        box.addView(sourceGroup);
        box.addView(demoSpeed);
        box.addView(btPick);
        box.addView(wifiPick);
        box.addView(export);
        box.addView(next);
        box.addView(note);

        AlertDialog dialog = new AlertDialog.Builder(this,
                android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("HUD 设置")
                .setView(scroll)
                .setNegativeButton("关闭", null)
                .create();
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                hideSystemUi();
            }
        });
        dialog.show();
    }

    private void applySource() {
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
}
