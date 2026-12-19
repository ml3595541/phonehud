package com.dsh.phonehud;

import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.nio.charset.Charset;

/**
 * 车机 CarBridge 广播搜索手机时，手机回复自己的 IP 和 HUD 端口。
 * 对应车机端 PhoneDiscovery。
 */
final class PhoneDiscoveryResponder {

    static final int PORT = 19801;
    private static final String TAG = "HudWifi";
    private static final String REQUEST = "PHONEHUD_DISCOVER_V2";
    private static final String REPLY = "PHONEHUD_PHONE_V2";

    private volatile boolean running;
    private DatagramSocket socket;
    private Thread thread;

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
        }, "hud-phone-discovery");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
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
            Log.w(TAG, "discovery bind: " + t.getClass().getSimpleName());
            return;
        }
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
                JSONObject reply = new JSONObject();
                reply.put("magic", REPLY);
                reply.put("port", WifiNavSource.PORT);
                reply.put("updatePort", HudUpdateServer.PORT);
                reply.put("name", Build.MODEL == null ? "PhoneHUD" : Build.MODEL);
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
