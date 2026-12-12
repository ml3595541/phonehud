package com.dsh.carbridge;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;

/** 连接魔改高德的本地 45231 端口，接收 traffic_light_schedule 等 JSON。 */
public final class HookTcpClient {

    private static final String TAG = "CarBridge";
    public static final int PORT = 45231;

    public interface Listener {
        void onLine(String line);
    }

    private final Listener listener;
    private Thread thread;
    private volatile boolean running;
    private volatile Socket socket;

    public HookTcpClient(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        stop();
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "carbridge-hook-tcp");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        closeSocket();
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void loop() {
        while (running) {
            Socket client = null;
            try {
                client = new Socket();
                client.setTcpNoDelay(true);
                client.connect(new InetSocketAddress("127.0.0.1", PORT), 1500);
                socket = client;
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        client.getInputStream(), Charset.forName("UTF-8")));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    if (listener != null && !line.trim().isEmpty()) {
                        listener.onLine(line);
                    }
                }
            } catch (Throwable t) {
                // 高德没启动或还没监听 45231，继续重试
            } finally {
                if (socket == client) {
                    socket = null;
                }
                close(client);
            }
            if (running) {
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    private void closeSocket() {
        Socket s = socket;
        socket = null;
        close(s);
    }

    private static void close(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
