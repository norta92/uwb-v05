package org.uwb.radio;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.usb.*;
import android.net.wifi.WifiManager;
import android.os.*;
import android.widget.*;
import java.io.*;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public final class MainActivity extends Activity {
    private static final String PERMISSION = "org.uwb.radio.USB_PERMISSION";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private UsbManager usb;
    private WifiManager wifi;
    private TextView inventory, status, stats;
    private Spinner selector, channelSpinner;
    private Button primary;
    private ScrollView diagnostics;
    private TextView output;
    private Switch reconnect;

    private boolean armed, busy, active, requesting, scanPending;
    private int lastId = -1, pendingId = -1;
    private final AtomicBoolean monitorRunning = new AtomicBoolean(false);
    private final AtomicInteger targetChannel = new AtomicInteger(1);
    private final AtomicLong frameCount = new AtomicLong(0);
    private final Map<String, String> seenAps = new ConcurrentHashMap<>();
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
            if (monitorRunning.get()) {
                stats.setText("Canal " + targetChannel.get() + " · Tramas: " + frameCount.get() + " · APs: " + seenAps.size());
            }
            handler.postDelayed(this, 1000);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            if (PERMISSION.equals(i.getAction())) {
                requesting = false;
                UsbDevice d = find();
                if (armed && d != null && d.getDeviceId() == pendingId && usb.hasPermission(d)) {
                    log("PASS USB permission verified by UsbManager");
                    start(d);
                } else {
                    log("BLOCKED USB permission: no grant for requested device; detached or denied");
                    armed = false;
                    primary.setText("Iniciar Monitor");
                    status.setText("Permiso USB no concedido");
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
        root.setPadding(24, 48, 24, 24);

        TextView title = new TextView(this);
        title.setText("Universal WiFi Bridge");
        title.setTextSize(24);
        root.addView(title);

        inventory = new TextView(this);
        root.addView(inventory);

        selector = new Spinner(this);
        selector.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Atheros AR9271 / USB (Monitor)", "Wi-Fi interno / Android (Scan)"}));
        root.addView(selector);

        String[] channels = new String[13];
        for (int i = 0; i < 13; i++) channels[i] = "Canal " + (i + 1) + " (" + (2412 + i * 5) + " MHz)";
        channelSpinner = new Spinner(this);
        channelSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, channels));
        channelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> p, android.view.View v, int pos, long id) {
                targetChannel.set(pos + 1);
            }
            @Override
            public void onNothingSelected(AdapterView<?> p) {}
        });
        root.addView(channelSpinner);

        status = new TextView(this);
        status.setTextSize(17);
        status.setText("Listo para iniciar");
        root.addView(status);

        stats = new TextView(this);
        stats.setTextSize(14);
        stats.setText("Canal 1 · Tramas: 0 · APs: 0");
        root.addView(stats);

        reconnect = new Switch(this);
        reconnect.setText("Reconexión automática");
        reconnect.setChecked(true);
        root.addView(reconnect);

        primary = new Button(this);
        primary.setText("Iniciar Monitor");
        root.addView(primary);
        primary.setOnClickListener(v -> {
            if (monitorRunning.get()) {
                monitorRunning.set(false);
                armed = false;
                status.setText("Deteniendo monitor...");
                return;
            }
            if (busy || requesting) {
                log("WAIT operación en curso");
                return;
            }
            if (selector.getSelectedItemPosition() == 1) {
                status.setText("Escaneo Android (no monitor)");
                describeInterfaces();
                worker.execute(() -> log(NativeDiagnostics.probe()));
                scan();
            } else {
                armed = true;
                primary.setText("Detener Monitor");
                status.setText("Inicializando AR9271");
                UsbDevice d = find();
                if (d == null) {
                    status.setText("Conectá la TP-Link");
                    log("WAIT conecte AR9271");
                } else {
                    authorize(d);
                }
            }
        });

        button(root, "Redes disponibles · Android", this::scan);
        button(root, "Diagnóstico y detalles", () -> {
            boolean visible = diagnostics.getVisibility() != android.view.View.VISIBLE;
            diagnostics.setVisibility(visible ? android.view.View.VISIBLE : android.view.View.GONE);
            if (visible) describeInterfaces();
        });
        button(root, "Compartir informe", () -> {
            Intent share = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, output.getText().toString());
            startActivity(Intent.createChooser(share, "Exportar diagnóstico"));
        });

        diagnostics = new ScrollView(this);
        output = new TextView(this);
        output.setTextSize(13);
        output.setTextIsSelectable(true);
        output.setTextColor(Color.rgb(140, 230, 190));
        diagnostics.addView(output);
        root.addView(diagnostics, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        registerReceiver(receiver, new IntentFilter(PERMISSION), Context.RECEIVER_NOT_EXPORTED);
        IntentFilter topology = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        topology.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(receiver, topology, Context.RECEIVER_NOT_EXPORTED);
        registerReceiver(scanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), Context.RECEIVER_EXPORTED);
        try {
            log("Android " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName + " — AR9271 Monitor experimental");
        } catch (PackageManager.NameNotFoundException e) {
            log("Version unavailable");
        }
    }

    private void button(LinearLayout root, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> action.run());
        root.addView(b);
    }

    private void log(String message) {
        runOnUiThread(() -> {
            String line = Instant.now() + " " + message + "\n";
            output.append(line);
            if (output.length() > 40000) output.setText(output.getText().subSequence(output.length() - 30000, output.length()));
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
                + "\nAR9271: " + (d == null ? "desconectado" : d.getDeviceName() + " / 0CF3:9271"));
        if (id != lastId) {
            lastId = id;
            log(d == null ? "USB desconectado" : "USB detectado " + d.getDeviceName());
            if (d != null && armed && reconnect.isChecked() && !busy) authorize(d);
        }
    }

    private void authorize(UsbDevice d) {
        if (busy || requesting) return;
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
            log("ERROR permission: " + e);
        }
    }

    private void start(UsbDevice d) {
        if (busy) return;
        busy = true;
        monitorRunning.set(true);
        frameCount.set(0);
        seenAps.clear();
        int initialCh = channelSpinner.getSelectedItemPosition() + 1;
        targetChannel.set(initialCh);

        runOnUiThread(() -> {
            primary.setText("Detener Monitor");
            status.setText("Monitor activo · Canal " + initialCh);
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
                    if (info != null && info.ssid != null && !info.bssid.isEmpty()) {
                        if (seenAps.putIfAbsent(info.bssid, info.ssid) == null) {
                            log("RX " + info.label + " BSSID=" + info.bssid + " SSID=\"" + info.ssid + "\" ch=" + info.dsChannel + " rssi=" + rssi + " dB");
                        }
                    } else if (count <= 5 || (count % 50) == 0) {
                        log("RX frame #" + count + " len=" + length + " " + (info != null ? info.label : "RAW") + " rssi=" + rssi);
                    }
                }, this::log);
                runOnUiThread(() -> status.setText("Monitor detenido · Tramas: " + frameCount.get()));
            } catch (Exception e) {
                log("ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
                runOnUiThread(() -> status.setText("Error monitor · ver diagnóstico"));
            } finally {
                monitorRunning.set(false);
                armed = false;
                busy = false;
                runOnUiThread(() -> primary.setText("Iniciar Monitor"));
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

    private void describeInterfaces() {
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
            log(String.format(java.util.Locale.ROOT, "USB %s VID=%04X PID=%04X product=%s manufacturer=%s version=%s permission=%s",
                    d.getDeviceName(), d.getVendorId(), d.getProductId(), d.getProductName(), d.getManufacturerName(), d.getVersion(), usb.hasPermission(d)));
            for (int j = 0; j < d.getInterfaceCount(); j++) {
                UsbInterface f = d.getInterface(j);
                log("USB interface=" + f.getId() + " alternate=" + f.getAlternateSetting() + " class=" + f.getInterfaceClass() + " subclass=" + f.getInterfaceSubclass() + " protocol=" + f.getInterfaceProtocol());
                for (int k = 0; k < f.getEndpointCount(); k++) {
                    UsbEndpoint e = f.getEndpoint(k);
                    log(String.format(java.util.Locale.ROOT, "USB endpoint=0x%02X type=%d direction=%d maxPacket=%d interval=%d",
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
            diagnostics.setVisibility(android.view.View.VISIBLE);
            long now = SystemClock.elapsedRealtimeNanos() / 1000;
            for (var r : results)
                output.append(cleanSsid(String.valueOf(r.getWifiSsid())) + " | " + r.BSSID + " | " + r.frequency + " MHz | " + r.level + " dBm | " + r.capabilities + " | age_ms=" + Math.max(0, (now - r.timestamp) / 1000) + "\n");
            if (results.isEmpty()) log("WARN empty scan; check Wi-Fi, location, permissions and scan throttling");
        } catch (Exception e) {
            log("ERROR scan results: " + e);
        }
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
