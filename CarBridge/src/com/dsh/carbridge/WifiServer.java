package com.dsh.carbridge;

import android.content.Intent;
import android.util.Log;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * WiFi TCP 服务端：手机连到车机 IP:8765，车机把广播 JSON 一行一条发过去。
 * 和蓝牙 SPP 使用完全相同的数据格式。
 */
public class WifiServer {

    public static final int PORT = 8765;
    private static final String TAG = "CarBridge";
    private static final int MAX_LINE = 16 * 1024;

    public interface Listener {
        void onStatus(String text);
    }

    private final Listener listener;
    private final CopyOnWriteArrayList<Client> clients = new CopyOnWriteArrayList<>();
    private volatile boolean running;
    private ServerSocket serverSocket;
    private Thread thread;
    private Thread heartbeat;

    public WifiServer(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "carbridge-wifi");
        thread.setDaemon(true);
        thread.start();

        heartbeat = new Thread(new Runnable() {
            @Override
            public void run() {
                heartbeatLoop();
            }
        }, "carbridge-wifi-heartbeat");
        heartbeat.setDaemon(true);
        heartbeat.start();
    }

    public void stop() {
        running = false;
        closeQuietly(serverSocket);
        for (Client client : clients) {
            client.close();
        }
        clients.clear();
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        if (heartbeat != null) {
            heartbeat.interrupt();
            heartbeat = null;
        }
    }

    public int getPort() {
        return PORT;
    }

    private void acceptLoop() {
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(PORT));
        } catch (Throwable t) {
            status("WiFi 端口 " + PORT + " 不可用: " + t.getClass().getSimpleName());
            Log.w(TAG, "wifi bind failed", t);
            return;
        }
        status("WiFi 等待连接 :" + PORT);
        while (running) {
            Socket socket = null;
            try {
                socket = serverSocket.accept();
                Client client = new Client(socket);
                clients.add(client);
                String ip;
                try {
                    ip = socket.getInetAddress().getHostAddress();
                } catch (Throwable t) {
                    ip = "?";
                }
                status("WiFi 已连接: " + ip);
            } catch (Throwable t) {
                if (running) {
                    status("WiFi 等待连接 :" + PORT);
                }
                closeQuietly(socket);
            }
        }
    }

    public void send(Intent intent) {
        if (clients.isEmpty()) {
            return;
        }
        try {
            String line = BridgeJson.fromIntent(intent);
            if (line == null || line.length() > MAX_LINE) {
                return;
            }
            for (Client client : clients) {
                if (!client.send(line)) {
                    clients.remove(client);
                }
            }
            if (clients.isEmpty()) {
                status("WiFi 等待连接 :" + PORT);
            }
        } catch (Throwable t) {
            Log.w(TAG, "wifi send failed", t);
        }
    }

    private void heartbeatLoop() {
        while (running) {
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException e) {
                return;
            }
            if (clients.isEmpty()) {
                continue;
            }
            String line = "{\"t\":" + System.currentTimeMillis()
                    + ",\"key\":10046,\"extras\":{}}";
            for (Client client : clients) {
                if (!client.send(line)) {
                    clients.remove(client);
                }
            }
            if (clients.isEmpty()) {
                status("WiFi 等待连接 :" + PORT);
            }
        }
    }

    private void status(String text) {
        if (listener != null) {
            listener.onStatus(text);
        }
    }

    private static void closeQuietly(ServerSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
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

    private static final class Client {
        private final Socket socket;
        private final OutputStream output;

        Client(Socket socket) throws Exception {
            this.socket = socket;
            this.output = socket.getOutputStream();
        }

        boolean send(String line) {
            try {
                byte[] bytes = (line + "\n").getBytes(Charset.forName("UTF-8"));
                synchronized (this) {
                    output.write(bytes);
                    output.flush();
                }
                return true;
            } catch (Throwable t) {
                close();
                return false;
            }
        }

        void close() {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
