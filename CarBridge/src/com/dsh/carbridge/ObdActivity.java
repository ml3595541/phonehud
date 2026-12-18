package com.dsh.carbridge;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 车机端 OBD 页面：连接 ELM327 蓝牙适配器，读取并显示常用 OBD 数据。
 * 使用经典蓝牙 SPP；不支持 BLE-only 适配器。
 */
public class ObdActivity extends Activity {

    private static final int REQ_BT = 2101;
    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothDevice device;
    private BluetoothSocket socket;
    private volatile boolean running;
    private Thread pollThread;
    private boolean pendingPick;

    private TextView statusView;
    private TextView dataView;
    private Button deviceButton;
    private Button connectButton;

    private final Object[] values = new Object[8]; // speed,rpm,coolant,oil,fuelLevel,fuelRate,maf,voltage
    private float tripFuelL = 0f;
    private float tripKm = 0f;
    private long lastTripMs = 0L;
    private float avgFuel = 0f;
    private float rpmMax = 6500f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawableResource(android.R.color.black);
        adapter = BluetoothAdapter.getDefaultAdapter();
        buildUi();
        String saved = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getString("obdMac", "");
        if (!saved.isEmpty()) {
            try {
                if (adapter != null) device = adapter.getRemoteDevice(saved);
            } catch (Throwable ignored) {
            }
        }
        rpmMax = getSharedPreferences("carbridge", MODE_PRIVATE)
                .getFloat("obdRpmMax", 6500f);
        if (rpmMax < 1000f || rpmMax > 20000f) rpmMax = 6500f;
        ObdStore.rpmMax = rpmMax;
        updateDeviceButton();
        refreshData();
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
                + "支持车速、转速、水温、油温、燃油液位、燃油率、油耗估算。");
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
                if (running) {
                    disconnect();
                } else {
                    connect();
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
                    refreshData();
                } catch (Throwable t) {
                    toast("请输入有效数字");
                }
            }
        });
        root.addView(saveMax);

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
                tripFuelL = 0f;
                tripKm = 0f;
                avgFuel = 0f;
                lastTripMs = 0L;
                refreshData();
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
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(12);
        root.addView(back, bp);

        setContentView(scroll);
    }

    private android.graphics.drawable.GradientDrawable drawable(int color, int stroke, int radius) {
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private void refreshData() {
        float speed = value(0);
        float rpm = value(1);
        float coolant = value(2);
        float oil = value(3);
        float fuelLevel = value(4);
        float fuelRate = value(5);
        float maf = value(6);
        float voltage = value(7);
        float consumption = -1f;
        if (fuelRate > 0f && speed > 2f) {
            consumption = fuelRate / speed * 100f;
        } else if (maf > 0f && speed > 2f) {
            // 汽油理论空燃比 14.7，汽油密度约 745 g/L
            float lph = maf * 3600f / (14.7f * 745f);
            consumption = lph / speed * 100f;
        }
        String text = String.format(Locale.US,
                "车速       %6.1f km/h\n"
                + "转速       %6.0f rpm\n"
                + "冷却液     %6.1f °C\n"
                + "机油温度   %6.1f °C\n"
                + "燃油液位   %6.1f %%\n"
                + "燃油率     %6.2f L/h\n"
                + "瞬时油耗   %6.1f L/100km\n"
                + "平均油耗   %6.1f L/100km\n"
                + "最大转速   %6.0f RPM\n"
                + "电瓶电压   %6.2f V\n",
                speed, rpm, coolant, oil, fuelLevel, fuelRate,
                consumption, avgFuel, rpmMax, voltage);
        dataView.setText(text);
    }

    private float value(int index) {
        Object v = values[index];
        return v instanceof Number ? ((Number) v).floatValue() : 0f;
    }

    private void updateDeviceButton() {
        if (device == null) {
            deviceButton.setText("选择 OBD 适配器");
            return;
        }
        String name;
        try {
            name = device.getName();
        } catch (Throwable t) {
            name = null;
        }
        if (name == null || name.isEmpty()) {
            try {
                name = device.getAddress();
            } catch (Throwable t) {
                name = "OBD";
            }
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
        if (devices.isEmpty()) {
            toast("没有可用的已配对设备");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择 OBD 适配器")
                .setItems(labels.toArray(new String[0]),
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                device = devices.get(which);
                                getSharedPreferences("carbridge", MODE_PRIVATE).edit()
                                        .putString("obdMac", device.getAddress()).apply();
                                updateDeviceButton();
                                if (!running) {
                                    connect();
                                }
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
                } else {
                    connect();
                }
            } else {
                toast("需要蓝牙权限才能读取 OBD");
            }
        }
    }

    private void connect() {
        if (running) return;
        if (!ensureBtPermission()) return;
        if (adapter == null) {
            toast("车机没有蓝牙");
            return;
        }
        if (device == null) {
            pickDevice();
            return;
        }
        try {
            if (!adapter.isEnabled()) {
                toast("请先打开系统蓝牙");
                return;
            }
        } catch (Throwable t) {
            connectButton.setText("连接 OBD");
            toast("蓝牙状态读取失败");
            return;
        }
        running = true;
        connectButton.setText("断开 OBD");
        status("正在连接 " + safeName(device) + "…");
        // 确保桥接服务在运行，否则 OBD 数据无法转发给 HUD
        if (!BridgeService.running) {
            try {
                Intent service = new Intent(this, BridgeService.class);
                if (Build.VERSION.SDK_INT >= 26) {
                    startForegroundService(service);
                } else {
                    startService(service);
                }
            } catch (Throwable ignored) {
            }
        }
        pollThread = new Thread(new Runnable() {
            @Override
            public void run() {
                pollLoop();
            }
        }, "obd-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    private String safeName(BluetoothDevice d) {
        try {
            String n = d.getName();
            if (n != null && !n.isEmpty()) return n;
        } catch (Throwable ignored) {
        }
        try {
            return d.getAddress();
        } catch (Throwable ignored) {
            return "OBD";
        }
    }

    private void disconnect() {
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (Throwable ignored) {
        }
        socket = null;
        if (pollThread != null) {
            pollThread.interrupt();
            pollThread = null;
        }
        connectButton.setText("连接 OBD");
        status("已断开");
    }

    private void pollLoop() {
        BluetoothSocket s = null;
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a != null) a.cancelDiscovery();
            s = device.createRfcommSocketToServiceRecord(SPP_UUID);
            socket = s;
            s.connect();
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            status("已连接，正在初始化 ELM327…");
            sendAndRead(in, out, "ATZ");
            sendAndRead(in, out, "ATE0");
            sendAndRead(in, out, "ATL0");
            sendAndRead(in, out, "ATS0");
            sendAndRead(in, out, "ATSP0");
            status("OBD 已连接");
            int loop = 0;
            long lastMs = 0L;
            while (running) {
                Integer v;
                v = query(in, out, "010D", 1);
                if (v != null) values[0] = v;
                v = query(in, out, "010C", 2);
                if (v != null) values[1] = (float) (v / 4.0);
                if (loop % 4 == 0) {
                    v = query(in, out, "0105", 1);
                    if (v != null) values[2] = (float) (v - 40);
                    v = query(in, out, "015C", 1);
                    if (v != null) values[3] = (float) (v - 40);
                    v = query(in, out, "012F", 1);
                    if (v != null) values[4] = v * 100f / 255f;
                    v = query(in, out, "015E", 2);
                    if (v != null) values[5] = v / 20f;
                    v = query(in, out, "0110", 2);
                    if (v != null) values[6] = v / 100f;
                    v = query(in, out, "0142", 2);
                    if (v != null) values[7] = v / 1000f;
                }
                long nowMs = android.os.SystemClock.elapsedRealtime();
                float dt = lastMs == 0L ? 0f
                        : Math.min(5f, (nowMs - lastMs) / 1000f);
                lastMs = nowMs;
                float speedNow = value(0);
                float rateNow = value(5);
                if (rateNow <= 0f && value(6) > 0f) {
                    rateNow = value(6) * 3600f / (14.7f * 745f);
                }
                if (dt > 0f) {
                    tripFuelL += rateNow * dt / 3600f;
                    tripKm += speedNow * dt / 3600f;
                }
                if (tripKm > 0.01f) {
                    avgFuel = tripFuelL / tripKm * 100f;
                }
                ObdStore.update(speedNow, value(1), value(2), value(7),
                        avgFuel, value(4), rateNow, rpmMax);
                final int currentLoop = loop;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!running) return;
                        refreshData();
                        if (currentLoop % 8 == 0) {
                            statusView.setText("OBD 已连接 · 车速/转速实时读取中");
                        }
                    }
                });
                loop++;
                Thread.sleep(250L);
            }
        } catch (Throwable t) {
            if (running) {
                status("OBD 连接失败：" + t.getClass().getSimpleName());
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        connectButton.setText("连接 OBD");
                    }
                });
            }
        } finally {
            running = false;
            try {
                if (s != null) s.close();
            } catch (Throwable ignored) {
            }
            if (socket == s) socket = null;
            ui.post(new Runnable() {
                @Override
                public void run() {
                    connectButton.setText("连接 OBD");
                }
            });
        }
    }

    private void sendAndRead(InputStream in, OutputStream out, String cmd) throws Exception {
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        readResponse(in);
    }

    private Integer query(InputStream in, OutputStream out, String cmd, int byteCount)
            throws Exception {
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        String response = readResponse(in);
        return parsePid(response, cmd.substring(2), byteCount);
    }

    private String readResponse(InputStream in) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + 3000L;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (in.available() > 0) {
                    int b = in.read();
                    if (b < 0) {
                        throw new java.io.IOException("OBD socket closed");
                    }
                    if (b == '>') {
                        break;
                    }
                    buffer.write(b);
                } else {
                    Thread.sleep(10L);
                }
            } catch (java.net.SocketTimeoutException e) {
                break;
            }
        }
        return new String(buffer.toByteArray(), StandardCharsets.US_ASCII);
    }

    private Integer parsePid(String response, String pid, int byteCount) {
        if (response == null) return null;
        String upper = response.toUpperCase(Locale.US);
        Pattern pattern = Pattern.compile("41\\s+" + pid + "\\s+((?:[0-9A-F]{2}\\s*)+)");
        Matcher matcher = pattern.matcher(upper);
        if (!matcher.find()) return null;
        String tail = matcher.group(1);
        String[] parts = tail.trim().split("\\s+");
        if (parts.length < byteCount) return null;
        int value = 0;
        for (int i = 0; i < byteCount; i++) {
            try {
                value = (value << 8) | Integer.parseInt(parts[i], 16);
            } catch (Throwable t) {
                return null;
            }
        }
        return value;
    }

    private void status(final String text) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                statusView.setText(text);
                statusView.setTextColor(0xFF3AE2FF);
            }
        });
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
    protected void onDestroy() {
        disconnect();
        super.onDestroy();
    }
}
