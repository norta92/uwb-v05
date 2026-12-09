package org.uwb.radio;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.usb.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class MainActivity extends Activity {
    private static final String PERMISSION = "org.uwb.radio.USB_PERMISSION";

    private static final int BG_DARK = Color.rgb(15, 18, 25);
    private static final int BG_CARD = Color.rgb(24, 30, 42);
    private static final int BG_INPUT = Color.rgb(34, 42, 58);
    private static final int TEXT_MAIN = Color.rgb(235, 240, 248);
    private static final int TEXT_DIM = Color.rgb(150, 165, 185);
    private static final int ACCENT_GREEN = Color.rgb(46, 204, 113);
    private static final int ACCENT_BLUE = Color.rgb(52, 152, 219);
    private static final int ACCENT_RED = Color.rgb(231, 76, 60);
    private static final int ACCENT_AMBER = Color.rgb(241, 196, 15);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private UsbManager usb;
    private WifiManager wifi;

    private TextView badgeStatus, inventory, statsBar, apListView, frameListView, output;
    private Spinner selector, channelSpinner;
    private Button primary, tabAps, tabFrames, tabConsole;
    private Switch reconnect, autoHop;
    private ScrollView scrollAps, scrollFrames, scrollConsole;

    private boolean armed, busy, active, requesting, scanPending;
    private final UsbRetryPolicy usbRetry = new UsbRetryPolicy();
    private int lastId = -1, pendingId = -1, hopTick = 0, activeTab = 0;
    private final AtomicBoolean monitorRunning = new AtomicBoolean(false);
    private final AtomicInteger targetChannel = new AtomicInteger(1);
    private final AtomicLong frameCount = new AtomicLong(0);

    private static final class ApRecord {
        String ssid;
        String bssid;
        int channel;
        int rssi;
        long hits;
        String source;
    }

    private final Map<String, ApRecord> seenAps = new ConcurrentHashMap<>();
    private final Deque<String> recentFrames = new ConcurrentLinkedDeque<>();
    private File lastPcapFile;

    private final Runnable scanTimeout = () -> {
        if (scanPending) {
            scanPending = false;
            log("WARN scan timeout; showing cached results");
            displayScan(false);
        }
    };

    private final Runnable poll = new Runnable() {
        public void run() {
            if (!active) return;
            refresh();
            if (monitorRunning.get() && autoHop.isChecked()) {
                if (++hopTick >= 2) {
                    hopTick = 0;
                    int next = (targetChannel.get() % 13) + 1;
                    targetChannel.set(next);
                    channelSpinner.setSelection(next - 1);
                }
            }
            updateUiStats();
            handler.postDelayed(this, 1000);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            if (PERMISSION.equals(i.getAction())) {
                requesting = false;
                UsbDevice d = find();
                if (armed && d != null && d.getDeviceId() == pendingId && usb.hasPermission(d)) {
                    usbRetry.reset();
                    log("PASS USB permission verified by UsbManager");
                    start(d);
                } else {
                    log("BLOCKED USB permission: no grant for requested device; detached or denied");
                    usbRetry.defer(android.os.SystemClock.elapsedRealtime());
                    armed = false;
                    setPrimaryState(false);
                    setBadge("PERMISO DENEGADO", ACCENT_RED);
                }
                pendingId = -1;
            } else {
                if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(i.getAction())) {
                    requesting = false;
                    pendingId = -1;
                    monitorRunning.set(false);
                }
                log("USB topology changed");
                refresh();
            }
        }
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        usb = getSystemService(UsbManager.class);
        wifi = getApplicationContext().getSystemService(WifiManager.class);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DARK);
        root.setPadding(24, 36, 24, 24);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Universal WiFi Bridge");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT_MAIN);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));

        badgeStatus = new TextView(this);
        badgeStatus.setTextSize(11);
        badgeStatus.setTypeface(Typeface.DEFAULT_BOLD);
        badgeStatus.setPadding(18, 8, 18, 8);
        setBadge("LISTO", ACCENT_BLUE);
        header.addView(badgeStatus);
        root.addView(header);

        // Hardware & Mode Card
        LinearLayout hwCard = card();
        inventory = new TextView(this);
        inventory.setTextSize(13);
        inventory.setTextColor(TEXT_DIM);
        hwCard.addView(inventory);

        selector = new Spinner(this);
        selector.setBackground(roundBox(BG_INPUT, 12));
        selector.setAdapter(styledAdapter(new String[]{
                "Atheros AR9271 / USB (Modo Monitor)",
                "Wi-Fi Interno / Android (Escaneo)"
        }));
        hwCard.addView(selector, marginTop(10));
        root.addView(hwCard, marginTop(12));

        // Monitor Controls Card
        LinearLayout ctrlCard = card();
        LinearLayout chRow = new LinearLayout(this);
        chRow.setOrientation(LinearLayout.HORIZONTAL);
        chRow.setGravity(Gravity.CENTER_VERTICAL);

        String[] channels = new String[13];
        for (int i = 0; i < 13; i++) channels[i] = "CH " + (i + 1) + " · " + (2412 + i * 5) + " MHz";
        channelSpinner = new Spinner(this);
        channelSpinner.setBackground(roundBox(BG_INPUT, 12));
        channelSpinner.setAdapter(styledAdapter(channels));
        channelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                targetChannel.set(pos + 1);
                updateUiStats();
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        chRow.addView(channelSpinner, new LinearLayout.LayoutParams(0, -2, 1));

        autoHop = new Switch(this);
        autoHop.setText("Auto-Hop");
        autoHop.setTextColor(TEXT_MAIN);
        autoHop.setPadding(16, 0, 0, 0);
        chRow.addView(autoHop);
        ctrlCard.addView(chRow);

        reconnect = new Switch(this);
        reconnect.setText("Reconexión automática USB");
        reconnect.setTextColor(TEXT_DIM);
        reconnect.setChecked(true);
        ctrlCard.addView(reconnect, marginTop(8));

        primary = new Button(this);
        primary.setTextColor(Color.WHITE);
        primary.setTypeface(Typeface.DEFAULT_BOLD);
        setPrimaryState(false);
        primary.setOnClickListener(v -> onPrimaryClick());
        ctrlCard.addView(primary, marginTop(10));

        statsBar = new TextView(this);
        statsBar.setTextSize(12);
        statsBar.setTextColor(ACCENT_GREEN);
        statsBar.setTypeface(Typeface.MONOSPACE);
        statsBar.setText("CH 1 | Tramas: 0 | APs: 0 | PCAP: 0 KB");
        ctrlCard.addView(statsBar, marginTop(8));
        root.addView(ctrlCard, marginTop(10));

        // Quick Actions Row
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(miniBtn("Scan Android", ACCENT_BLUE, this::scan), weightParam());
        actions.addView(miniBtn("Diag USB", Color.rgb(60, 75, 98), () -> {
            selectTab(2);
            describeInterfaces();
            worker.execute(() -> log(NativeDiagnostics.probe()));
        }), weightParam());
        actions.addView(miniBtn("Compartir", Color.rgb(60, 75, 98), this::shareLog), weightParam());
        actions.addView(miniBtn("Limpiar", Color.rgb(60, 75, 98), () -> {
            output.setText("");
            seenAps.clear();
            recentFrames.clear();
            updateUiStats();
        }), weightParam());
        root.addView(actions, marginTop(10));

        // Tabs
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabAps = miniBtn("APs (0)", ACCENT_BLUE, () -> selectTab(0));
        tabFrames = miniBtn("Tramas (0)", BG_CARD, () -> selectTab(1));
        tabConsole = miniBtn("Consola", BG_CARD, () -> selectTab(2));
        tabs.addView(tabAps, weightParam());
        tabs.addView(tabFrames, weightParam());
        tabs.addView(tabConsole, weightParam());
        root.addView(tabs, marginTop(10));

        // Tab content container
        FrameLayout content = new FrameLayout(this);
        content.setBackground(roundBox(BG_CARD, 14));
        content.setPadding(16, 14, 16, 14);

        apListView = monoView(TEXT_MAIN);
        apListView.setText("Sin APs detectados todavía.\nIniciá el monitor AR9271 o usá Scan Android.");
        scrollAps = new ScrollView(this);
        scrollAps.addView(apListView);
        content.addView(scrollAps);

        frameListView = monoView(Color.rgb(175, 220, 255));
        frameListView.setText("Esperando tramas 802.11 en Bulk IN 0x82...");
        scrollFrames = new ScrollView(this);
        scrollFrames.addView(frameListView);
        scrollFrames.setVisibility(View.GONE);
        content.addView(scrollFrames);

        output = monoView(Color.rgb(140, 230, 190));
        scrollConsole = new ScrollView(this);
        scrollConsole.addView(output);
        scrollConsole.setVisibility(View.GONE);
        content.addView(scrollConsole);

        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        registerReceiver(receiver, new IntentFilter(PERMISSION), Context.RECEIVER_NOT_EXPORTED);
        IntentFilter topology = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        topology.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(receiver, topology, Context.RECEIVER_NOT_EXPORTED);
        registerReceiver(scanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), Context.RECEIVER_EXPORTED);
        try {
            log("Android " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName + " — AR9271 Monitor");
        } catch (PackageManager.NameNotFoundException e) {
            log("Version unavailable");
        }
    }

    private void onPrimaryClick() {
        if (monitorRunning.get()) {
            monitorRunning.set(false);
            armed = false;
            setBadge("DETENIENDO...", ACCENT_AMBER);
            return;
        }
        if (busy || requesting) {
            log("WAIT operación en curso");
            return;
        }
        if (selector.getSelectedItemPosition() == 1) {
            setBadge("ESCANEO ANDROID", ACCENT_BLUE);
            describeInterfaces();
            worker.execute(() -> log(NativeDiagnostics.probe()));
            scan();
        } else {
            armed = true;
            setPrimaryState(true);
            setBadge("INICIANDO AR9271...", ACCENT_AMBER);
            UsbDevice d = find();
            if (d == null) {
                setBadge("CONECTÁ LA TP-LINK", ACCENT_RED);
                log("WAIT conecte AR9271");
            } else {
                authorize(d);
            }
        }
    }

    private void selectTab(int idx) {
        activeTab = idx;
        scrollAps.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        scrollFrames.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        scrollConsole.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        tabAps.setBackground(roundBox(idx == 0 ? ACCENT_BLUE : BG_CARD, 10));
        tabFrames.setBackground(roundBox(idx == 1 ? ACCENT_BLUE : BG_CARD, 10));
        tabConsole.setBackground(roundBox(idx == 2 ? ACCENT_BLUE : BG_CARD, 10));
    }

    private void setPrimaryState(boolean running) {
        primary.setText(running ? "■ DETENER MONITOR" : "▶ INICIAR MONITOR");
        primary.setBackground(roundBox(running ? ACCENT_RED : ACCENT_GREEN, 14));
    }

    private void setBadge(String text, int color) {
        badgeStatus.setText(text);
        badgeStatus.setTextColor(Color.WHITE);
        badgeStatus.setBackground(roundBox(color, 18));
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(roundBox(BG_CARD, 14));
        l.setPadding(20, 16, 20, 16);
        return l;
    }

    private Button miniBtn(String text, int bg, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11);
        b.setTextColor(Color.WHITE);
        b.setBackground(roundBox(bg, 10));
        b.setPadding(8, 6, 8, 6);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private TextView monoView(int color) {
        TextView tv = new TextView(this);
        tv.setTextSize(12);
        tv.setTextIsSelectable(true);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.MONOSPACE);
        return tv;
    }

    private ArrayAdapter<String> styledAdapter(String[] items) {
        return new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items) {
            @Override public View getView(int pos, View cv, android.view.ViewGroup parent) {
                TextView tv = (TextView) super.getView(pos, cv, parent);
                tv.setTextColor(TEXT_MAIN);
                tv.setTextSize(13);
                return tv;
            }
        };
    }

    private static GradientDrawable roundBox(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    private static LinearLayout.LayoutParams marginTop(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = top;
        return p;
    }

    private static LinearLayout.LayoutParams weightParam() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.leftMargin = 4;
        p.rightMargin = 4;
        return p;
    }

    private void shareLog() {
        Intent share = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, output.getText().toString());
        startActivity(Intent.createChooser(share, "Exportar diagnóstico"));
    }

    private void updateUiStats() {
        long pcapKb = (lastPcapFile != null && lastPcapFile.exists()) ? (lastPcapFile.length() / 1024) : 0;
        statsBar.setText("CH " + targetChannel.get() + " | Tramas: " + frameCount.get()
                + " | APs: " + seenAps.size() + " | PCAP: " + pcapKb + " KB");
        tabAps.setText("APs (" + seenAps.size() + ")");
        tabFrames.setText("Tramas (" + frameCount.get() + ")");

        if (!seenAps.isEmpty() && activeTab == 0) {
            StringBuilder sb = new StringBuilder();
            List<ApRecord> list = new ArrayList<>(seenAps.values());
            list.sort((a, b) -> Integer.compare(b.rssi, a.rssi));
            for (ApRecord ap : list) {
                sb.append(String.format(Locale.ROOT, "[%s] %-18s %s CH%-2d %4ddBm (%d)\n",
                        ap.source, ap.ssid.length() > 18 ? ap.ssid.substring(0, 18) : ap.ssid,
                        ap.bssid, ap.channel > 0 ? ap.channel : 0, ap.rssi, ap.hits));
            }
            apListView.setText(sb.toString());
        }
        if (!recentFrames.isEmpty() && activeTab == 1) {
            StringBuilder sb = new StringBuilder();
            for (String f : recentFrames) sb.append(f).append("\n");
            frameListView.setText(sb.toString());
        }
    }

    private void log(String message) {
        runOnUiThread(() -> {
            String line = Instant.now() + " " + message + "\n";
            output.append(line);
            if (output.length() > 40000) {
                output.setText(output.getText().subSequence(output.length() - 30000, output.length()));
            }
            try (FileOutputStream f = openFileOutput("uwb.log", MODE_APPEND)) {
                f.write(line.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (IOException e) {
                android.util.Log.e("UWB", "log write failed", e);
            }
        });
    }

    private UsbDevice find() {
        if (usb == null) return null;
        for (UsbDevice d : usb.getDeviceList().values()) if (Ar9271.matches(d)) return d;
        return null;
    }

    private void refresh() {
        UsbDevice d = find();
        int id = d == null ? -1 : d.getDeviceId();
        inventory.setText("Wi-Fi interno: " + (wifi != null ? "API presente" : "no disponible")
                + "   |   AR9271 USB: " + (d == null ? "desconectado" : d.getDeviceName() + " (0CF3:9271)"));
        if (id != lastId) {
            lastId = id;
            usbRetry.reset();
            log(d == null ? "USB desconectado" : "USB detectado " + d.getDeviceName());
            if (d == null && !monitorRunning.get()) setBadge("DESCONECTADO", ACCENT_RED);
            else if (d != null && !monitorRunning.get()) setBadge("USB LISTO", ACCENT_BLUE);
            if (d != null && armed && reconnect.isChecked() && !busy) authorize(d);
        }
    }

    private void authorize(UsbDevice d) {
        if (busy || requesting) return;
        if (!usbRetry.allowed(android.os.SystemClock.elapsedRealtime())) {
            log("WAIT USB permission retry cooldown");
            return;
        }
        if (usb.hasPermission(d)) {
            start(d);
            return;
        }
        requesting = true;
        pendingId = d.getDeviceId();
        try {
            usb.requestPermission(d, PendingIntent.getBroadcast(this, 0,
                    new Intent(PERMISSION).setPackage(getPackageName()), PendingIntent.FLAG_IMMUTABLE));
            log("WAIT autorización USB");
        } catch (RuntimeException e) {
            requesting = false;
            usbRetry.defer(android.os.SystemClock.elapsedRealtime());
            log("ERROR permission: " + e);
        }
    }

    private void start(UsbDevice d) {
        if (busy) return;
        busy = true;
        monitorRunning.set(true);
        frameCount.set(0);
        recentFrames.clear();
        int initialCh = channelSpinner.getSelectedItemPosition() + 1;
        targetChannel.set(initialCh);

        runOnUiThread(() -> {
            setPrimaryState(true);
            setBadge("INICIALIZANDO USB/RF", ACCENT_BLUE);
        });

        worker.execute(() -> {
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            lastPcapFile = new File(dir, "uwb-" + System.currentTimeMillis() + ".pcap");
            log("PCAP output=" + lastPcapFile.getAbsolutePath());

            try (InputStream in = getAssets().open("htc_9271-1.4.0.fw");
                 PcapWriter pcap = new PcapWriter(new FileOutputStream(lastPcapFile))) {
                byte[] fw = in.readAllBytes();
                Ar9271.runMonitor(usb, d, fw, initialCh, monitorRunning, targetChannel, pcap, (data, offset, length, rssi, st) -> {
                    long count = frameCount.incrementAndGet();
                    Dot11Parser.Info info = Dot11Parser.parse(data, offset, length);
                    String label = info != null ? info.label : "RAW";
                    String bssid = (info != null && !info.bssid.isEmpty()) ? info.bssid : "--:--:--:--:--:--";
                    recentFrames.addFirst(String.format(Locale.ROOT, "#%-5d %-9s %s len=%-4d rssi=%d", count, label, bssid, length, rssi));
                    while (recentFrames.size() > 60) recentFrames.removeLast();

                    if (info != null && info.ssid != null && !info.bssid.isEmpty()) {
                        ApRecord rec = seenAps.computeIfAbsent(info.bssid, k -> new ApRecord());
                        rec.ssid = info.ssid;
                        rec.bssid = info.bssid;
                        rec.channel = info.dsChannel > 0 ? info.dsChannel : targetChannel.get();
                        rec.rssi = rssi;
                        rec.hits++;
                        rec.source = "AR9271";
                        if (rec.hits == 1) {
                            log("RX " + info.label + " BSSID=" + info.bssid + " SSID=\"" + info.ssid + "\" ch=" + rec.channel + " rssi=" + rssi);
                        }
                    }
                }, this::log);
                runOnUiThread(() -> setBadge("DETENIDO · " + frameCount.get() + " tramas", ACCENT_BLUE));
            } catch (Exception e) {
                log("ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
                runOnUiThread(() -> setBadge("ERROR · VER CONSOLA", ACCENT_RED));
            } finally {
                monitorRunning.set(false);
                armed = false;
                busy = false;
                runOnUiThread(() -> setPrimaryState(false));
            }
        });
    }

    private final BroadcastReceiver scanReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            boolean updated = i.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false);
            if (scanPending) {
                scanPending = false;
                handler.removeCallbacks(scanTimeout);
                displayScan(updated);
            }
        }
    };

    private long lastInventoryLogMs = -10000L;

    private void describeInterfaces() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastInventoryLogMs < 3000L) return;
        lastInventoryLogMs = now;
        log("DEVICE model=" + Build.MODEL + " board=" + Build.BOARD + " hardware=" + Build.HARDWARE + " sdk=" + Build.VERSION.SDK_INT + " kernel=" + System.getProperty("os.version"));
        log("PERMISSION fine_location=" + (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED));
        var location = getSystemService(android.location.LocationManager.class);
        log("LOCATION enabled=" + (location != null && location.isLocationEnabled()));
        if (wifi != null) log("WIFI enabled=" + wifi.isWifiEnabled() + " state=" + wifi.getWifiState() + " 5GHz=" + wifi.is5GHzBandSupported() + " 6GHz=" + wifi.is6GHzBandSupported());
        try {
            var interfaces = java.net.NetworkInterface.getNetworkInterfaces();
            if (interfaces != null) while (interfaces.hasMoreElements()) {
                var n = interfaces.nextElement();
                log("NET name=" + n.getName() + " display=" + n.getDisplayName() + " index=" + n.getIndex() + " up=" + n.isUp() + " mtu=" + n.getMTU() + " virtual=" + n.isVirtual());
            }
        } catch (Exception e) {
            log("NET inventory error: " + e);
        }
        if (usb != null) for (UsbDevice d : usb.getDeviceList().values()) {
            log(String.format(Locale.ROOT, "USB %s VID=%04X PID=%04X product=%s manufacturer=%s version=%s permission=%s",
                    d.getDeviceName(), d.getVendorId(), d.getProductId(), d.getProductName(), d.getManufacturerName(), d.getVersion(), usb.hasPermission(d)));
            for (int j = 0; j < d.getInterfaceCount(); j++) {
                UsbInterface f = d.getInterface(j);
                log("USB interface=" + f.getId() + " alternate=" + f.getAlternateSetting() + " class=" + f.getInterfaceClass() + " subclass=" + f.getInterfaceSubclass() + " protocol=" + f.getInterfaceProtocol());
                for (int k = 0; k < f.getEndpointCount(); k++) {
                    UsbEndpoint e = f.getEndpoint(k);
                    log(String.format(Locale.ROOT, "USB endpoint=0x%02X type=%d direction=%d maxPacket=%d interval=%d",
                            e.getAddress(), e.getType(), e.getDirection(), e.getMaxPacketSize(), e.getInterval()));
                }
            }
        }
    }

    private boolean requestScanPermission() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) return true;
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
        log("WAIT permiso de ubicación precisa necesario para escaneo Wi-Fi");
        return false;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1) {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                log("PASS ubicación precisa");
                scan();
            } else {
                log("BLOCKED ubicación precisa denegada; revisar permisos de aplicación");
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void scan() {
        if (scanPending) {
            log("WAIT escaneo en curso");
            return;
        }
        if (!requestScanPermission()) return;
        var location = getSystemService(android.location.LocationManager.class);
        if (location == null || !location.isLocationEnabled()) {
            log("BLOCKED ubicación del sistema desactivada");
            startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            return;
        }
        if (wifi == null || !wifi.isWifiEnabled()) {
            log("BLOCKED Wi-Fi desactivado o API ausente");
            startActivity(new Intent(android.provider.Settings.Panel.ACTION_WIFI));
            return;
        }
        try {
            scanPending = wifi.startScan();
            log("Android startScan accepted=" + scanPending + " (platform scan, not monitor)");
            if (scanPending) handler.postDelayed(scanTimeout, 20000);
            else {
                log("WARN scan rejected: throttling or platform restriction possible");
                displayScan(false);
            }
        } catch (SecurityException e) {
            log("BLOCKED scan permission: " + e);
        }
    }

    private void displayScan(boolean fresh) {
        try {
            var results = wifi.getScanResults();
            log("Android AP results=" + results.size() + " fresh=" + fresh + "; not monitor capture");
            for (var r : results) {
                String ssid = cleanSsid(String.valueOf(r.getWifiSsid()));
                ApRecord rec = seenAps.computeIfAbsent(r.BSSID, k -> new ApRecord());
                rec.ssid = ssid;
                rec.bssid = r.BSSID;
                rec.channel = freqToChannel(r.frequency);
                rec.rssi = r.level;
                rec.hits++;
                rec.source = "Android";
                output.append(ssid + " | " + r.BSSID + " | " + r.frequency + " MHz | " + r.level + " dBm\n");
            }
            updateUiStats();
            if (results.isEmpty()) log("WARN empty scan; check Wi-Fi, location, permissions and scan throttling");
        } catch (Exception e) {
            log("ERROR scan results: " + e);
        }
    }

    private static int freqToChannel(int freq) {
        if (freq == 2484) return 14;
        if (freq >= 2412 && freq <= 2472) return (freq - 2407) / 5;
        if (freq >= 5180 && freq <= 5825) return (freq - 5000) / 5;
        return 0;
    }

    private static String cleanSsid(String value) {
        String clean = value.replace("\u0000", "").replace("\"", "").trim();
        return clean.isEmpty() || clean.equals("null") ? "<SSID oculto>" : clean;
    }

    @Override
    protected void onStart() {
        super.onStart();
        active = true;
        handler.post(poll);
    }

    @Override
    protected void onStop() {
        active = false;
        handler.removeCallbacks(poll);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        monitorRunning.set(false);
        unregisterReceiver(receiver);
        unregisterReceiver(scanReceiver);
        handler.removeCallbacks(scanTimeout);
        worker.shutdown();
        super.onDestroy();
    }
}
