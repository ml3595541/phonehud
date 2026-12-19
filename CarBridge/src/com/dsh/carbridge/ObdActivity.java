package com.dsh.carbridge;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** OBD 页面：只做 UI 和设备选择，后台连接/轮询由 ObdManager 负责。 */
public class ObdActivity extends Activity {

    private static final int REQ_BT = 2101;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothDevice device;
    private boolean pendingPick;
    private boolean pendingConnect;
    private CheckBox autoConnect;
    private TextView statusView;
    private TextView dataView;
    private Button deviceButton;
    private Button connectButton;
    private float rpmMax = 6500f;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            refreshUi();
            ui.postDelayed(this, 500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        adapter = BluetoothAdapter.getDefaultAdapter();
        rpmMax = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getFloat("obdRpmMax", 6500f);
        if (rpmMax < 1000f || rpmMax > 20000f) rpmMax = 6500f;
        ObdStore.rpmMax = rpmMax;
        String mac = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("obdMac", "");
        if (!mac.isEmpty()) {
            try {
                if (adapter != null) device = adapter.getRemoteDevice(mac);
                ObdManager.device = device;
            } catch (Throwable ignored) {
            }
        }
        buildUi();
        updateDeviceButton();
        refreshUi();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF04070B);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView kicker = new TextView(this);
        kicker.setText("CAR BRIDGE // OBD");
        kicker.setTextColor(0xFF3AE2FF);
        kicker.setTextSize(11f);
        kicker.setTypeface(Typeface.MONOSPACE);
        root.addView(kicker);

        TextView title = new TextView(this);
        title.setText("OBD 数据");
        title.setTextColor(0xFFECF6FF);
        title.setTextSize(28f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, dp(4), 0, dp(4));
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("经典蓝牙 ELM327：先在系统蓝牙里配对 OBD 适配器，再在这里选择。\n"
                + "车速/转速实时读取；基础数据约 5 秒一次，胎压/空调约 10 秒一次。");
        hint.setTextColor(0xFFA8C0D0);
        hint.setTextSize(13f);
        hint.setPadding(0, 0, 0, dp(10));
        root.addView(hint);

