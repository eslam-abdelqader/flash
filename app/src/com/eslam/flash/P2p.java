package com.eslam.flash;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.NetworkInfo;
import android.net.wifi.WpsInfo;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pDevice;
import android.net.wifi.p2p.WifiP2pDeviceList;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;

/** Wi-Fi Direct: the receiver opens a group, the sender joins it. No router, no password. */
public final class P2p {

    public interface Callback {
        void onPeers(List<Peer> peers);

        void onConnected(String hostIp, boolean isOwner);

        void onP2pUnavailable(String reason);
    }

    public static final class Peer {
        public final String name;
        public final String address;

        public Peer(String name, String address) {
            this.name = name;
            this.address = address;
        }
    }

    private final Activity activity;
    private final Callback cb;
    private WifiP2pManager manager;
    private WifiP2pManager.Channel channel;
    private BroadcastReceiver rx;
    private boolean registered;
    private boolean groupCreated;

    public P2p(Activity a, Callback cb) {
        this.activity = a;
        this.cb = cb;
    }

    public boolean register() {
        manager = (WifiP2pManager) activity.getSystemService(Context.WIFI_P2P_SERVICE);
        if (manager == null) {
            cb.onP2pUnavailable("الجهاز مش بيدعم واي فاي مباشر");
            return false;
        }
        channel = manager.initialize(activity, Looper.getMainLooper(),
                () -> cb.onP2pUnavailable("الواي فاي مباشر فصل"));
        if (channel == null) {
            cb.onP2pUnavailable("الواي فاي مباشر مش متاح");
            return false;
        }
        rx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION.equals(action)) {
                    try {
                        manager.requestPeers(channel, peers -> cb.onPeers(toList(peers)));
                    } catch (SecurityException e) {
                        cb.onP2pUnavailable("محتاج إذن الأجهزة القريبة");
                    }
                } else if (WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION.equals(action)) {
                    NetworkInfo ni = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO);
                    if (ni == null || !ni.isConnected()) return;
                    try {
                        manager.requestConnectionInfo(channel, info -> {
                            if (info != null && info.groupFormed && info.groupOwnerAddress != null) {
                                cb.onConnected(info.groupOwnerAddress.getHostAddress(), info.isGroupOwner);
                            }
                        });
                    } catch (SecurityException ignored) {
                    }
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION);
        f.addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION);
        f.addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION);
        f.addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION);
        if (Build.VERSION.SDK_INT >= 33) {
            activity.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            activity.registerReceiver(rx, f);
        }
        registered = true;
        return true;
    }

    public void discover() {
        if (manager == null) return;
        try {
            manager.discoverPeers(channel, new WifiP2pManager.ActionListener() {
                public void onSuccess() {
                }

                public void onFailure(int reason) {
                    cb.onP2pUnavailable(reasonText(reason));
                }
            });
        } catch (SecurityException e) {
            cb.onP2pUnavailable("محتاج إذن الأجهزة القريبة");
        }
    }

    public void createGroup() {
        if (manager == null) return;
        try {
            manager.createGroup(channel, new WifiP2pManager.ActionListener() {
                public void onSuccess() {
                    groupCreated = true;
                }

                public void onFailure(int reason) {
                    cb.onP2pUnavailable(reasonText(reason));
                }
            });
        } catch (SecurityException e) {
            cb.onP2pUnavailable("محتاج إذن الأجهزة القريبة");
        }
    }

    public void connect(String address) {
        if (manager == null) return;
        WifiP2pConfig config = new WifiP2pConfig();
        config.deviceAddress = address;
        config.wps.setup = WpsInfo.PBC;
        config.groupOwnerIntent = 0;
        try {
            manager.connect(channel, config, new WifiP2pManager.ActionListener() {
                public void onSuccess() {
                }

                public void onFailure(int reason) {
                    cb.onP2pUnavailable(reasonText(reason));
                }
            });
        } catch (SecurityException e) {
            cb.onP2pUnavailable("محتاج إذن الأجهزة القريبة");
        }
    }

    public void close() {
        if (manager != null && channel != null) {
            try {
                manager.stopPeerDiscovery(channel, null);
                if (groupCreated) manager.removeGroup(channel, null);
            } catch (Exception ignored) {
            }
        }
        if (registered && rx != null) {
            try {
                activity.unregisterReceiver(rx);
            } catch (Exception ignored) {
            }
            registered = false;
        }
    }

    private static List<Peer> toList(WifiP2pDeviceList list) {
        List<Peer> out = new ArrayList<>();
        if (list == null) return out;
        for (WifiP2pDevice d : list.getDeviceList()) {
            String name = d.deviceName == null || d.deviceName.trim().isEmpty() ? "جهاز" : d.deviceName.trim();
            out.add(new Peer(name, d.deviceAddress));
        }
        return out;
    }

    private static String reasonText(int reason) {
        switch (reason) {
            case WifiP2pManager.P2P_UNSUPPORTED:
                return "الجهاز مش بيدعم واي فاي مباشر";
            case WifiP2pManager.BUSY:
                return "الواي فاي مشغول";
            case WifiP2pManager.ERROR:
                return "حصلت مشكلة في الواي فاي مباشر";
            default:
                return "الواي فاي مباشر مش متاح";
        }
    }
}
