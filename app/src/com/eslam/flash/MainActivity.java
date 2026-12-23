package com.eslam.flash;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.graphics.Bitmap;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.eslam.flash.core.HttpShare;
import com.eslam.flash.core.Proto;
import com.eslam.flash.core.Qr;
import com.eslam.flash.core.Source;
import com.eslam.flash.core.TransferReceiver;
import com.eslam.flash.core.TransferSender;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity implements P2p.Callback, Lan.Callback {

    private static final int REQ_PERM = 10;
    private static final int REQ_FILES = 11;
    private static final int REQ_PICK = 12;

    private enum State { IDLE, WAIT, SCAN, TRANSFER, DONE, IOS }

    private TextView status;
    private TextView speed;
    private ProgressBar bar;
    private LinearLayout devices;
    private View actions;
    private View devicesLabel;
    private View btnReceive;
    private View btnSend;
    private View btnBack;
    private View btnIphone;
    private Button btnFiles;
    private View devicesScroll;
    private View iosScroll;
    private ImageView qrWifi;
    private ImageView qrUrl;
    private TextView wifiText;
    private TextView urlText;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<TransferSender.Item> pendingItems = new ArrayList<>();
    private final List<File> receivedFiles = new ArrayList<>();
    private final Map<String, String> lanPeers = new LinkedHashMap<>();

    private TransferReceiver receiver;
    private HttpShare http;
    private Hotspot hotspot;
    private boolean offering;
    private final List<File> offered = new ArrayList<>();
    private P2p p2p;
    private Lan lan;

    private State state = State.IDLE;
    private String peerIp;
    private boolean receiving;
    private long startedAt;
    private long lastShownAt;
    private long lastShownBytes;
    private long totalBytes;
    private int pendingAction; // 1 = receive, 2 = send
    private int discoveryTries;
    private final Runnable rediscover = new Runnable() {
        @Override
        public void run() {
            if (state != State.SCAN || p2p == null || discoveryTries >= 12) return;
            discoveryTries++;
            p2p.discover();
            ui.postDelayed(this, 5000);
        }
    };
    private final Runnable regroup = new Runnable() {
        @Override
        public void run() {
            if (state != State.WAIT || p2p == null) return;
            p2p.createGroup();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        edgeToEdge();

        status = findViewById(R.id.status);
        speed = findViewById(R.id.speed);
        bar = findViewById(R.id.bar);
        devices = findViewById(R.id.devices);
        actions = findViewById(R.id.actions);
        devicesLabel = findViewById(R.id.devicesLabel);
        btnReceive = findViewById(R.id.btnReceive);
        btnSend = findViewById(R.id.btnSend);
        btnBack = findViewById(R.id.btnBack);
        findViewById(R.id.btnMenu).setOnClickListener(v ->
                startActivity(new Intent(this, MenuActivity.class)));
        btnIphone = findViewById(R.id.btnIphone);
        btnFiles = findViewById(R.id.btnFiles);
        devicesScroll = findViewById(R.id.devicesScroll);
        iosScroll = findViewById(R.id.iosScroll);
        qrWifi = findViewById(R.id.qrWifi);
        qrUrl = findViewById(R.id.qrUrl);
        wifiText = findViewById(R.id.wifiText);
        urlText = findViewById(R.id.urlText);

        btnReceive.setOnClickListener(v -> {
            if (ensurePerms(1)) startReceive();
        });
        btnSend.setOnClickListener(v -> {
            if (ensurePerms(2)) startSend();
        });
        btnBack.setOnClickListener(v -> reset());
        if (getIntent() != null && "pc".equals(getIntent().getStringExtra("mode"))) {
            btnReceive.post(() -> {
                if (ensurePerms(3)) startIos();
            });
        }
        btnIphone.setOnClickListener(v -> {
            if (ensurePerms(3)) startIos();
        });
        btnFiles.setOnClickListener(v -> {
            if (state == State.IOS) openPicker(true);
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        shutdown();
    }

    @Override
    public void onBackPressed() {
        if (state == State.IDLE) {
            super.onBackPressed();
        } else {
            reset();
        }
    }

    /** targetSdk 35 draws edge to edge: keep the content clear of the status bar and the nav bar. */
    private void edgeToEdge() {
        final View root = findViewById(R.id.root);
        final int baseH = dp(22);
        final int baseTop = dp(34);
        final int baseBottom = dp(22);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int left = baseH;
            int right = baseH;
            int top = baseTop;
            int bottom = baseBottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                left += i.left;
                right += i.right;
                top += i.top;
                bottom += i.bottom;
            } else {
                left += insets.getSystemWindowInsetLeft();
                right += insets.getSystemWindowInsetRight();
                top += insets.getSystemWindowInsetTop();
                bottom += insets.getSystemWindowInsetBottom();
            }
            v.setPadding(left, top, right, bottom);
            return insets;
        });
        try {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 30) {
                getWindow().getDecorView().getWindowInsetsController().setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            } else {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- permissions

    private boolean ensurePerms(int action) {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.NEARBY_WIFI_DEVICES);
            }
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (!need.isEmpty()) {
            pendingAction = action;
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
            return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERM) return;
        boolean granted = true;
        for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) granted = false;
        int action = pendingAction;
        pendingAction = 0;
        if (!granted) {
            setStatus("محتاج الإذن عشان يشتغل");
            return;
        }
        if (action == 1) startReceive();
        else if (action == 2) startSend();
    }

    // ---------------------------------------------------------------- receive

    private boolean wifiReady() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) return true;
        } catch (Exception ignored) {
        }
        setStatus("شغّل الواي فاي");
        status.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Build.VERSION.SDK_INT >= 29
                        ? Settings.Panel.ACTION_WIFI : Settings.ACTION_WIFI_SETTINGS));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            }
        });
        return false;
    }

    private void startReceive() {
        if (!wifiReady()) return;
        status.setOnClickListener(null);
        state = State.WAIT;
        receiving = true;
        peerIp = null;
        receivedFiles.clear();
        render();
        File dir = receiveDir();
        try {
            receiver = new TransferReceiver(Proto.PORT, dir, receiverListener);
            receiver.start();
        } catch (IOException e) {
            setStatus("مش قادر يبدأ الاستقبال");
            state = State.IDLE;
            render();
            return;
        }
        lan = new Lan(deviceName(), receiver.port(), this);
        lan.startAnnounce();
        p2p = new P2p(this, this);
        if (p2p.register()) {
            p2p.createGroup();
            ui.postDelayed(regroup, 7000);
        }
    }

    private final TransferReceiver.Listener receiverListener = new TransferReceiver.Listener() {
        @Override
        public void onListening(int port) {
        }

        @Override
        public void onSession(String senderName, int fileCount, long total) {
            totalBytes = total;
            startedAt = System.currentTimeMillis();
            lastShownAt = startedAt;
            lastShownBytes = 0;
            ui.post(() -> {
                state = State.TRANSFER;
                receiving = true;
                render();
                setStatus("جاري الاستلام");
                keepScreenOn(true);
            });
        }

        @Override
        public void onFileStart(int index, String name, long size) {
        }

        @Override
        public void onProgress(long done, long total) {
            showProgress(done, total);
        }

        @Override
        public void onFileDone(int index, String name, long size, long millis) {
            File f = new File(receiveDir(), name);
            ui.post(() -> receivedFiles.add(f));
        }

        @Override
        public void onComplete(long total, long millis, List<String> names) {
            ui.post(() -> {
                keepScreenOn(false);
                state = State.DONE;
                render();
                setStatus("تم");
                speed.setText(Proto.human(total) + " • " + Proto.speed(total, millis));
                bar.setProgress(1000);
                new Thread(() -> publishToDownloads(new ArrayList<>(receivedFiles))).start();
            });
        }

        @Override
        public void onError(Throwable t) {
            ui.post(() -> {
                keepScreenOn(false);
                state = State.DONE;
                render();
                setStatus("الاتصال اتقطع");
            });
        }
    };

    // ---------------------------------------------------------------- send

    private void startSend() {
        if (!wifiReady()) return;
        status.setOnClickListener(null);
        state = State.SCAN;
        receiving = false;
        peerIp = null;
        lanPeers.clear();
        devices.removeAllViews();
        render();
        lan = new Lan(deviceName(), Proto.PORT, this);
        lan.startListen();
        p2p = new P2p(this, this);
        if (p2p.register()) {
            p2p.discover();
            discoveryTries = 1;
            ui.postDelayed(rediscover, 5000);
        }
    }

    private void addDevice(String name, String ip) {
        if (state != State.SCAN || ip == null || ip.isEmpty()) return;
        if (lanPeers.containsKey(ip)) return;
        lanPeers.put(ip, name);
        Button b = new Button(this);
        b.setText(name);
        b.setTextSize(18);
        b.setAllCaps(false);
        b.setTextColor(0xFF1B3A6B);
        b.setBackgroundResource(R.drawable.bg_item);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        lp.bottomMargin = dp(10);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> pickPeer(ip));
        devices.addView(b);
    }

    private void pickPeer(String ip) {
        if (state != State.SCAN) return;
        peerIp = ip;
        setStatus("بيتصل…");
        openPicker();
    }

    @Override
    public void onPeers(List<P2p.Peer> peers) {
        ui.post(() -> {
            if (state != State.SCAN) return;
            for (P2p.Peer p : peers) {
                if (p2pPeerAddresses.containsKey(p.address)) continue;
                p2pPeerAddresses.put(p.address, p.name);
                addP2pDevice(p);
            }
        });
    }

    private final Map<String, String> p2pPeerAddresses = new LinkedHashMap<>();

    private void addP2pDevice(P2p.Peer peer) {
        Button b = new Button(this);
        b.setText(peer.name);
        b.setTextSize(18);
        b.setAllCaps(false);
        b.setTextColor(0xFF1B3A6B);
        b.setBackgroundResource(R.drawable.bg_item);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        lp.bottomMargin = dp(10);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            if (state != State.SCAN) return;
            setStatus("بيتصل…");
            if (p2p != null) p2p.connect(peer.address);
            ui.postDelayed(() -> {
                if (state == State.SCAN && peerIp == null) {
                    setStatus("بيدور على الأجهزة…");
                    if (p2p != null) p2p.discover();
                }
            }, 20000);
        });
        devices.addView(b);
    }

    @Override
    public void onConnected(String hostIp, boolean isOwner) {
        ui.post(() -> {
            bindP2pNetwork();
            if (state != State.SCAN) return;
            peerIp = hostIp;
            setStatus("بيتصل…");
            openPicker();
        });
    }

    @Override
    public void onP2pUnavailable(String reason) {
        ui.post(() -> {
            if (state == State.SCAN && lanPeers.isEmpty()) {
                setStatus("بيدور على الشبكة…");
            }
        });
    }

    @Override
    public void onLanPeer(String name, String ip) {
        ui.post(() -> addDevice(name, ip));
    }

    @Override
    public void onLanError(String reason) {
    }

    // ---------------------------------------------------------------- iphone mode

    private void startIos() {
        if (!wifiReady()) return;
        status.setOnClickListener(null);
        state = State.IOS;
        receivedFiles.clear();
        render();
        setStatus("بيفتح الشبكة…");
        try {
            http = new HttpShare(8080, receiveDir(), new HttpShare.Listener() {
                public void onUpload(String name, long size) {
                    ui.post(() -> {
                        File f = new File(receiveDir(), name);
                        receivedFiles.add(f);
                        setStatus("وصل: " + name);
                        new Thread(() -> publishToDownloads(java.util.Collections.singletonList(f))).start();
                    });
                }

                public void onError(Throwable t) {
                }
            });
            http.start();
            http.offer(offered);
        } catch (Exception e) {
            setStatus("مش قادر يفتح الصفحة");
            return;
        }
        hotspot = new Hotspot(this, new Hotspot.Callback() {
            public void onHotspot(String ssid, String password) {
                ui.post(() -> {
                    String ip = Hotspot.localAddress();
                    showQr(ssid, password, ip);
                    setStatus("");
                });
            }

            public void onHotspotFailed(String reason) {
                ui.post(() -> {
                    showQr(null, null, Hotspot.localAddress());
                    setStatus(reason);
                });
            }
        });
        hotspot.start();
    }

    /** Draws the two QR codes: the hotspot to join, and the page to open. */
    private void showQr(String ssid, String password, String ip) {
        String url = "http://" + (ip == null ? "192.168.43.1" : ip) + ":8080/";
        if (ssid != null && password != null) {
            String payload = "WIFI:T:WPA;S:" + escapeWifi(ssid) + ";P:" + escapeWifi(password) + ";;";
            qrWifi.setImageBitmap(qrBitmap(payload, 168));
            qrWifi.setVisibility(View.VISIBLE);
            wifiText.setText(ssid + "\n" + password);
            wifiText.setVisibility(View.VISIBLE);
        } else {
            qrWifi.setVisibility(View.GONE);
            wifiText.setVisibility(View.GONE);
        }
        qrUrl.setImageBitmap(qrBitmap(url, 168));
        urlText.setText(url);
    }

    /** The WIFI: payload reserves backslash, semicolon, comma, colon and quote; escape them. */
    private static String escapeWifi(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == ';' || c == ',' || c == ':' || c == '"') sb.append('\\');
            sb.append(c);
        }
        return sb.toString();
    }

    private Bitmap qrBitmap(String payload, int sizeDp) {
        boolean[][] m = Qr.encode(payload);
        int px = Math.max(1, dp(sizeDp) / (m.length + 8));
        int total = (m.length + 8) * px;
        int[] pixels = new int[total * total];
        java.util.Arrays.fill(pixels, 0xFFFFFFFF);
        for (int r = 0; r < m.length; r++) {
            for (int c = 0; c < m.length; c++) {
                if (!m[r][c]) continue;
                int x0 = (c + 4) * px;
                int y0 = (r + 4) * px;
                for (int y = y0; y < y0 + px; y++) {
                    int rowStart = y * total;
                    for (int x = x0; x < x0 + px; x++) {
                        pixels[rowStart + x] = 0xFF000000;
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, total, total, Bitmap.Config.ARGB_8888);
    }

    private void offerPicked(List<Uri> uris) {
        setStatus("بيجهز…");
        new Thread(() -> {
            for (Uri u : uris) {
                try {
                    String name = queryName(u);
                    File dest = new File(getCacheDir(), Proto.sanitize(name));
                    try (InputStream in = getContentResolver().openInputStream(u);
                         OutputStream out = new java.io.FileOutputStream(dest)) {
                        if (in == null) continue;
                        byte[] b = new byte[1 << 20];
                        int n;
                        while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    }
                    offered.add(dest);
                    if (http != null) http.addOffered(dest);
                } catch (Exception ignored) {
                }
            }
            ui.post(() -> {
                if (http != null) http.offer(offered);
                setStatus("");
            });
        }).start();
    }

    private String queryName(Uri uri) {
        String name = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (ni >= 0) name = c.getString(ni);
            }
        } catch (Exception ignored) {
        }
        return name == null ? "file" : name;
    }

    // ---------------------------------------------------------------- picking and sending

    private void openPicker() {
        openPicker(false);
    }

    private void openPicker(boolean offer) {
        offering = offer;
        if (offer) {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_FILES);
        } else {
            startActivityForResult(new Intent(this, PickActivity.class), REQ_PICK);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK) {
            if (resultCode != RESULT_OK || data == null) {
                reset();
                return;
            }
            java.util.ArrayList<String> entries = data.getStringArrayListExtra("items");
            pendingItems.clear();
            if (entries != null) {
                for (String entry : entries) {
                    String[] parts = entry.split("\\|");
                    if (parts.length < 3) continue;
                    String uriOrPath = parts[0];
                    String name = parts[1];
                    long size;
                    try {
                        size = Long.parseLong(parts[2]);
                    } catch (NumberFormatException e) {
                        size = 0;
                    }
                    if (uriOrPath.startsWith("file://")) {
                        File f = new File(uriOrPath.substring(7));
                        pendingItems.add(new TransferSender.Item(name, f));
                    } else {
                        pendingItems.add(new TransferSender.Item(name,
                                new UriSource(Uri.parse(uriOrPath), name, size)));
                    }
                }
            }
            if (pendingItems.isEmpty() || peerIp == null) {
                reset();
                return;
            }
            doSend();
            return;
        }
        if (requestCode != REQ_FILES) return;
        if (offering) {
            offering = false;
            if (resultCode == RESULT_OK && data != null) {
                List<Uri> uris = new ArrayList<>();
                if (data.getClipData() != null) {
                    for (int k = 0; k < data.getClipData().getItemCount(); k++) {
                        uris.add(data.getClipData().getItemAt(k).getUri());
                    }
                } else if (data.getData() != null) {
                    uris.add(data.getData());
                }
                if (!uris.isEmpty()) offerPicked(uris);
            }
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            reset();
            return;
        }
        pendingItems.clear();
        if (data.getClipData() != null) {
            int n = data.getClipData().getItemCount();
            for (int k = 0; k < n; k++) {
                addUri(data.getClipData().getItemAt(k).getUri());
            }
        } else if (data.getData() != null) {
            addUri(data.getData());
        }
        if (pendingItems.isEmpty()) {
            reset();
            return;
        }
        if (peerIp == null) {
            setStatus("مفيش اتصال");
            return;
        }
        doSend();
    }

    private void addUri(Uri uri) {
        try {
            String name = null;
            long size = -1;
            try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    int si = c.getColumnIndex(OpenableColumns.SIZE);
                    if (ni >= 0) name = c.getString(ni);
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                }
            }
            if (name == null) name = "file";
            if (size < 0) size = 0;
            pendingItems.add(new TransferSender.Item(name, new UriSource(uri, name, size)));
        } catch (Exception ignored) {
        }
    }

    private void doSend() {
        state = State.TRANSFER;
        render();
        setStatus("جاري الإرسال");
        keepScreenOn(true);
        startedAt = System.currentTimeMillis();
        lastShownAt = startedAt;
        lastShownBytes = 0;
        final String host = peerIp;
        final List<TransferSender.Item> items = new ArrayList<>(pendingItems);
        new Thread(() -> {
            try {
                TransferSender sender = new TransferSender(host, Proto.PORT, deviceName(), items,
                        new TransferSender.Listener() {
                            public void onConnected(int parallelism) {
                            }

                            public void onProgress(long done, long total) {
                                showProgress(done, total);
                            }

                            public void onFileDone(String name, long size, long millis) {
                            }

                            public void onComplete(long total, long millis) {
                                ui.post(() -> {
                                    keepScreenOn(false);
                                    state = State.DONE;
                                    render();
                                    setStatus("تم الإرسال");
                                    speed.setText(Proto.human(total) + " • " + Proto.speed(total, millis));
                                    bar.setProgress(1000);
                                });
                            }

                            public void onError(Throwable t) {
                                ui.post(() -> fail("الإرسال وقف"));
                            }
                        });
                sender.send();
            } catch (Exception e) {
                ui.post(() -> fail("الإرسال وقف"));
            }
        }).start();
    }

    private final class UriSource implements Source {
        private final Uri uri;
        private final String name;
        private final long size;

        UriSource(Uri uri, String name, long size) {
            this.uri = uri;
            this.name = name;
            this.size = size;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public InputStream open(long offset) throws IOException {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("cannot open " + uri);
            long skipped = 0;
            while (skipped < offset) {
                long s = in.skip(offset - skipped);
                if (s <= 0) {
                    if (in.read() < 0) throw new IOException("unexpected end of " + name);
                    s = 1;
                }
                skipped += s;
            }
            return in;
        }
    }

    // ---------------------------------------------------------------- progress and ui

    private void showProgress(long done, long total) {
        long now = System.currentTimeMillis();
        if (now - lastShownAt < 150 && done < total) return;
        long dt = now - lastShownAt;
        long db = done - lastShownBytes;
        lastShownAt = now;
        lastShownBytes = done;
        double inst = dt > 0 ? (db / 1048576.0) / (dt / 1000.0) : 0;
        int permille = total > 0 ? (int) Math.min(1000, done * 1000 / total) : 0;
        ui.post(() -> {
            bar.setProgress(permille);
            speed.setText(String.format(Locale.US, "%d%% • %.1f MB/s", permille / 10, inst));
        });
    }

    private void render() {
        boolean idle = state == State.IDLE;
        boolean scan = state == State.SCAN;
        boolean transfer = state == State.TRANSFER;
        boolean ios = state == State.IOS;
        iosScroll.setVisibility(ios ? View.VISIBLE : View.GONE);
        btnFiles.setVisibility(ios ? View.VISIBLE : View.GONE);
        actions.setVisibility(idle ? View.VISIBLE : View.GONE);
        devicesLabel.setVisibility(scan ? View.VISIBLE : View.GONE);
        devicesScroll.setVisibility(scan ? View.VISIBLE : View.GONE);
        bar.setVisibility(transfer || state == State.DONE ? View.VISIBLE : View.GONE);
        btnBack.setVisibility(idle ? View.GONE : View.VISIBLE);
        if (idle) {
            setStatus("");
            speed.setText("");
            bar.setProgress(0);
        } else if (state == State.WAIT) {
            setStatus("مستني الاتصال…");
            speed.setText("");
            bar.setProgress(0);
        } else if (scan) {
            setStatus("بيدور على الأجهزة…");
            speed.setText("");
            bar.setProgress(0);
        }
    }

    private void setStatus(String text) {
        status.setText(text);
    }

    private void fail(String text) {
        keepScreenOn(false);
        state = State.DONE;
        render();
        setStatus(text);
    }

    private void reset() {
        shutdown();
        state = State.IDLE;
        receiving = false;
        peerIp = null;
        receivedFiles.clear();
        pendingItems.clear();
        offered.clear();
        lanPeers.clear();
        p2pPeerAddresses.clear();
        devices.removeAllViews();
        keepScreenOn(false);
        render();
    }

    private void shutdown() {
        unbindNetwork();
        ui.removeCallbacks(rediscover);
        ui.removeCallbacks(regroup);
        if (receiver != null) {
            receiver.stop();
            receiver = null;
        }
        if (http != null) {
            http.stop();
            http = null;
        }
        if (hotspot != null) {
            hotspot.stop();
            hotspot = null;
        }
        if (lan != null) {
            lan.stop();
            lan = null;
        }
        if (p2p != null) {
            p2p.close();
            p2p = null;
        }
    }

    private void bindP2pNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            for (Network n : cm.getAllNetworks()) {
                LinkProperties lp = cm.getLinkProperties(n);
                if (lp == null) continue;
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (a instanceof Inet4Address && a.getHostAddress().startsWith("192.168.49.")) {
                        cm.bindProcessToNetwork(n);
                        return;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void unbindNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.bindProcessToNetwork(null);
        } catch (Exception ignored) {
        }
    }

    private void keepScreenOn(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private String deviceName() {
        String saved = getSharedPreferences(MenuActivity.PREFS, MODE_PRIVATE)
                .getString(MenuActivity.KEY_NAME, null);
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        String model = Build.MODEL == null ? "Android" : Build.MODEL.trim();
        return model.isEmpty() ? "Android" : model;
    }

    private File receiveDir() {
        if (Build.VERSION.SDK_INT <= 28) {
            File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Flash");
            if (d.exists() || d.mkdirs()) return d;
        }
        File d = new File(getExternalFilesDir(null), "Flash");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private void publishToDownloads(List<File> files) {
        if (Build.VERSION.SDK_INT < 29) return;
        for (File f : files) {
            if (f == null || !f.exists()) continue;
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, f.getName());
                v.put(MediaStore.Downloads.MIME_TYPE, mimeOf(f.getName()));
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Flash");
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) continue;
                try (InputStream in = new FileInputStream(f);
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) continue;
                    byte[] b = new byte[1 << 20];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            } catch (Exception ignored) {
            }
        }
    }

    private String mimeOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            String ext = name.substring(dot + 1).toLowerCase(Locale.US);
            String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (m != null) return m;
        }
        return "application/octet-stream";
    }
}
