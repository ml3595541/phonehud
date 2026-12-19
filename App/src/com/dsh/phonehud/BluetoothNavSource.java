package com.dsh.phonehud;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.UUID;

/**
 * 手机端蓝牙数据源：连接车机端 CarBridge 的 SPP 服务，读取 JSON 行。
 *
 * 车机端每条广播发一行：
 *   {"t":...,"key":10001,"extras":{"ICON":"3","SEG_REMAIN_DIS":"34",...}}
 */
public class BluetoothNavSource {

    private static final String TAG = "HudBt";
    private static final UUID UUID_SPP =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    public interface Listener {
        void onFrame();

        void onStatus(boolean connected);
    }

    private final Context context;
    private final HudState state;
    private final Listener listener;

    private volatile boolean running;
    private Thread thread;
    private BluetoothSocket socket;
    private String mac = "";

    public BluetoothNavSource(Context context, HudState state, Listener listener) {
        this.context = context.getApplicationContext();
        this.state = state;
        this.listener = listener;
    }

    public void start(String mac) {
        String next = mac == null ? "" : mac.trim();
        if (running && next.equals(this.mac)) {
            return;
        }
        stop();
        this.mac = next;
        if (this.mac.isEmpty()) {
            Log.w(TAG, "no mac");
            return;
        }
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                connectLoop();
            }
        }, "hud-bt");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        closeQuietly(socket);
        socket = null;
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void connectLoop() {
        while (running) {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                Log.w(TAG, "no bluetooth adapter");
                sleep(3000L);
                continue;
            }
            if (!adapter.isEnabled()) {
                Log.w(TAG, "bluetooth disabled");
                sleep(2000L);
                continue;
            }
            BluetoothSocket client = null;
            try {
                BluetoothDevice device = adapter.getRemoteDevice(mac);
                client = device.createRfcommSocketToServiceRecord(UUID_SPP);
                try {
                    // 不做扫描；取消扫描在 Android 12+ 需要 BLUETOOTH_SCAN
                } catch (Throwable ignored) {
                }
                Log.d(TAG, "connecting " + mac);
                client.connect();
                socket = client;
                state.btConnected = true;
                HudLog.log("bt", "connected " + mac);
                if (listener != null) {
                    listener.onStatus(true);
                }
                Log.d(TAG, "connected");
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        client.getInputStream(), Charset.forName("UTF-8")));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    handle(line);
                }
                Log.d(TAG, "remote closed");
            } catch (Throwable t) {
                if (running) {
                    Log.w(TAG, "connect/read: " + t.getClass().getSimpleName());
                }
            } finally {
                state.btConnected = false;
                HudLog.log("bt", "disconnected");
                if (listener != null) {
                    listener.onStatus(false);
                }
                closeQuietly(client);
                socket = null;
            }
            if (running) {
                sleep(2000L);
            }
        }
    }

    private void handle(String line) {
        HudLog.log("bt-rx", line);
        // 自动模式：WiFi 数据新鲜时优先 WiFi，蓝牙只在 WiFi 掉线后接管
        if (state.autoMode
                && SystemClock.elapsedRealtime() - state.lastWifiFrameMs < 2500L) {
            return;
        }
        if (BridgeFrameParser.handle(line, state)) {
            if (!state.autoMode) {
                state.source = "bt";
            }
            state.lastBtFrameMs = SystemClock.elapsedRealtime();
            if (listener != null) {
                listener.onFrame();
            }
        }
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
        }
    }

    private static void closeQuietly(BluetoothSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
