package com.dsh.carbridge;

import android.util.Log;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

/**
 * 车机广播搜索手机 HUD，手机回复自己的 IP + 19800 端口。
 */
final class PhoneDiscovery {

    static final int PORT = 19801;
    private static final String TAG = "CarBridge";
    private static final String REQUEST = "PHONEHUD_DISCOVER_V2";
    private static final String REPLY = "PHONEHUD_PHONE_V2";

    static final class Device {
        final String ip;
        final int port;
        final int updatePort;

        Device(String ip, int port, int updatePort) {
            this.ip = ip;
            this.port = port;
            this.updatePort = updatePort;
        }
    }

    private PhoneDiscovery() {
    }

    static Device discover(int timeoutMs) {
        DatagramSocket socket = null;
        try {
            List<InetAddress> targets = new ArrayList<>();
            targets.add(InetAddress.getByName("255.255.255.255"));
            try {
                Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
                while (interfaces != null && interfaces.hasMoreElements()) {
                    NetworkInterface network = interfaces.nextElement();
                    if (!network.isUp() || network.isLoopback()) {
                        continue;
                    }
                    for (InterfaceAddress address : network.getInterfaceAddresses()) {
                        InetAddress broadcast = address.getBroadcast();
                        if (broadcast != null) {
                            targets.add(broadcast);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(250);
            byte[] request = REQUEST.getBytes(Charset.forName("UTF-8"));
            long end = System.currentTimeMillis() + Math.max(600, timeoutMs);
            long nextSend = 0L;
            byte[] buffer = new byte[512];

            while (System.currentTimeMillis() < end) {
                long now = System.currentTimeMillis();
                if (now >= nextSend) {
                    nextSend = now + 500L;
                    for (InetAddress target : targets) {
                        try {
                            socket.send(new DatagramPacket(request, request.length,
                                    target, PORT));
                        } catch (Throwable ignored) {
                        }
                    }
                }
                try {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    socket.receive(packet);
                    String text = new String(packet.getData(), packet.getOffset(),
                            packet.getLength(), Charset.forName("UTF-8"));
                    JSONObject object = new JSONObject(text);
                    if (!REPLY.equals(object.optString("magic"))) {
                        continue;
                    }
                    int port = object.optInt("port", 19800);
                    int updatePort = object.optInt("updatePort", HudUpdatePusher.UPDATE_PORT);
                    String ip = packet.getAddress().getHostAddress();
                    Log.d(TAG, "phone found " + ip + ":" + port
                            + " update=" + updatePort);
                    return new Device(ip, port, updatePort);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "discover: " + t.getClass().getSimpleName());
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }
}
