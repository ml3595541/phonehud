package com.dsh.phonehud;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;

/** 手机端直连本机猴哥魔改高德的 45231 TCP 数据。 */
final class HookTcpSource {

    private static final String TAG = "HudBridge";
    static final int PORT = 45231;

    interface Listener {
        void onData();
    }

    private final HudState state;
    private final Listener listener;
    private Thread thread;
    private volatile boolean running;
    private volatile Socket socket;

    HookTcpSource(HudState state, Listener listener) {
        this.state = state;
        this.listener = listener;
    }

    void start() {
        if (running) {
            return;
        }
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "hud-hook-tcp");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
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
                client.connect(new InetSocketAddress("127.0.0.1", PORT), 1200);
                socket = client;
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        client.getInputStream(), Charset.forName("UTF-8")));
                String line;
                while (running && (line = reader.readLine()) != null) {
                    if (line.trim().isEmpty()) {
                        continue;
                    }
                    // 防止异常超长行导致 JSON 解析 OOM
                    if (line.length() > 65536) {
                        continue;
                    }
                    HudLog.log("hook-rx", line);
                    BridgeFrameParser.parseHookLine(line, state);
                    if (listener != null) {
                        listener.onData();
                    }
                }
            } catch (Throwable t) {
                // 高德未启动或 45231 未监听，继续重试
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
