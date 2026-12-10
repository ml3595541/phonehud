package com.dsh.carbridge;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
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
        adapter = BluetoothAdapter.getDefaultAdapter();

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("HUD 车机桥");
        title.setTextSize(26f);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("采集高德车机版广播，通过蓝牙 SPP 或 WiFi TCP 发给手机 HUD。\n"
                + "蓝牙：手机先和本车机配对。\n"
                + "WiFi：手机开热点，车机连手机热点；这里填手机 IP（默认 192.168.43.1）和 19800。");
        hint.setTextSize(15f);
        hint.setPadding(0, pad / 2, 0, pad);
        root.addView(hint);

        info = new TextView(this);
        info.setTextSize(15f);
        info.setPadding(0, 0, 0, pad);
        root.addView(info);

        toggle = new Button(this);
        toggle.setText("启动桥接");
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
        phoneCfg.setText("设置手机热点 IP / 端口");
        phoneCfg.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPhoneIpDialog();
            }
        });
        root.addView(phoneCfg);

        TextView permTitle = new TextView(this);
        permTitle.setText("权限与保活");
        permTitle.setTextSize(20f);
        permTitle.setPadding(0, pad, 0, pad / 2);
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
        bg.action.setText("打开应用设置");

        TextView note = new TextView(this);
        note.setText("保活说明：前台服务 + 常驻通知 + 开机自启 + 两分钟闹钟兜底 + 部分唤醒锁。\n"
                + "如果车机系统仍然杀进程，请在「自启动/后台运行」里允许本应用。");
        note.setTextSize(13f);
        note.setPadding(0, pad, 0, 0);
        root.addView(note);

        setContentView(scroll);
    }

    private Row addRow(LinearLayout parent, String title, String desc,
                       View.OnClickListener action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Math.round(8 * getResources().getDisplayMetrics().density),
                0, Math.round(8 * getResources().getDisplayMetrics().density));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(text, textParams);

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextSize(16f);
        text.addView(name);

        TextView detail = new TextView(this);
        detail.setText(desc);
        detail.setTextSize(13f);
        text.addView(detail);

        TextView state = new TextView(this);
        state.setTextSize(13f);
        text.addView(state);

        Button button = new Button(this);
        button.setText("去设置");
        button.setOnClickListener(action);
        row.addView(button);

        parent.addView(row);
        return new Row(state, button);
    }

    @Override
    protected void onResume() {
        super.onResume();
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
                .getString("phoneIp", "192.168.43.1");
        int phonePort = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getInt("phonePort", 19800);
        info.setText("蓝牙名：" + (name == null ? "?" : name)
                + "\n蓝牙地址：" + (address == null ? "?" : address)
                + "\n手机热点：" + phoneIp + ":" + phonePort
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
        ip.setHint("手机 IP，例如 192.168.43.1");
        ip.setText(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("phoneIp", "192.168.43.1"));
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
        btAction.setText(bt ? "已授权" : "去授权");
        btAction.setEnabled(!bt);

        boolean notif = hasNotificationPermission();
        notifState.setText(Build.VERSION.SDK_INT >= 33
                ? (notif ? "已授权" : "未授权") : "系统版本无需授权");
        notifAction.setText(notif ? "已授权" : "去授权");
        notifAction.setEnabled(!notif && Build.VERSION.SDK_INT >= 33);

        boolean battery = ignoringBattery();
        batteryState.setText(Build.VERSION.SDK_INT >= 23
                ? (battery ? "已加入白名单" : "未加入") : "系统版本无需设置");
        batteryAction.setText(battery ? "已加入" : "去设置");
        batteryAction.setEnabled(!battery && Build.VERSION.SDK_INT >= 23);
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
