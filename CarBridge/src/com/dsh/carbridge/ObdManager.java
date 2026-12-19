package com.dsh.carbridge;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 后台 OBD 连接/轮询管理器。Activity 和 BridgeService 共用；
 * 手动断开后，本进程不再自动重连；下次启动软件会重新自动连接。
 */
final class ObdManager {

    private static final String PREF = "carbridge";
    private static final String SPP_UUID_STRING = "00001101-0000-1000-8000-00805F9B34FB";
    private static final java.util.UUID SPP_UUID = java.util.UUID.fromString(SPP_UUID_STRING);
    private static final String[] SLOW_CMDS = {
            "0105", "015C", "012F", "015E", "0110", "0142",
            "010B", "010F", "0104", "0111", "0146"
    };
    private static final int[] SLOW_INDEX = {2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};

    // 0 speed,1 rpm,2 coolant,3 oil,4 fuelLevel,5 fuelRate,6 maf,7 voltage,
    // 8 map(kPa),9 iat(°C),10 load(%),11 throttle(%),12 ambient(°C),
    // 13..16 TPMS kPa(FL,FR,RL,RR),17..20 TPMS temp(°C),
    // 21 cabin temp(°C),22 HVAC ambient filtered(°C)
    static final Object[] values = new Object[23];
    static final boolean[] available = new boolean[23];

    static volatile boolean running;
    static volatile boolean connected;
    static volatile boolean autoMode;
    static volatile boolean manualDisabled;
    static volatile String status = "未连接";
    static volatile String lastRaw = "";
    static volatile String lastFastRaw = "";
    static volatile float avgFuel;
    static volatile float tripFuel;
    static volatile float tripKm;
    static volatile float fastHz;
    static volatile float currentFuelRate;
    static volatile long lastFastAt;
    static volatile BluetoothDevice device;

    private static Context app;
    private static volatile BluetoothSocket socket;
    private static Thread thread;
    private static long prevTripMs;
    private static int slowCursor;

    private ObdManager() {
    }

