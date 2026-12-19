package com.dsh.carbridge;

import android.content.Intent;
import android.util.Log;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 手机是服务端，车机是客户端。
 * 发送只由一个 writer 线程负责：广播线程只入队，绝不直接碰 socket，
 * 避免“广播线程写一半、心跳线程又写/关连接”导致的反复断开。
 */
public class WifiClient {

    private static final String TAG = "CarBridge";
    private static final int MAX_LINE = 16 * 1024;
    public static volatile String lastError = "";

    public interface Listener {
        void onStatus(String text);
    }

    private final Listener listener;
    private final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>(64);
    private volatile boolean running;
    private volatile Socket socket;
    private volatile OutputStream output;
    private Thread thread;
    private String host = "";
    private int port = 19800;
    private volatile String lastLoggedStatus = "";

    public WifiClient(Listener listener) {
        this.listener = listener;
    }

    public void start(String host, int port) {
        stop();
        this.host = host == null ? "" : host.trim();
        this.port = port;
        if (this.host.isEmpty() || port <= 0 || port > 65535) {
            status("手机 IP 未设置");
            return;
        }
        queue.clear();
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "carbridge-wifi-writer");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        queue.clear();
        closeQuietly(socket);
        socket = null;
        output = null;
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    /** 广播线程只做 JSON 和入队，不直接写 socket、不关 socket。 */
    public boolean isConnected() {
        Socket s = socket;
        return running && output != null && s != null && !s.isClosed();
    }

    public void send(Intent intent) {
        int key = intent.getIntExtra("KEY_TYPE", 0);
        if (key != 10001 && key != 60073 && key != 13011 && key != 13012
                && key != 60021 && key != 12011 && key != 12110 && key != 10019
                && key != 90001) {
            return;
        }
        String line;
        try {
            line = BridgeJson.fromIntent(intent);
        } catch (Throwable t) {
            lastError = "build key=" + key + " " + t.getClass().getSimpleName();
            BridgeLog.error("wifi", "build failed key=" + key, t);
            Log.w(TAG, "wifi build failed key=" + key, t);
            return;
        }
        if (line == null || line.length() > MAX_LINE) {
            return;
        }
        if (!queue.offer(line)) {
            // 积压时只保留最新一帧，避免旧数据排队造成延迟
            BridgeLog.log("wifi-drop", line);
            queue.clear();
            queue.offer(line);
        }
    }

    private void loop() {
        while (running) {
            Socket client = null;
            String targetHost = host;
            int targetPort = port;
            try {
                if ("auto".equalsIgnoreCase(host)) {
                    status("正在搜索手机 HUD…");
                    PhoneDiscovery.Device found = PhoneDiscovery.discover(1500);
                    if (found != null) {
                        targetHost = found.ip;
                        targetPort = found.port;
                    } else {
                        targetHost = "192.168.43.1";
                        targetPort = 19800;
                    }
                }
                client = new Socket();
                client.setTcpNoDelay(true);
                client.connect(new InetSocketAddress(targetHost, targetPort), 3000);
                socket = client;
                output = client.getOutputStream();
                status("手机已连接 " + targetHost + ":" + targetPort);
                Log.d(TAG, "wifi connected " + targetHost + ":" + targetPort);

                while (running && !client.isClosed()) {
                    String line = queue.poll(2, TimeUnit.SECONDS);
                    if (!running) {
                        break;
                    }
                    if (line == null) {
                        line = "{\"t\":" + System.currentTimeMillis()
                                + ",\"key\":10046,\"extras\":{}}";
                    }
                    writeLine(line);
                }
            } catch (Throwable t) {
                if (running) {
                    lastError = "conn " + t.getClass().getSimpleName();
                    BridgeLog.error("wifi", "connect failed: " + lastError, t);
                    Log.w(TAG, "wifi conn: " + t.getClass().getSimpleName());
                }
            } finally {
                output = null;
                socket = null;
                closeQuietly(client);
                if (running) {
                    status("等待手机 " + targetHost + ":" + targetPort);
                }
            }
            if (running) {
                try {
                    Thread.sleep(1500L);
                } catch (InterruptedException ignored) {
                }
            }
        }
    }

    private void writeLine(String line) throws Exception {
        OutputStream out = output;
        if (out == null) {
            throw new java.io.IOException("no output");
        }
        byte[] bytes = (line + "\n").getBytes(Charset.forName("UTF-8"));
        out.write(bytes);
        out.flush();
        BridgeLog.log("wifi-tx", line);
    }

    private void status(String text) {
        if (text != null && !text.equals(lastLoggedStatus)) {
            lastLoggedStatus = text;
            BridgeLog.log("wifi", text);
        }
        if (listener != null) {
            listener.onStatus(text);
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
