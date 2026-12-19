package com.dsh.carbridge;

import android.content.Context;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;

/** Receives HUD log files from PhoneHUD and stores them in the selected log folder. */
public final class BridgeLogServer {

    public static final int PORT = 19803;
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Object LOCK = new Object();
    private static BridgeLogServer instance;
    private final Context context;
    private volatile boolean running;
    private ServerSocket server;

    private BridgeLogServer(Context context) {
        this.context = context.getApplicationContext();
    }

    public static void start(Context context) {
        synchronized (LOCK) {
            if (instance != null && instance.running) return;
            instance = new BridgeLogServer(context);
            instance.startInternal();
        }
    }

    private void startInternal() {
        running = true;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() { acceptLoop(); }
        }, "carbridge-log-server");
        thread.setDaemon(true);
        thread.start();
    }

    private void acceptLoop() {
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(PORT));
            server = ss;
            BridgeLog.log("log-server", "listening " + PORT);
            while (running) {
                final Socket socket = ss.accept();
                new Thread(new Runnable() {
                    @Override
                    public void run() { handle(socket); }
                }, "carbridge-log-client").start();
            }
        } catch (Throwable t) {
            if (running) BridgeLog.error("log-server", "accept failed", t);
        }
    }

    private void handle(Socket socket) {
        try {
            socket.setSoTimeout(60000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String first = readLine(in);
            if ("HUD_LOG_STATUS".equals(first)) {
                String blocked = BridgeLog.receiveBlockReason(context);
                write(out, blocked == null ? "OK" : "ERR " + blocked);
                return;
            }
            if (!"HUD_LOG_FILE/1".equals(first)) {
                write(out, "ERR 未知的日志协议");
                return;
            }
            String name64 = "";
            long size = -1L;
            String sha = "";
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                if (line.startsWith("name64=")) {
                    name64 = line.substring(7);
                } else if (line.startsWith("size=")) {
                    try { size = Long.parseLong(line.substring(5).trim()); }
                    catch (Throwable ignored) { size = -1L; }
                } else if (line.startsWith("sha256=")) {
                    sha = line.substring(7).trim();
                }
            }
            String name;
            try {
                name = new String(Base64.decode(name64, Base64.DEFAULT), UTF8);
            } catch (Throwable t) {
                write(out, "ERR HUD 日志文件名无效");
                return;
            }
            String blocked = BridgeLog.receiveBlockReason(context);
            if (blocked != null) {
                write(out, "ERR " + blocked);
                return;
            }
            try {
                String saved = BridgeLog.saveHudLog(context, name, size, in, sha);
                BridgeLog.log("hud-log", "saved " + saved + " bytes=" + size);
                write(out, "OK " + saved);
            } catch (Throwable t) {
                String msg = t.getMessage();
                if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
                if (msg.contains("\n")) msg = msg.replace('\n', ' ');
                BridgeLog.error("hud-log", "save failed", t);
                write(out, "ERR " + msg);
            }
        } catch (Throwable t) {
            BridgeLog.error("log-server", "connection failed", t);
        } finally {
            try { socket.close(); } catch (Throwable ignored) { }
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 8192) throw new IOException("日志请求头过大");
        }
        if (c == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), UTF8);
    }

    private static void write(OutputStream out, String text) {
        try {
            out.write((text + "\n").getBytes(UTF8));
            out.flush();
        } catch (Throwable ignored) {
        }
    }
}
