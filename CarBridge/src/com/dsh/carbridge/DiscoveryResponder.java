package com.dsh.carbridge;

import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;

/**
 * UDP 自动发现：手机向 255.255.255.255:8766 发探测，车机回自己的端口和名字。
 * 手机用回包的源 IP 作为车机 IP，所以这里不用猜本机地址。
 */
public class DiscoveryResponder {

    public static final int PORT = 8766;
    private static final String TAG = "CarBridge";
    private static final String REQUEST = "PHONEHUD_DISCOVER_V1";
    private static final String REPLY = "PHONEHUD_CAR_V1";
    public static volatile String status = "未启动";
    public static volatile int requests = 0;

    private volatile boolean running;
    private DatagramSocket socket;
    private Thread thread;

    public void start() {
        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "carbridge-discovery");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
    }

    private void loop() {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(PORT));
        } catch (Throwable t) {
            status = "8766 端口失败";
            Log.w(TAG, "discovery bind failed", t);
            return;
        }
        status = "监听 8766";
        byte[] buffer = new byte[256];
        while (running) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                String text = new String(packet.getData(), packet.getOffset(),
                        packet.getLength(), Charset.forName("UTF-8")).trim();
                if (!REQUEST.equals(text)) {
                    continue;
                }
                requests++;
                JSONObject reply = new JSONObject();
                reply.put("magic", REPLY);
                reply.put("port", WifiServer.PORT);
                reply.put("logPort", BridgeLogServer.PORT);
                reply.put("name", Build.MODEL == null ? "CarBridge" : Build.MODEL);
                byte[] bytes = reply.toString().getBytes(Charset.forName("UTF-8"));
                socket.send(new DatagramPacket(bytes, bytes.length,
                        packet.getAddress(), packet.getPort()));
            } catch (Throwable t) {
                if (running) {
                    Log.w(TAG, "discovery loop: " + t.getClass().getSimpleName());
                }
            }
        }
    }
}
