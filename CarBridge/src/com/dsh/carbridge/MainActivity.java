package com.dsh.carbridge;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * 车机端入口：权限页 + 启停桥接 + 保活提示。
 */
public class MainActivity extends Activity {

    private static final int REQ_BT = 2001;
    private static final int REQ_ENABLE = 2002;
    private static final int REQ_NOTIF = 2003;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private TextView info;
    private Button toggle;

    private TextView btState;
    private Button btAction;
    private TextView notifState;
    private Button notifAction;
    private TextView batteryState;
    private Button batteryAction;
    private TextView a11yState;
    private Button a11yAction;

    private boolean pendingStart;
    private boolean btRequested;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            updateInfo();
            refreshPermissions();
            handler.postDelayed(this, 1000L);
        }
    };

    private static class Row {
        final TextView state;
        final Button action;

        Row(TextView state, Button action) {
            this.state = state;
            this.action = action;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF04070B);
            getWindow().setNavigationBarColor(0xFF04070B);
        }
        adapter = BluetoothAdapter.getDefaultAdapter();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF04070B);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView kicker = new TextView(this);
        kicker.setText("CAR BRIDGE // RELAY");
        kicker.setTextSize(11f);
        kicker.setTextColor(0xFF3AE2FF);
        spacing(kicker, 0.22f);
        kicker.setTypeface(Typeface.MONOSPACE);
        root.addView(kicker);

        TextView title = new TextView(this);
        title.setText("车机桥接插件");
        title.setTextSize(28f);
        title.setTextColor(0xFFECF6FF);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(4), 0, 0);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("AMAP AUTO  →  PHONE HUD");
        subtitle.setTextSize(12f);
        subtitle.setTextColor(0xFF7E94A8);
        spacing(subtitle, 0.12f);
        subtitle.setTypeface(Typeface.MONOSPACE);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        View line = new View(this);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lineParams.bottomMargin = dp(14);
        line.setLayoutParams(lineParams);
        line.setBackgroundColor(0x553AE2FF);
        root.addView(line);

        TextView hint = new TextView(this);
        hint.setText("采集高德车机版广播，通过蓝牙 SPP + WiFi 双通道发给手机 HUD。\n"
                + "WiFi 稳定时优先 WiFi，断开后自动切蓝牙；手机开热点时无需手动填 IP。");
        hint.setTextSize(13f);
        hint.setTextColor(0xFFA8C0D0);
        hint.setLineSpacing(dp(3), 1f);
        hint.setPadding(0, 0, 0, dp(14));
        root.addView(hint);

        info = new TextView(this);
        info.setTextSize(12f);
        info.setTextColor(0xFFB8D8E8);
        info.setTypeface(Typeface.MONOSPACE);
        info.setLineSpacing(dp(3), 1f);
        info.setPadding(dp(14), dp(14), dp(14), dp(14));
        info.setBackground(panel(0xFF0B131B, 0x553AE2FF, 12));
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        infoParams.bottomMargin = dp(14);
        root.addView(info, infoParams);

        toggle = new Button(this);
        toggle.setText("启动桥接");
        stylePrimary(toggle);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (BridgeService.running) {
                    stopService(new Intent(MainActivity.this, BridgeService.class));
                } else {
                    startBridge();
                }
            }
        });
        root.addView(toggle);

        Button phoneCfg = new Button(this);
        phoneCfg.setText("设置手机 IP / 自动搜索");
        styleGhost(phoneCfg);
        phoneCfg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPhoneIpDialog();
            }
        });
        root.addView(phoneCfg);

        Button obdPage = new Button(this);
        obdPage.setText("OBD 数据");
        styleGhost(obdPage);
        obdPage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, ObdActivity.class));
            }
        });
        root.addView(obdPage);

        LinearLayout bootCard = new LinearLayout(this);
        bootCard.setOrientation(LinearLayout.VERTICAL);
        bootCard.setPadding(dp(14), dp(10), dp(14), dp(10));
        bootCard.setBackground(panel(0xFF0B131B, 0x333AE2FF, 12));
        LinearLayout.LayoutParams bootParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bootParams.topMargin = dp(10);
        root.addView(bootCard, bootParams);

        android.widget.CheckBox autoStart = new android.widget.CheckBox(this);
        autoStart.setText("开机自动启动桥接");
        autoStart.setTextSize(14f);
        autoStart.setTextColor(0xFFECF6FF);
        autoStart.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("autoStart", true));
        autoStart.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("autoStart", isChecked).apply();
                if (isChecked) {
                    KeepAlive.schedule(MainActivity.this);
                } else {
                    KeepAlive.cancel(MainActivity.this);
                }
            }
        });
        bootCard.addView(autoStart);

        android.widget.CheckBox openAuto = new android.widget.CheckBox(this);
        openAuto.setText("打开 App 自动启动桥接");
        openAuto.setTextSize(14f);
        openAuto.setTextColor(0xFFECF6FF);
        openAuto.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("openAutoStart", true));
        openAuto.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("openAutoStart", isChecked).apply();
            }
        });
        bootCard.addView(openAuto);

        android.widget.CheckBox autoHotspot = new android.widget.CheckBox(this);
        autoHotspot.setText("启动桥接时自动开启车机热点");
        autoHotspot.setTextSize(14f);
        autoHotspot.setTextColor(0xFFECF6FF);
        autoHotspot.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("autoHotspot", false));
        autoHotspot.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("autoHotspot", isChecked).apply();
            }
        });
        bootCard.addView(autoHotspot);

        Button hotspotNow = new Button(this);
        hotspotNow.setText("立即开启车机热点");
        styleGhost(hotspotNow);
        hotspotNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hotspotNow.setEnabled(false);
                HotspotController.enable(MainActivity.this, new HotspotController.Callback() {
                    @Override
                    public void onResult(boolean ok, String message) {
                        hotspotNow.setEnabled(true);
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                        if (!ok) {
                            try {
                                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
            }
        });
        bootCard.addView(hotspotNow);

        TextView bootHint = new TextView(this);
        bootHint.setText("需要系统允许自启动；部分车机还要加电池白名单。");
        bootHint.setTextSize(11f);
        bootHint.setTextColor(0xFF6E8496);
        bootCard.addView(bootHint);

        TextView navSourceTitle = new TextView(this);
        navSourceTitle.setText("导航数据来源");
        navSourceTitle.setTextSize(16f);
        navSourceTitle.setTextColor(0xFF3AE2FF);
        navSourceTitle.setPadding(0, dp(14), 0, dp(4));
        root.addView(navSourceTitle);

        android.widget.RadioGroup navSourceGroup = new android.widget.RadioGroup(this);
        navSourceGroup.setOrientation(android.widget.RadioGroup.VERTICAL);
        String[] navSourceLabels = new String[]{
                "自动（先试魔改 45231，再走原版广播）",
                "高德原版（标准广播）",
                "猴哥魔改版高德（TCP 45231）"
        };
        int navSource = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("navSource", 0);
        for (int i = 0; i < navSourceLabels.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setId(3200 + i);
            rb.setText(navSourceLabels[i]);
            rb.setTextColor(0xFFECF6FF);
            rb.setTextSize(14f);
            rb.setChecked(i == navSource);
            final int value = i;
            rb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                            .putInt("navSource", value).apply();
                    Toast.makeText(MainActivity.this,
                            value == 1 ? "已切换高德原版广播" : "已切换魔改 TCP 数据源",
                            Toast.LENGTH_SHORT).show();
                }
            });
            navSourceGroup.addView(rb);
        }
        root.addView(navSourceGroup);

        TextView permTitle = new TextView(this);
        permTitle.setText("权限与保活");
        permTitle.setTextSize(18f);
        permTitle.setTextColor(0xFF3AE2FF);
        spacing(permTitle, 0.08f);
        permTitle.setPadding(0, dp(20), 0, dp(10));
        root.addView(permTitle);

        Row bt = addRow(root, "蓝牙权限",
                "连接手机、监听 SPP 必需",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestBtPermission();
                    }
                });
        btState = bt.state;
        btAction = bt.action;

        Row notif = addRow(root, "通知权限",
                "长驻通知/前台服务保活",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestNotificationPermission();
                    }
                });
        notifState = notif.state;
        notifAction = notif.action;

        Row battery = addRow(root, "电池优化白名单",
                "防止车机系统把后台服务杀掉",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        requestIgnoreBattery();
                    }
                });
        batteryState = battery.state;
        batteryAction = battery.action;

        Row bg = addRow(root, "自启动/后台运行",
                "部分车机需要在系统设置里手动允许",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openAppDetails();
                    }
                });
        bg.state.setText("需要时在系统设置里允许");
        bg.action.setText("打开设置");

        Row a11y = addRow(root, "无障碍保活",
                "让系统把桥接当作辅助功能常驻，降低被后台清理概率",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                        } catch (Throwable t) {
                            openAppDetails();
                        }
                    }
                });
        a11yState = a11y.state;
        a11yAction = a11y.action;

        TextView note = new TextView(this);
        note.setText("保活：前台服务 + 常驻通知 + 开机自启 + 两分钟闹钟兜底 + 唤醒锁。\n"
                + "如果车机系统仍然杀进程，请在「自启动/后台运行」里允许本应用。");
        note.setTextSize(11f);
        note.setTextColor(0xFF6E8496);
        note.setLineSpacing(dp(2), 1f);
        note.setPadding(0, dp(16), 0, 0);
        root.addView(note);

        setContentView(scroll);

        if (getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("openAutoStart", true)
                && !BridgeService.running) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !BridgeService.running) {
                        startBridge();
                    }
                }
            }, 450L);
        }
    }

    private Row addRow(LinearLayout parent, String title, String desc,
                       View.OnClickListener action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(12), dp(12));
        row.setBackground(panel(0xFF0B131B, 0x2E3AE2FF, 12));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(8);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(text, textParams);

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(15f);
        name.setTextColor(0xFFECF6FF);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        text.addView(name);

        TextView detail = new TextView(this);
        detail.setText(desc);
        detail.setTextSize(12f);
        detail.setTextColor(0xFF6E8496);
        detail.setPadding(0, dp(2), 0, 0);
        text.addView(detail);

        TextView state = new TextView(this);
        state.setTextSize(12f);
        state.setTextColor(0xFF7E94A8);
        state.setPadding(0, dp(3), 0, 0);
        text.addView(state);

        Button button = new Button(this);
        button.setText("去设置");
        styleGhost(button);
        button.setMinWidth(dp(86));
        button.setOnClickListener(action);
        row.addView(button);

        parent.addView(row, rowParams);
        return new Row(state, button);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void spacing(TextView view, float value) {
        if (Build.VERSION.SDK_INT >= 21) {
            view.setLetterSpacing(value);
        }
    }

    private GradientDrawable panel(int fill, int stroke, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) {
            drawable.setStroke(dp(1), stroke);
        }
        return drawable;
    }

    private void stylePrimary(Button button) {
        button.setAllCaps(false);
        button.setTextSize(15f);
        button.setTextColor(0xFF031018);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setMinHeight(dp(50));
        button.setBackground(panel(0xFF3AE2FF, 0, 12));
    }

    private void styleGhost(Button button) {
        button.setAllCaps(false);
        button.setTextSize(12f);
        button.setTextColor(0xFF3AE2FF);
        button.setBackground(panel(0xFF0B131B, 0x663AE2FF, 10));
    }

    @Override
    protected void onResume() {
        super.onResume();
        ObdManager.startAuto(this);
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }

    private void updateInfo() {
        if (adapter == null) {
            info.setText("本机没有蓝牙适配器");
            toggle.setText("无法启动");
            return;
        }
        String name;
        String address;
        try {
            name = adapter.getName();
            address = adapter.getAddress();
        } catch (Throwable t) {
            name = "?";
            address = "?";
        }
        String phoneIp = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("phoneIp", "auto");
        int phonePort = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("phonePort", 19800);
        info.setText("蓝牙名：" + (name == null ? "?" : name)
                + "\n蓝牙地址：" + (address == null ? "?" : address)
                + "\n手机热点：" + ("auto".equalsIgnoreCase(phoneIp)
                        ? "自动搜索" : phoneIp + ":" + phonePort)
                + "\n蓝牙通道：" + BridgeService.btStatus
                + "\nWiFi 通道：" + BridgeService.wifiStatus
                + (WifiClient.lastError.isEmpty() ? "" : "\nWiFi 错误：" + WifiClient.lastError)
                + "\n运行状态：" + (BridgeService.running ? "运行中" : "已停止")
                + "\n最近帧：" + BridgeService.lastFrame
                + "\n60073 帧数：" + BridgeService.lightFrames
                + "\n最近60073：" + BridgeService.lastLightFrame);
        toggle.setText(BridgeService.running ? "停止桥接" : "启动桥接");
    }

    private void showPhoneIpDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(14 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        final android.widget.EditText ip = new android.widget.EditText(this);
        ip.setHint("手机 IP；留空或填 auto 自动搜索");
        ip.setText(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("phoneIp", "auto"));
        box.addView(ip);

        final android.widget.EditText port = new android.widget.EditText(this);
        port.setHint("端口，默认 19800");
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        port.setText(String.valueOf(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("phonePort", 19800)));
        box.addView(port);

        new android.app.AlertDialog.Builder(this)
                .setTitle("手机热点 WiFi")
                .setMessage("手机开热点，车机连这个热点。手机 HUD 会监听 19800。")
                .setView(box)
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        String host = ip.getText().toString().trim();
                        if (host.isEmpty()) {
                            host = "auto";
                        }
                        int p;
                        try {
                            p = Integer.parseInt(port.getText().toString().trim());
                        } catch (Throwable t) {
                            p = 19800;
                        }
                        getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                                .putString("phoneIp", host)
                                .putInt("phonePort", p)
                                .apply();
                        if (BridgeService.running) {
                            stopService(new Intent(MainActivity.this, BridgeService.class));
                            startBridge();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String wifiIps() {
        List<String> ips = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface network = interfaces.nextElement();
                if (!network.isUp() || network.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> addresses = network.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        ips.add(address.getHostAddress());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (ips.isEmpty()) {
            return "未连接 WiFi";
        }
        StringBuilder builder = new StringBuilder();
        for (String ip : ips) {
            if (builder.length() > 0) {
                builder.append(" / ");
            }
            builder.append(ip);
        }
        return builder.toString();
    }

    private boolean hasBtPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private boolean ignoringBattery() {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        try {
            PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
            return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    private void refreshPermissions() {
        if (btState == null) {
            return;
        }
        boolean bt = hasBtPermission();
        btState.setText(bt ? "已授权" : "未授权");
        btState.setTextColor(bt ? 0xFF00D67A : 0xFFFFBA28);
        btAction.setText(bt ? "已授权" : "去授权");
        btAction.setEnabled(!bt);

        boolean notif = hasNotificationPermission();
        notifState.setText(Build.VERSION.SDK_INT >= 33
                ? (notif ? "已授权" : "未授权") : "系统版本无需授权");
        notifState.setTextColor(notif ? 0xFF00D67A : 0xFFFFBA28);
        notifAction.setText(notif ? "已授权" : "去授权");
        notifAction.setEnabled(!notif && Build.VERSION.SDK_INT >= 33);

        boolean battery = ignoringBattery();
        batteryState.setText(Build.VERSION.SDK_INT >= 23
                ? (battery ? "已加入白名单" : "未加入") : "系统版本无需设置");
        batteryState.setTextColor(battery ? 0xFF00D67A : 0xFFFFBA28);

        boolean a11y = isAccessibilityEnabled();
        if (a11yState != null) {
            a11yState.setText(a11y ? "已启用" : "未启用");
            a11yState.setTextColor(a11y ? 0xFF00D67A : 0xFFFFBA28);
            a11yAction.setText(a11y ? "已启用" : "去开启");
            a11yAction.setEnabled(!a11y);
        }
        batteryAction.setText(battery ? "已加入" : "去设置");
        batteryAction.setEnabled(!battery && Build.VERSION.SDK_INT >= 23);
    }

    private boolean isAccessibilityEnabled() {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) {
                return false;
            }
            String cls = KeepAliveAccessibilityService.class.getName();
            return enabled.contains(getPackageName() + "/" + cls)
                    || enabled.contains(getPackageName() + "/." + cls.substring(cls.lastIndexOf('.') + 1));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void requestBtPermission() {
        if (Build.VERSION.SDK_INT >= 31) {
            if (btRequested && !shouldShowRequestPermissionRationale(
                    Manifest.permission.BLUETOOTH_CONNECT)) {
                openAppDetails();
                return;
            }
            btRequested = true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
        } else {
            openAppDetails();
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        } else {
            openNotificationSettings();
        }
    }

    private void requestIgnoreBattery() {
        if (Build.VERSION.SDK_INT < 23) {
            Toast.makeText(this, "系统版本无需设置", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignored) {
                Toast.makeText(this, "请手动在系统设置里允许后台运行", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void openAppDetails() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            Toast.makeText(this, "请手动在系统设置里找到本应用", Toast.LENGTH_LONG).show();
        }
    }

    private void openNotificationSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
                startActivity(intent);
            } else {
                openAppDetails();
            }
        } catch (Throwable t) {
            openAppDetails();
        }
    }

    private void startBridge() {
        if (adapter == null) {
            Toast.makeText(this, "本机没有蓝牙", Toast.LENGTH_LONG).show();
            return;
        }
        if (!hasBtPermission()) {
            pendingStart = true;
            requestBtPermission();
            return;
        }
        if (!adapter.isEnabled()) {
            try {
                startActivityForResult(
                        new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE);
            } catch (Throwable t) {
                Toast.makeText(this, "请先在系统设置里打开蓝牙", Toast.LENGTH_LONG).show();
            }
            return;
        }
        Intent intent = new Intent(this, BridgeService.class);
        intent.setAction(BridgeService.ACTION_START_BT);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
            pendingStart = false;
            Toast.makeText(this, "桥接已启动", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "启动失败: " + t.getClass().getSimpleName(),
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ENABLE && resultCode == RESULT_OK) {
            startBridge();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshPermissions();
        if (requestCode == REQ_BT) {
            btRequested = true;
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingStart) {
                    pendingStart = false;
                    startBridge();
                } else if (BridgeService.running) {
                    // 服务已经在跑：补启动之前因 Android 12 权限失败而没起来的蓝牙
                    Intent btIntent = new Intent(this, BridgeService.class);
                    btIntent.setAction(BridgeService.ACTION_START_BT);
                    try {
                        startService(btIntent);
                    } catch (Throwable ignored) {
                    }
                }
            } else {
                pendingStart = false;
                Toast.makeText(this, "没有蓝牙权限，无法启动", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_NOTIF) {
            if (grantResults.length == 0
                    || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "没有通知权限，保活通知可能不显示", Toast.LENGTH_LONG).show();
            }
        }
    }
}
