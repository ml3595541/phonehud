package com.dsh.phonehud;

import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * gps流转/LaneNav 结构：手机是 TCP 服务端，车机主动连手机。
 * 每个连接独立读线程，accept 不阻塞在旧连接上；旧连接半死也不影响车机重连。
 */
public class WifiNavSource {

    private static final String TAG = "HudWifi";
    public static final int PORT = 19800;

    public interface Listener {
        void onFrame();

        void onStatus(boolean connected, String text);
    }

    private final HudState state;
    private final Listener listener;
    private final Object lock = new Object();
    private final Set<Socket> clients =
            java.util.Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());

    private Thread thread;
    private volatile boolean running;
    private volatile ServerSocket server;
    private int port = PORT;
    private PhoneDiscoveryResponder discovery;
    private boolean connected;

    public WifiNavSource(HudState state, Listener listener) {
        this.state = state;
        this.listener = listener;
    }

    public void start(int port) {
        synchronized (lock) {
            if (running && this.port == port) {
                return;
            }
        }
        stop();
        this.port = port;
        synchronized (lock) {
            running = true;
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    acceptLoop();
                }
            }, "hud-wifi-accept");
            thread.setDaemon(true);
            thread.start();
            discovery = new PhoneDiscoveryResponder();
            discovery.start();
        }
    }

    public void stop() {
        Thread old;
        boolean was;
        synchronized (lock) {
            running = false;
            old = thread;
            thread = null;
            was = connected;
            connected = false;
            closeQuietly(server);
            server = null;
            if (discovery != null) {
                discovery.stop();
                discovery = null;
            }
            for (Socket socket : clients) {
                closeQuietly(socket);
            }
            clients.clear();
        }
        if (old != null) {
            old.interrupt();
            try {
                old.join(1000L);
            } catch (InterruptedException ignored) {
            }
        }
        if (was) {
            notifyStatus(false, "WiFi 已断开");
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void acceptLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(port));
            server = ss;
            notifyStatus(false, "监听 " + port + "，等待车机连接");
            while (running) {
                final Socket socket = ss.accept();
                if (!running) {
                    closeQuietly(socket);
                    break;
                }
                try {
                    socket.setTcpNoDelay(true);
                    socket.setKeepAlive(true);
                } catch (Throwable ignored) {
                }
                clients.add(socket);
                setConnected(true, "车机已连接");
                Thread reader = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        readClient(socket);
                    }
                }, "hud-wifi-read");
                reader.setDaemon(true);
                reader.start();
            }
        } catch (Throwable t) {
            if (running) {
                Log.w(TAG, "wifi accept: " + t.getClass().getSimpleName());
            }
        }
    }

    private void readClient(Socket socket) {
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), Charset.forName("UTF-8")));
            String line;
            while (running && (line = reader.readLine()) != null) {
                try {
                    handle(line);
                } catch (Throwable t) {
                    Log.w(TAG, "bad wifi line: " + t.getClass().getSimpleName());
                }
            }
        } catch (Throwable t) {
            if (running) {
                Log.w(TAG, "wifi read: " + t.getClass().getSimpleName());
            }
        } finally {
            clients.remove(socket);
            closeQuietly(socket);
            if (clients.isEmpty()) {
                setConnected(false, "车机已断开，等待重连");
            }
        }
    }

    private void setConnected(boolean value, String text) {
        synchronized (lock) {
            if (connected == value || !running) {
                return;
            }
            connected = value;
        }
        notifyStatus(value, text);
    }

    private void notifyStatus(boolean value, String text) {
        HudLog.log("wifi", text);
        state.wifiConnected = value;
        state.wifiStatus = text;
        if (listener != null) {
            listener.onStatus(value, text);
        }
    }

    private void handle(String line) {
        HudLog.log("wifi-rx", line);
        if (BridgeFrameParser.handle(line, state)) {
            if (!state.autoMode) {
                state.source = "wifi";
            }
            state.lastWifiFrameMs = SystemClock.elapsedRealtime();
            if (listener != null) {
                listener.onFrame();
            }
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
}
