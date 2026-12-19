package com.dsh.phonehud;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 局域网 UDP 自动发现 CarBridge。车机监听 8766，回包源 IP 就是车机 IP。
 */
final class WifiDiscovery {

    static final int PORT = 8766;
    private static final String REQUEST = "PHONEHUD_DISCOVER_V1";
    private static final String REPLY = "PHONEHUD_CAR_V1";

    static final class Device {
        final String ip;
        final int port;
        final int logPort;
        final String name;

        Device(String ip, int port, int logPort, String name) {
            this.ip = ip;
            this.port = port;
            this.logPort = logPort;
            this.name = name;
        }
    }

    private WifiDiscovery() {
    }

    static String localIp() {
        try {
            String fallback = null;
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface network = interfaces.nextElement();
                if (!network.isUp() || network.isLoopback()) {
                    continue;
                }
                String name = network.getName() == null ? "" : network.getName().toLowerCase();
                for (InterfaceAddress address : network.getInterfaceAddresses()) {
                    InetAddress ip = address.getAddress();
                    if (ip == null || ip.getAddress().length != 4) {
                        continue;
                    }
                    String text = ip.getHostAddress();
                    if (name.startsWith("wlan") || name.startsWith("wifi")
                            || name.startsWith("ap")) {
                        return text;
                    }
                    if (fallback == null) {
                        fallback = text;
                    }
                }
            }
            return fallback;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<Device> scanTcp() {
        List<Device> result = new ArrayList<>();
        String local = localIp();
        if (local == null) {
            return result;
        }
        int dot = local.lastIndexOf('.');
        if (dot < 0) {
            return result;
        }
        String prefix = local.substring(0, dot + 1);
        ExecutorService pool = Executors.newFixedThreadPool(32);
        List<Future<Device>> futures = new ArrayList<>();
        for (int i = 1; i <= 254; i++) {
            final String ip = prefix + i;
            if (ip.equals(local)) {
                continue;
            }
            futures.add(pool.submit(new Callable<Device>() {
                @Override
                public Device call() {
                    Socket socket = new Socket();
                    try {
                        socket.connect(new InetSocketAddress(ip, 8765), 120);
                        return new Device(ip, 8765, 19803, "CarBridge (TCP)");
                    } catch (Throwable ignored) {
                        return null;
                    } finally {
                        try {
                            socket.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }));
        }
        long end = System.currentTimeMillis() + 1400L;
        for (Future<Device> future : futures) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                break;
            }
            try {
                Device device = future.get(Math.min(left, 150L), TimeUnit.MILLISECONDS);
                if (device != null) {
                    result.add(device);
                }
            } catch (Throwable ignored) {
            }
        }
        pool.shutdownNow();
        return result;
    }

    static List<Device> discover(int timeoutMs) {
        Map<String, Device> found = new LinkedHashMap<>();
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
            long end = System.currentTimeMillis() + Math.max(800, timeoutMs);
            long nextSend = 0L;
            byte[] buffer = new byte[1024];

            while (System.currentTimeMillis() < end) {
                long now = System.currentTimeMillis();
                if (now >= nextSend) {
                    nextSend = now + 700L;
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
                    String ip = packet.getAddress().getHostAddress();
                    int port = object.optInt("port", 8765);
                    int logPort = object.optInt("logPort", 19803);
                    String name = object.optString("name", "CarBridge");
                    String key = ip + ":" + port;
                    if (!found.containsKey(key)) {
                        found.put(key, new Device(ip, port, logPort, name));
                    }
                } catch (SocketTimeoutException ignored) {
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
            }
        }
        if (found.isEmpty()) {
            for (Device device : scanTcp()) {
                String key = device.ip + ":" + device.port;
                if (!found.containsKey(key)) {
                    found.put(key, device);
                }
            }
        }
        return new ArrayList<>(found.values());
    }
}
