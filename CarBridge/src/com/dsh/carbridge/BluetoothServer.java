package com.dsh.carbridge;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.util.Log;


import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.UUID;

/**
 * 蓝牙 SPP 服务端。手机作为客户端连上来，车机把广播 JSON 一行一条发过去。
 */
public class BluetoothServer {

    private static final String TAG = "CarBridge";
    private static final String NAME = "PhoneHUDBridge";
    private static final UUID UUID_SPP =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final int MAX_LINE = 16 * 1024;

    public interface Listener {
        void onStatus(String text);
    }

    private final Listener listener;
    private volatile boolean running;
    private BluetoothServerSocket serverSocket;
    private BluetoothSocket clientSocket;
    private volatile OutputStream output;
    private Thread thread;
    private int sent;
    private volatile String lastLoggedStatus = "";

    public BluetoothServer(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "carbridge-accept");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        closeQuietly(serverSocket);
        closeQuietly(clientSocket);
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void acceptLoop() {
        BluetoothAdapter adapter;
        try {
            adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                status("本机没有蓝牙");
                return;
            }
            if (!adapter.isEnabled()) {
                status("蓝牙未开启");
                return;
            }
            serverSocket = adapter.listenUsingRfcommWithServiceRecord(NAME, UUID_SPP);
        } catch (SecurityException t) {
            status("缺少蓝牙/附近设备权限");
            BridgeLog.error("bt", "listen permission denied", t);
            Log.w(TAG, "listen permission denied", t);
            return;
        } catch (Throwable t) {
            status("SPP 不可用: " + t.getClass().getSimpleName());
            BridgeLog.error("bt", "listen failed", t);
            Log.w(TAG, "listen failed", t);
            return;
        }

        while (running) {
            BluetoothSocket socket = null;
            try {
                status("等待手机连接");
                socket = serverSocket.accept();
                if (!running) {
                    closeQuietly(socket);
                    break;
                }
                clientSocket = socket;
                output = socket.getOutputStream();
                String name;
                try {
                    name = socket.getRemoteDevice().getName();
                } catch (Throwable t) {
                    name = "?";
                }
                status("手机已连接: " + (name == null ? "?" : name));
                // 手机端只收不发，这里阻塞读用来发现断开
                InputStream input = socket.getInputStream();
                byte[] buffer = new byte[256];
                while (running && input.read(buffer) >= 0) {
                    // 忽略手机发来的内容
                }
                status("手机断开，等待重连");
            } catch (Throwable t) {
                if (running) {
                    status("等待重连: " + t.getClass().getSimpleName());
                }
            } finally {
                closeQuietly(socket);
                if (clientSocket == socket) {
                    clientSocket = null;
                    output = null;
                }
            }
            try {
                Thread.sleep(800L);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    public void send(Intent intent) {
        OutputStream out = output;
        if (out == null) {
            return;
        }
        try {
            String line = BridgeJson.fromIntent(intent);
            if (line == null || line.length() > MAX_LINE) {
                return;
            }
            byte[] bytes = (line + "\n").getBytes(Charset.forName("UTF-8"));
            synchronized (this) {
                out.write(bytes);
                out.flush();
            }
            BridgeLog.log("bt-tx", line);
            sent++;
            if (sent <= 5 || sent % 200 == 0) {
                Log.d(TAG, "sent=" + sent + " key=" + intent.getIntExtra("KEY_TYPE", 0));
            }
        } catch (Throwable t) {
            BridgeLog.error("bt", "send failed", t);
            Log.w(TAG, "send failed", t);
            closeQuietly(clientSocket);
            clientSocket = null;
            output = null;
            status("发送断开，等待重连");
        }
    }

    private void status(String text) {
        if (text != null && !text.equals(lastLoggedStatus)) {
            lastLoggedStatus = text;
            BridgeLog.log("bt", text);
        }
        if (listener != null) {
            listener.onStatus(text);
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

    private static void closeQuietly(BluetoothServerSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