    static void startAuto(Context context) {
        app = context.getApplicationContext();
        if (manualDisabled || running) {
            return;
        }
        if (!app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean("obdAutoConnect", true)) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 31
                && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            status = "等待蓝牙权限";
            return;
        }
        loadDevice();
        if (device == null) {
            status = "未选择 OBD 适配器";
            return;
        }
        start(context, device, true);
    }

    static void loadDevice() {
        if (device != null || app == null) return;
        String mac = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getString("obdMac", "");
        if (mac.isEmpty()) return;
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter != null) device = adapter.getRemoteDevice(mac);
        } catch (Throwable ignored) {
        }
    }

    static void setDevice(Context context, BluetoothDevice d) {
        app = context.getApplicationContext();
        device = d;
        if (d != null) {
            app.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString("obdMac", d.getAddress()).apply();
        }
    }

    static void start(Context context, BluetoothDevice d, boolean auto) {
        app = context.getApplicationContext();
        device = d;
        manualDisabled = false;
        autoMode = auto;
        if (running || d == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 31
                && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED) {
            status = "等待蓝牙权限";
            return;
        }
        running = true;
        connected = false;
        prevTripMs = 0L;
        slowCursor = 0;
        for (int i = 0; i < values.length; i++) values[i] = null;
        for (int i = 0; i < available.length; i++) available[i] = true;
        currentFuelRate = 0f;
        status = "正在连接 OBD…";
        BridgeLog.log("obd", "start device=" + (d == null ? "null" : d.getAddress()));
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "obd-manager");
        thread.setDaemon(true);
        thread.start();
    }

    static void stop(boolean manual) {
        if (manual) manualDisabled = true;
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (Throwable ignored) {
        }
        socket = null;
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        connected = false;
        status = "已断开";
        BridgeLog.log("obd", "stop manual=" + manual);
    }

    static void resetTrip() {
        tripFuel = 0f;
        tripKm = 0f;
        avgFuel = 0f;
        prevTripMs = 0L;
    }

    static boolean isRunning() {
        return running;
    }

    static boolean isConnected() {
        return connected;
    }

    static void setRpmMax(float value) {
        if (value > 1000f && value < 20000f) {
            ObdStore.rpmMax = value;
        }
    }

    private static void loop() {
        int consecutiveFailures = 0;
        while (running) {
            BluetoothSocket s = null;
            try {
                s = openSocket();
                socket = s;
                status = "正在连接 OBD…";
                s.connect();
                consecutiveFailures = 0;
                connected = true;
                status = "OBD 已连接";
                BridgeLog.log("obd", "connected");
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();
                final BlockingQueue<Byte> rx = new LinkedBlockingQueue<>();
                Thread reader = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            int b;
                            while (running && (b = in.read()) >= 0) {
                                rx.offer((byte) b);
                            }
                        } catch (Throwable t) {
                            BridgeLog.error("obd", "reader failed", t);
                        }
                    }
                }, "obd-reader");
                reader.setDaemon(true);
                reader.start();
                sendAndRead(rx, out, "ATZ", 4000L);
                sendAndRead(rx, out, "ATE0", 1500L);
                sendAndRead(rx, out, "ATL0", 1500L);
                sendAndRead(rx, out, "ATS0", 1500L);
                sendAndRead(rx, out, "ATSP0", 1500L);
                sendAndRead(rx, out, "ATH0", 1000L);
                setEngineHeader(rx, out);
                Long mask1 = queryLong(rx, out, "0100", 4, 1500L);
                Long mask20 = queryLong(rx, out, "0120", 4, 1000L);
                Long mask40 = queryLong(rx, out, "0140", 4, 1000L);
                if (mask1 != null) {
                    available[2] = hasBit(mask1, 0x05, 0x01);
                    available[6] = hasBit(mask1, 0x10, 0x01);
                    available[8] = hasBit(mask1, 0x0B, 0x01);
                    available[9] = hasBit(mask1, 0x0F, 0x01);
                    available[10] = hasBit(mask1, 0x04, 0x01);
                    available[11] = hasBit(mask1, 0x11, 0x01);
                }
                if (mask20 != null) available[4] = hasBit(mask20, 0x2F, 0x21);
                if (mask40 != null) {
                    available[7] = hasBit(mask40, 0x42, 0x41);
                    available[3] = hasBit(mask40, 0x5C, 0x41);
                    available[5] = hasBit(mask40, 0x5E, 0x41);
                    available[12] = hasBit(mask40, 0x46, 0x41);
                }
                // 本车日志已确认：015C、015E、0110 均无响应；不再浪费查询时间。
                available[3] = false;
                available[5] = false;
                available[6] = false;
                // 这些标准 PID 已在本车日志中确认有响应，不能因响应头/支持位顺序被误关。
                available[2] = true;   // 0105 冷却液
                available[4] = true;   // 012F 燃油液位
                available[7] = true;   // 0142 电压
                available[8] = true;   // 010B MAP
                available[9] = true;   // 010F IAT
                available[10] = true;  // 0104 负荷
                available[11] = true;  // 0111 节气门
                available[12] = true;  // 0146 车外温度
                pollSession(rx, out);
            } catch (Throwable t) {
                consecutiveFailures++;
                if (running) {
                    status = "OBD 连接失败：" + t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : "：" + t.getMessage());
                    BridgeLog.error("obd", status, t);
                }
            } finally {
                connected = false;
                try { if (s != null) s.close(); } catch (Throwable ignored) { }
                if (socket == s) socket = null;
            }
            if (!running) break;
            if (!autoMode) {
                running = false;
                break;
            }
            // 首次失败 + 2 次重试仍失败（连续 3 次）后，尝试给 ELM327 适配器发 ATZ。
            if (consecutiveFailures >= 3) {
                status = "OBD 连续失败，正在复位 OBD 适配器…";
                boolean reset = resetAdapter();
                consecutiveFailures = 0;
                status = reset
                        ? "OBD 适配器已发送复位，5秒后重试"
                        : "OBD 适配器复位失败，5秒后重试";
                BridgeLog.log("obd", status);
            } else {
                status = "OBD 连接失败，5秒后重试";
            }
            try {
                Thread.sleep(5000L);
            } catch (InterruptedException e) {
                break;
            }
        }
        running = false;
        connected = false;
    }

    /**
     * 通过蓝牙 SPP 打开连接并发送 ATZ，复位 ELM327/OBD 适配器。
     * 注意：这是复位适配器，不是车辆 ECU；如果蓝牙连不上，ATZ 无法送达。
     */
    private static boolean resetAdapter() {
        BluetoothSocket s = null;
        try {
            s = openSocket();
            s.connect();
            OutputStream out = s.getOutputStream();
            BridgeLog.log("obd-tx", "ATZ");
            out.write("ATZ\r".getBytes(StandardCharsets.US_ASCII));
            out.flush();
            Thread.sleep(1500L);
            return true;
        } catch (Throwable t) {
            BridgeLog.error("obd", "resetAdapter failed", t);
            return false;
        } finally {
            try { if (s != null) s.close(); } catch (Throwable ignored) { }
        }
    }

    private static BluetoothSocket openSocket() throws Exception {
        BluetoothSocket s = device.createRfcommSocketToServiceRecord(SPP_UUID);
        return s;
    }

    private static void pollSession(BlockingQueue<Byte> rx, OutputStream out) throws Exception {
        // 本车 010C0D 只返回 010C，直接分别查询 010D/010C，避免每次先等一次失败组合请求。
        boolean fastCombined = false;
        // 每个慢速 PID 单独请求，各自 8 秒一次；任意两个慢速请求至少间隔 500ms
        long[] nextSlowAt = new long[SLOW_CMDS.length];
        long base = android.os.SystemClock.elapsedRealtime() + 500L;
        for (int i = 0; i < nextSlowAt.length; i++) {
            nextSlowAt[i] = base + i * 500L;
        }
        long lastSlowQueryAt = 0L;
        long nextExtAt = android.os.SystemClock.elapsedRealtime() + 5000L;
        while (running) {
            Integer speed = null;
            Integer rpm = null;
            if (fastCombined) {
                // CAN 下 SAE J1979 允许一条请求带多个 PID；车速+转速合并，减少一半请求
                String response = exchange(rx, out, "010C0D", 350L);
                lastFastRaw = lastRaw;
                rpm = parsePid(response, "0C", 2, "7E8");
                speed = parsePid(response, "0D", 1, "7E8");
                if (rpm == null || speed == null) {
                    fastCombined = false;
                }
            } else {
                speed = query(rx, out, "010D", 1, 180L);
                String speedRaw = lastRaw;
                rpm = query(rx, out, "010C", 2, 180L);
                lastFastRaw = "0D " + speedRaw + "  0C " + lastRaw;
            }
            if (speed != null) values[0] = speed;
            if (rpm != null) values[1] = (float) (rpm / 4.0);
            long nowFast = android.os.SystemClock.elapsedRealtime();
            if (lastFastAt > 0L) {
                float hz = 1000f / Math.max(1L, nowFast - lastFastAt);
                fastHz = fastHz == 0f ? hz : (fastHz * 0.8f + hz * 0.2f);
            }
            lastFastAt = nowFast;

            long now = android.os.SystemClock.elapsedRealtime();
            if (now >= nextExtAt) {
                nextExtAt = now + 30000L;
                pollExtensions(rx, out);
            }
            for (int i = 0; i < SLOW_CMDS.length; i++) {
                int idx = SLOW_INDEX[i];
                // 电压 0142 始终单独查询；其他慢速 PID 仍按支持位跳过
                boolean enabled = idx == 7 || available[idx];
                if (!enabled) {
                    nextSlowAt[i] = now + 2000L;
                    continue;
                }
                if (now < nextSlowAt[i]) continue;
                if (lastSlowQueryAt != 0L && now - lastSlowQueryAt < 500L) continue;
                lastSlowQueryAt = now;
                nextSlowAt[i] = now + 8000L;
                int bytes = (idx == 5 || idx == 6 || idx == 7) ? 2 : 1;
                long timeout = idx == 7 ? 350L : 400L;
                if (idx == 7) {
                    // 0142 电压实际由 7E9 返回，临时切到功能寻址并过滤 7E9。
                    setHeader(rx, out, "7DF", "7E9");
                }
                Integer value = query(rx, out, SLOW_CMDS[i], bytes, timeout);
                if (value != null) applySlow(idx, value);
                if (idx == 7) {
                    setEngineHeader(rx, out);
                }
            }

            long nowMs = android.os.SystemClock.elapsedRealtime();
            float dt = prevTripMs == 0L ? 0f
                    : Math.min(5f, (nowMs - prevTripMs) / 1000f);
            prevTripMs = nowMs;
            float speedNow = value(0);
            float rateNow = value(5);
            if (rateNow <= 0f && value(6) > 0f) {
                rateNow = value(6) * 3600f / (14.7f * 745f);
            }
            if (rateNow <= 0f) {
                rateNow = estimateFuelRate();
            }
            currentFuelRate = rateNow;
            // 平均油耗只统计行驶过程；怠速/停车燃油单独用燃油率显示，
            // 避免长时间怠速后短距离行驶把平均油耗拉得很高。
            if (dt > 0f && speedNow > 2f) {
                tripFuel += rateNow * dt / 3600f;
                tripKm += speedNow * dt / 3600f;
            }
            if (tripKm > 0.01f) {
                avgFuel = tripFuel / tripKm * 100f;
            }
            ObdStore.update(speedNow, value(1), value(2), value(7),
                    avgFuel, value(4), rateNow, ObdStore.rpmMax);
            ObdStore.mapKpa = value(8);
            ObdStore.iatC = value(9);
            ObdStore.ambientC = values[12] != null ? value(12) : value(22);
            ObdStore.ambientValid = values[12] != null || values[22] != null;
            ObdStore.cabinC = value(21);
            ObdStore.cabinValid = values[21] != null;
            ObdStore.tpmsValid = values[13] != null && values[14] != null
                    && values[15] != null && values[16] != null;
            ObdStore.tpmsKpa[0] = value(13);
            ObdStore.tpmsKpa[1] = value(14);
            ObdStore.tpmsKpa[2] = value(15);
            ObdStore.tpmsKpa[3] = value(16);
            ObdStore.tpmsTempC[0] = value(17);
            ObdStore.tpmsTempC[1] = value(18);
            ObdStore.tpmsTempC[2] = value(19);
            ObdStore.tpmsTempC[3] = value(20);
            Thread.sleep(20L);
        }
    }

    private static void applySlow(int idx, int v) {
        if (idx == 2) values[2] = (float) (v - 40);
        else if (idx == 3) values[3] = (float) (v - 40);
        else if (idx == 4) values[4] = v * 100f / 255f;
        else if (idx == 5) values[5] = v / 20f;
        else if (idx == 6) values[6] = v / 100f;
        else if (idx == 7) values[7] = v / 1000f;
        else if (idx == 8) values[8] = (float) v;             // MAP kPa
        else if (idx == 9) values[9] = (float) (v - 40);      // IAT °C
        else if (idx == 10) values[10] = v * 100f / 255f;     // load %
        else if (idx == 11) values[11] = v * 100f / 255f;     // throttle %
        else if (idx == 12) values[12] = (float) (v - 40);    // ambient °C
    }

    /**
     * 变速箱/TPMS/空调扩展模块：每 10 秒集中读取一次。
     * 只读取单帧数据；读取完恢复 7DF，保证原车速/转速快读不受影响。
     */
    private static void pollExtensions(BlockingQueue<Byte> rx, OutputStream out)
            throws Exception {
        try {
            sendAndRead(rx, out, "ATFCSD300000", 250L);
            sendAndRead(rx, out, "ATFCSM1", 250L);
            // 发动机机油温度候选：7E0 的 22 010D，当前仍在 7E0/7E8 发动机头下。
            Integer oil = query22Int(rx, out, "010D");
            if (oil != null) {
                values[3] = (float) (oil - 40);
            }

            setExtendedHeader(rx, out, "740", "750");
            // 奇瑞 TPMS 原始字节：胎压 0.2 psi/bit；胎温 0.65°C/bit，偏移 -40°C。
            // 283 kPa 等旧值来自错误的 ×1.6 公式；按仪表反向核对后应使用下面的原始换算。
            int[] pressureDids = {0x3404, 0x3405, 0x3406, 0x3407};
            for (int i = 0; i < pressureDids.length; i++) {
                Integer v = query22Int(rx, out, String.format(Locale.US, "%04X",
                        pressureDids[i]));
                if (v != null) {
                    values[13 + i] = (float) (v * 0.2f * 6.894757f);
                }
            }
            int[] tempDids = {0x3408, 0x3409, 0x340A, 0x340B};
            for (int i = 0; i < tempDids.length; i++) {
                Integer v = query22Int(rx, out, String.format(Locale.US, "%04X",
                        tempDids[i]));
                if (v != null) {
                    values[17 + i] = (float) (v * 0.65f - 40f);
                }
            }

            // HVAC 74B：6802 是过滤后的环境温度，6803 是车内温度。
            // 两路温度都是 raw/2 - 40。
            setExtendedHeader(rx, out, "74B", "75B");
            Integer ambient = query22Int(rx, out, "6802");
            if (ambient != null) {
                values[22] = ambient / 2f - 40f;
            }
            Integer cabin = query22Int(rx, out, "6803");
            if (cabin != null) {
                values[21] = cabin / 2f - 40f;
            }
        } finally {
            try {
                sendAndRead(rx, out, "ATAR", 250L);
                sendAndRead(rx, out, "ATFCSM0", 250L);
                setEngineHeader(rx, out);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void setEngineHeader(BlockingQueue<Byte> rx, OutputStream out)
            throws Exception {
        setHeader(rx, out, "7E0", "7E8");
    }

    private static void setHeader(BlockingQueue<Byte> rx, OutputStream out,
                                  String header, String response) throws Exception {
        sendAndRead(rx, out, "ATSH" + header, 250L);
        sendAndRead(rx, out, "ATCRA" + response, 250L);
    }

    private static void setExtendedHeader(BlockingQueue<Byte> rx, OutputStream out,
                                          String header, String response)
            throws Exception {
        sendAndRead(rx, out, "ATSH" + header, 250L);
        sendAndRead(rx, out, "ATFCSH" + header, 250L);
        sendAndRead(rx, out, "ATCRA" + response, 250L);
    }

    private static Integer query22Int(BlockingQueue<Byte> rx, OutputStream out,
                                       String did) throws Exception {
        String response = exchange(rx, out, "22" + did, 250L);
        if (response == null) return null;
        String compact = response.toUpperCase(Locale.US).replaceAll("[^0-9A-F]", "");
        String prefix = "62" + did;
        int idx = compact.indexOf(prefix);
        if (idx < 0) return null;
        int pos = idx + prefix.length();
        if (compact.length() < pos + 2) return null;
        try {
            return Integer.parseInt(compact.substring(pos, pos + 2), 16);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 没有 MAF/燃油率时，用 MAP + VE 模型估算燃油率（L/h）。 */
    private static float estimateFuelRate() {
        float map = value(8);
        float rpm = value(1);
        if (map <= 0f || rpm <= 0f) return 0f;
        float iat = values[9] != null ? value(9) : 25f;
        float ve = veAt(rpm);
        double airGps = (map * 1000.0) * 0.001498 * (rpm / 120.0) * ve
                / (287.05 * (iat + 273.15)) * 1000.0;
        if (airGps <= 0.0) return 0f;
        return (float) (airGps / 14.7 / 745.0 * 3600.0);
    }

    private static float veAt(float rpm) {
        float[] rpmTable = {1000f, 2000f, 3000f, 4000f, 5000f,
                6000f, 7000f, 8000f};
        float[] veTable = {0.70f, 0.75f, 0.80f, 0.85f, 0.85f,
                0.85f, 0.80f, 0.75f};
        if (rpm <= rpmTable[0]) return veTable[0];
        for (int i = 1; i < rpmTable.length; i++) {
            if (rpm <= rpmTable[i]) {
                float t = (rpm - rpmTable[i - 1])
                        / (rpmTable[i] - rpmTable[i - 1]);
                return veTable[i - 1] + t * (veTable[i] - veTable[i - 1]);
            }
        }
        return veTable[veTable.length - 1];
    }

    static float value(int index) {
        Object v = values[index];
        return v instanceof Number ? ((Number) v).floatValue() : 0f;
    }

    private static void sendAndRead(BlockingQueue<Byte> rx, OutputStream out,
                                    String cmd, long timeoutMs) throws Exception {
        BridgeLog.log("obd-tx", cmd);
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        readResponse(rx, timeoutMs);
    }

    private static String exchange(BlockingQueue<Byte> rx, OutputStream out,
                                   String cmd, long timeoutMs) throws Exception {
        BridgeLog.log("obd-tx", cmd);
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        return readResponse(rx, timeoutMs);
    }

    private static Integer query(BlockingQueue<Byte> rx, OutputStream out,
                                 String cmd, int byteCount, long timeoutMs) throws Exception {
        String response = exchange(rx, out, cmd, timeoutMs);
        return parsePid(response, cmd.substring(2), byteCount);
    }

    private static Long queryLong(BlockingQueue<Byte> rx, OutputStream out,
                                  String cmd, int byteCount, long timeoutMs) throws Exception {
        BridgeLog.log("obd-tx", cmd);
        out.write((cmd + "\r").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        String response = readResponse(rx, timeoutMs);
        return parsePidLong(response, cmd.substring(2), byteCount);
    }

    private static String readResponse(BlockingQueue<Byte> rx, long timeoutMs) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            Byte b = rx.poll(20L, TimeUnit.MILLISECONDS);
            if (b == null) continue;
            if (b == '>') break;
            buffer.write(b);
        }
        String line = new String(buffer.toByteArray(), StandardCharsets.US_ASCII);
        lastRaw = line.replace("\r", " ").replace("\n", " ").trim();
        BridgeLog.log("obd-rx", lastRaw);
        return line;
    }

    private static Long parsePidLong(String response, String pid, int byteCount) {
        return parsePidLong(response, pid, byteCount, "7E8");
    }

    /**
     * 多 ECU 同时响应时按响应头取值。发动机数据取 7E8，
     * 电瓶电压 0142 实际由 7E9 返回；找不到指定头时再退回任意响应。
     */
    private static Long parsePidLong(String response, String pid, int byteCount,
                                     String preferredHeader) {
        if (response == null) return null;
        String upper = response.toUpperCase(Locale.US);
        if (preferredHeader != null && !preferredHeader.isEmpty()) {
            for (String line : upper.split("[\\r\\n]+")) {
                String l = line.trim();
                if (l.startsWith(preferredHeader)) {
                    Long value = parsePidFromCompact(l.replaceAll("[^0-9A-F]", ""),
                            pid, byteCount);
                    if (value != null) return value;
                }
            }
        }
        for (String line : upper.split("[\\r\\n]+")) {
            Long value = parsePidFromCompact(line.replaceAll("[^0-9A-F]", ""),
                    pid, byteCount);
            if (value != null) return value;
        }
        return parsePidFromCompact(upper.replaceAll("[^0-9A-F]", ""), pid, byteCount);
    }

    private static Long parsePidFromCompact(String compact, String pid, int byteCount) {
        String prefix = "41" + pid.toUpperCase(Locale.US);
        int idx = compact.indexOf(prefix);
        if (idx < 0) return null;
        int pos = idx + prefix.length();
        if (compact.length() < pos + byteCount * 2) return null;
        long value = 0;
        try {
            for (int i = 0; i < byteCount; i++) {
                value = (value << 8) | Integer.parseInt(
                        compact.substring(pos + i * 2, pos + i * 2 + 2), 16);
            }
        } catch (Throwable t) {
            return null;
        }
        return value;
    }

    private static Integer parsePid(String response, String pid, int byteCount) {
        return parsePid(response, pid, byteCount, preferredHeader(pid));
    }

    private static Integer parsePid(String response, String pid, int byteCount,
                                    String preferredHeader) {
        Long value = parsePidLong(response, pid, byteCount, preferredHeader);
        return value == null ? null : value.intValue();
    }

    private static String preferredHeader(String pid) {
        // 本车 0142 电压由 7E9 返回，其余发动机标准 PID 以 7E8 为准。
        return "42".equalsIgnoreCase(pid) ? "7E9" : "7E8";
    }

    private static boolean hasBit(long mask, int pid, int base) {
        return (mask & (1L << (pid - base))) != 0L;
    }
}
