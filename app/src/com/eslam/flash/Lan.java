package com.eslam.flash;

import com.eslam.flash.core.Proto;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Same-network discovery over UDP broadcast. Works on a normal Wi-Fi router, a phone hotspot,
 * or the Wi-Fi Direct link, and needs no internet.
 */
public final class Lan {

    public interface Callback {
        void onLanPeer(String name, String ip);

        void onLanError(String reason);
    }

    private static final String TAG = "NQ";

    private final String name;
    private final int port;
    private final Callback cb;

    private volatile boolean running;
    private Thread announceThread;
    private Thread listenThread;
    private DatagramSocket listenSocket;

    public Lan(String name, int port, Callback cb) {
        this.name = name;
        this.port = port;
        this.cb = cb;
    }

    /** Receiver side: tell everyone on the network that we are here. */
    public void startAnnounce() {
        running = true;
        announceThread = new Thread(() -> {
            DatagramSocket s = null;
            try {
                s = new DatagramSocket();
                s.setBroadcast(true);
                byte[] msg = (TAG + "|" + name + "|" + port).getBytes(StandardCharsets.UTF_8);
                while (running) {
                    for (InetAddress a : broadcastAddresses()) {
                        try {
                            s.send(new DatagramPacket(msg, msg.length, a, Proto.UDP_PORT));
                        } catch (Exception ignored) {
                        }
                    }
                    Thread.sleep(1000);
                }
            } catch (Exception e) {
                if (running && cb != null) cb.onLanError("البث على الشبكة مش شغال");
            } finally {
                if (s != null) s.close();
            }
        }, "nq-announce");
        announceThread.start();
    }

    /** Sender side: collect announcements. */
    public void startListen() {
        running = true;
        listenThread = new Thread(() -> {
            try {
                listenSocket = new DatagramSocket(null);
                listenSocket.setReuseAddress(true);
                listenSocket.setBroadcast(true);
                listenSocket.bind(new java.net.InetSocketAddress(Proto.UDP_PORT));
                byte[] buf = new byte[256];
                Set<String> seen = new HashSet<>();
                while (running) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    listenSocket.receive(p);
                    String text = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                    String[] parts = text.split("\\|");
                    if (parts.length < 3 || !TAG.equals(parts[0])) continue;
                    String ip = p.getAddress().getHostAddress();
                    String key = ip + ":" + parts[1];
                    if (seen.add(key) && cb != null) {
                        cb.onLanPeer(parts[1], ip);
                    }
                }
            } catch (Exception e) {
                if (running && cb != null) cb.onLanError("البحث على الشبكة مش شغال");
            }
        }, "nq-listen");
        listenThread.start();
    }

    public void stop() {
        running = false;
        if (listenSocket != null) listenSocket.close();
        if (announceThread != null) announceThread.interrupt();
        if (listenThread != null) listenThread.interrupt();
    }

    private static List<InetAddress> broadcastAddresses() {
        List<InetAddress> out = new ArrayList<>();
        try {
            out.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress b = ia.getBroadcast();
                    if (b != null) out.add(b);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