        deviceButton = new Button(this);
        deviceButton.setText("选择 OBD 适配器");
        deviceButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickDevice();
            }
        });
        root.addView(deviceButton);

        connectButton = new Button(this);
        connectButton.setText("连接 OBD");
        connectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ObdManager.isRunning()) {
                    ObdManager.stop(true); // 手动断开：本进程不再自动重连
                    refreshUi();
                } else {
                    if (!ensureBtPermission()) {
                        pendingConnect = true;
                        return;
                    }
                    if (device == null) {
                        pickDevice();
                        return;
                    }
                    ObdManager.start(ObdActivity.this, device, false);
                }
            }
        });
        root.addView(connectButton);

        final EditText rpmMaxInput = new EditText(this);
        rpmMaxInput.setHint("最大设计转速 RPM（默认 6500）");
        rpmMaxInput.setText(String.valueOf(Math.round(rpmMax)));
        rpmMaxInput.setTextColor(0xFFECF6FF);
        rpmMaxInput.setHintTextColor(0xFF7E94A8);
        rpmMaxInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        root.addView(rpmMaxInput);

        Button saveMax = new Button(this);
        saveMax.setText("保存最大转速");
        saveMax.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    int vmax = Integer.parseInt(rpmMaxInput.getText().toString().trim());
                    if (vmax < 1000 || vmax > 20000) {
                        toast("最大转速需在 1000–20000 之间");
                        return;
                    }
                    rpmMax = vmax;
                    ObdStore.rpmMax = vmax;
                    getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                            .putFloat("obdRpmMax", vmax).apply();
                    toast("最大转速已保存：" + vmax + " RPM");
                } catch (Throwable t) {
                    toast("请输入有效数字");
                }
            }
        });
        root.addView(saveMax);

        autoConnect = new CheckBox(this);
        autoConnect.setText("启动 CarBridge 后自动连接 OBD");
        autoConnect.setTextColor(0xFFECF6FF);
        autoConnect.setTextSize(15f);
        autoConnect.setChecked(getSharedPreferences("carbridge", MODE_PRIVATE)
                .getBoolean("obdAutoConnect", true));
        autoConnect.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                        .putBoolean("obdAutoConnect", isChecked).apply();
                if (isChecked) {
                    ObdManager.startAuto(ObdActivity.this);
                }
            }
        });
        root.addView(autoConnect);

        statusView = new TextView(this);
        statusView.setText("未连接");
        statusView.setTextColor(0xFFFFBA28);
        statusView.setTextSize(13f);
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusView.setBackground(drawable(0xFF0B131B, 0x553AE2FF, 12));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(10);
        root.addView(statusView, sp);

        dataView = new TextView(this);
        dataView.setTextColor(0xFFECF6FF);
        dataView.setTextSize(18f);
        dataView.setTypeface(Typeface.MONOSPACE);
        dataView.setLineSpacing(dp(6), 1f);
        dataView.setPadding(dp(14), dp(14), dp(14), dp(14));
        dataView.setBackground(drawable(0xFF0B131B, 0x333AE2FF, 12));
        LinearLayout.LayoutParams dpams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        dpams.topMargin = dp(10);
        root.addView(dataView, dpams);

        Button reset = new Button(this);
        reset.setText("平均油耗清零");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ObdManager.resetTrip();
                refreshUi();
            }
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(10);
        root.addView(reset, rp);

        Button back = new Button(this);
        back.setText("返回桥接");
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(back);

        setContentView(scroll);
    }

    private android.graphics.drawable.GradientDrawable drawable(int color, int stroke, int radius) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private void refreshUi() {
        if (statusView == null) return;
        String st = ObdManager.status;
        if (ObdManager.isConnected() && ObdManager.fastHz > 0f) {
            st += String.format(Locale.US, " · 车速/转速 %.1fHz", ObdManager.fastHz);
        }
        statusView.setText(st);
        statusView.setTextColor(ObdManager.isConnected() ? 0xFF3AE2FF : 0xFFFFBA28);
        connectButton.setText(ObdManager.isRunning() ? "断开 OBD" : "连接 OBD");
        refreshData();
    }

    private void refreshData() {
        float speed = ObdManager.value(0);
        float rpm = ObdManager.value(1);
        float coolant = ObdManager.value(2);
        float oil = ObdManager.value(3);
        float fuelLevel = ObdManager.value(4);
        float voltage = ObdManager.value(7);
        float map = ObdManager.value(8);
        float iat = ObdManager.value(9);
        float load = ObdManager.value(10);
        float throttle = ObdManager.value(11);
        float hvacAmbient = ObdManager.value(22);
        float cabin = ObdManager.value(21);
        float currentRate = ObdManager.currentFuelRate;
        float consumption = -1f;
        if (currentRate > 0f && speed > 2f) {
            consumption = currentRate / speed * 100f;
        }
        String noData = "未获取到数据";
        String coolantText = ObdManager.values[2] != null
                ? String.format(Locale.US, "%6.1f °C", coolant) : noData;
        String oilText = ObdManager.values[3] != null
                ? String.format(Locale.US, "%6.1f °C", oil) : noData;
        String fuelLevelText = ObdManager.values[4] != null
                ? String.format(Locale.US, "%6.1f %%", fuelLevel) : noData;
        String fuelRateText = currentRate > 0f
                ? String.format(Locale.US, "%6.2f L/h", currentRate) : noData;
        String instantText = consumption >= 0f
                ? String.format(Locale.US, "%6.1f L/100km", consumption) : noData;
        String avgText = currentRate > 0f && speed > 2f && ObdManager.tripKm > 0.1f
                ? String.format(Locale.US, "%6.1f L/100km", ObdManager.avgFuel) : noData;
        String voltageText = ObdManager.values[7] != null
                ? String.format(Locale.US, "%6.2f V", voltage) : noData;
        String mapText = ObdManager.values[8] != null
                ? String.format(Locale.US, "%6.1f kPa", map) : noData;
        String iatText = ObdManager.values[9] != null
                ? String.format(Locale.US, "%6.1f °C", iat) : noData;
        String loadText = ObdManager.values[10] != null
                ? String.format(Locale.US, "%6.1f %%", load) : noData;
        String throttleText = ObdManager.values[11] != null
                ? String.format(Locale.US, "%6.1f %%", throttle) : noData;
        float outside = ObdManager.values[12] != null ? ObdManager.value(12) : hvacAmbient;
        boolean outsideValid = ObdManager.values[12] != null || ObdManager.values[22] != null;
        String ambientText = outsideValid
                ? String.format(Locale.US, "%6.1f °C", outside) : noData;
        String cabinText = ObdManager.values[21] != null
                ? String.format(Locale.US, "%6.1f °C", cabin) : noData;
        String tpmsText = noData;
        if (ObdManager.values[13] != null && ObdManager.values[14] != null
                && ObdManager.values[15] != null && ObdManager.values[16] != null) {
            tpmsText = String.format(Locale.US, "%.0f/%.0f/%.0f/%.0f kPa",
                    ObdManager.value(13), ObdManager.value(14),
                    ObdManager.value(15), ObdManager.value(16));
        }
        String tireTempText = noData;
        if (ObdManager.values[17] != null && ObdManager.values[18] != null
                && ObdManager.values[19] != null && ObdManager.values[20] != null) {
            tireTempText = String.format(Locale.US, "%.0f/%.0f/%.0f/%.0f °C",
                    ObdManager.value(17), ObdManager.value(18),
                    ObdManager.value(19), ObdManager.value(20));
        }
        String raw = ObdManager.lastRaw;
        if (raw.length() > 80) raw = raw.substring(0, 80);
        String fastRaw = ObdManager.lastFastRaw;
        if (fastRaw.length() > 80) fastRaw = fastRaw.substring(0, 80);
        String text = String.format(Locale.US,
                "车速       %6.1f km/h\n"
                + "转速       %6.0f rpm\n"
                + "冷却液     %s\n"
                + "机油温度   %s\n"
                + "燃油液位   %s\n"
                + "燃油率     %s\n"
                + "瞬时油耗   %s\n"
                + "平均油耗   %s\n"
                + "最大转速   %6.0f RPM\n"
                + "电瓶电压   %s\n"
                + "进气压力   %s\n"
                + "进气温度   %s\n"
                + "发动机负荷 %s\n"
                + "节气门     %s\n"
                + "车外温度   %s\n"
                + "车内温度   %s\n"
                + "胎压       %s\n"
                + "胎温       %s\n"
                + "FAST       %s\n"
                + "RAW        %s\n",
                speed, rpm, coolantText, oilText, fuelLevelText, fuelRateText,
                instantText, avgText, ObdStore.rpmMax, voltageText,
                mapText, iatText, loadText, throttleText, ambientText, cabinText,
                tpmsText, tireTempText, fastRaw, raw);
        dataView.setText(text);
    }

    private void updateDeviceButton() {
        if (deviceButton == null) return;
        if (device == null) {
            deviceButton.setText("选择 OBD 适配器");
            return;
        }
        String name;
        try {
            name = device.getName();
            if (name == null || name.isEmpty()) name = device.getAddress();
        } catch (Throwable t) {
            name = "OBD";
        }
        deviceButton.setText("OBD 设备：" + name);
    }

    private void pickDevice() {
        if (!ensureBtPermission()) {
            pendingPick = true;
            return;
        }
        if (adapter == null) {
            toast("车机没有蓝牙");
            return;
        }
        Set<BluetoothDevice> bonded;
        try {
            bonded = adapter.getBondedDevices();
        } catch (Throwable t) {
            toast("读取已配对设备失败：" + t.getClass().getSimpleName());
            return;
        }
        if (bonded == null || bonded.isEmpty()) {
            toast("请先在系统蓝牙里配对 OBD 适配器");
            return;
        }
        final List<BluetoothDevice> devices = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        for (BluetoothDevice d : bonded) {
            String name;
            String addr;
            try {
                name = d.getName();
                addr = d.getAddress();
            } catch (Throwable t) {
                continue;
            }
            devices.add(d);
            labels.add((name == null || name.isEmpty() ? "未知设备" : name) + "\n" + addr);
        }
        new AlertDialog.Builder(this)
                .setTitle("选择 OBD 适配器")
                .setItems(labels.toArray(new String[0]),
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                device = devices.get(which);
                                ObdManager.setDevice(ObdActivity.this, device);
                                updateDeviceButton();
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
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

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingPick) {
                    pendingPick = false;
                    pickDevice();
                } else if (pendingConnect) {
                    pendingConnect = false;
                    if (device != null) {
                        ObdManager.start(this, device, false);
                    }
                }
            } else {
                toast("需要蓝牙权限才能读取 OBD");
            }
        }
    }

    private void toast(final String text) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(ObdActivity.this, text, Toast.LENGTH_LONG).show();
            }
        });
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(refresh);
        ui.post(refresh);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(refresh);
        super.onDestroy();
    }
}
