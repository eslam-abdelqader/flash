package com.eslam.flash;

import android.content.Context;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Local-only hotspot: the iPhone joins it, then opens the phone's address in Safari. */
public final class Hotspot {

    public interface Callback {
        void onHotspot(String ssid, String password);

        void onHotspotFailed(String reason);
    }

    private final Context ctx;
    private final Callback cb;
    private WifiManager.LocalOnlyHotspotReservation reservation;

    public Hotspot(Context ctx, Callback cb) {
        this.ctx = ctx.getApplicationContext();
        this.cb = cb;
    }

    @SuppressWarnings("deprecation")
    public void start() {
        WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
        if (wm == null) {
            cb.onHotspotFailed("الواي فاي مش متاح");
            return;
        }
        WifiManager.LocalOnlyHotspotCallback callback = new WifiManager.LocalOnlyHotspotCallback() {
            @Override
            public void onStarted(WifiManager.LocalOnlyHotspotReservation r) {
                reservation = r;
                String ssid = null;
                String pass = null;
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        ssid = r.getSoftApConfiguration().getSsid();
                        pass = r.getSoftApConfiguration().getPassphrase();
                    } else {
                        WifiConfiguration cfg = r.getWifiConfiguration();
                        if (cfg != null) {
                            ssid = cfg.SSID;
                            pass = cfg.preSharedKey;
                        }
                    }
                } catch (Exception ignored) {
                }
                cb.onHotspot(unquote(ssid), unquote(pass));
            }

            @Override
            public void onStopped() {
            }

            @Override
            public void onFailed(int reason) {
                cb.onHotspotFailed(reasonText(reason));
            }
        };
        try {
            wm.startLocalOnlyHotspot(callback, new Handler(Looper.getMainLooper()));
        } catch (SecurityException e) {
            cb.onHotspotFailed("محتاج إذن الأجهزة القريبة");
        } catch (Exception e) {
            cb.onHotspotFailed("الشبكة مش اتعملت");
        }
    }

    public void stop() {
        if (reservation != null) {
            try {
                reservation.close();
            } catch (Exception ignored) {
            }
            reservation = null;
        }
    }

    private static String unquote(String s) {
        if (s == null) return null;
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length() - 1);
        return s;
    }

    private static String reasonText(int reason) {
        switch (reason) {
            case WifiManager.LocalOnlyHotspotCallback.ERROR_NO_CHANNEL:
                return "الواي فاي مشغول";
            case WifiManager.LocalOnlyHotspotCallback.ERROR_INCOMPATIBLE_MODE:
                return "اقفل الهوت سبوت الأول";
            case WifiManager.LocalOnlyHotspotCallback.ERROR_TETHERING_DISALLOWED:
                return "الهوت سبوت ممنوع على الجهاز";
            default:
                return "الشبكة مش اتعملت";
        }
    }

    /** Best local IPv4 for the iPhone to type: the hotspot interface if there is one. */
    public static String localAddress() {
        List<String> others = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String host = a.getHostAddress();
                    if (host.startsWith("127.")) continue;
                    boolean ap = name.startsWith("ap") || name.contains("softap") || name.startsWith("swlan")
                            || name.equals("wlan1") || name.equals("wlan2");
                    if (ap) return host;
                    others.add(host);
                }
            }
        } catch (Exception ignored) {
        }
        for (String h : others) {
            if (h.startsWith("192.168.43.")) return h;
        }
        for (String h : others) {
            if (h.startsWith("192.168.49.")) return h;
        }
        return others.isEmpty() ? null : others.get(0);
    }
}
