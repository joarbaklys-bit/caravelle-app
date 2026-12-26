package no.joar.caravelle;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Caravelle-appen, versjon 2 (26.12.2026).
 * Tegner alt selv (ingen nettsider), saa den er rask paa en treg radio.
 * Data:
 *  - fra R4 (UDP 5020): kilometer, tripp, fart, temperaturer, doerer, noekkel, varmere. Virker uten PC-en.
 *  - fra Node-RED (UDP 5023, 5 ganger i sekundet): turtall, boost, effekt, moment, gir, forbruk, tur og dagstatistikk.
 *  - PC-ens hjerteslag PC:HB (UDP 5021) gir PC-ens adresse.
 * Kommandoer til R4 sendes paa UDP 5021 (WEBASTO:START, DIESEL:OPP osv.).
 * Sider: LIVE, KJOER, TUR, VARMER, TIMER, BIL, GRAF, STATUS, PC (dashbordet) og R4 (R4-ens nettside).
 */
public class MainActivity extends Activity {

    static final String VERSJON = "2.4";
    static final int R4_UT = 5020, R4_INN = 5021, STROM = 5023;
    static final String PC_SIDE = ":1880/dashboard/phone-ultimate-v3";
    static final String[] SIDER = { "LIVE", "KJ\u00d8R", "TUR", "VARMER", "TIMER", "BIL", "GRAF", "STATUS", "PC", "R4" };

    final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences pref;
    WifiManager.MulticastLock lock;
    volatile boolean kjorer = true;
    DatagramSocket s5020, s5021, s5023;

    // ---------- data ----------
    final Object laas = new Object();
    volatile String r4Ip, pcIp;
    volatile long r4T, pcT, stromT, kmT, r4UdpT;
    double v = Double.NaN, rpm = Double.NaN, boost = Double.NaN, hp = Double.NaN, nm = Double.NaN, kv = Double.NaN,
            lpm = Double.NaN, lpmSnitt = Double.NaN, last = Double.NaN;
    String gear = "", ghost = "", ghostRaa = "";
    double gop = Double.NaN;
    long ghostFra = 0;
    double odo = Double.NaN, tripp = Double.NaN, dag = Double.NaN, tankKm = Double.NaN, fartR4 = Double.NaN;
    long trippTid = 0, dagTid = 0;
    double kupe = Double.NaN, ute = Double.NaN, vann = Double.NaN;
    String nokkel = "?", r4Ver = "", r4Nett = "";
    int motor = 0, rpmR4 = 0, dorB = -1;
    String dslTxt = "", wbTxt = "", dslModus = "", melding = "";
    boolean dslGaar = false;
    double dslVolt = Double.NaN, dslKupe = Double.NaN, dslVeksler = Double.NaN;
    int dslInnst = -1;
    long dslT = 0, wbT = 0, meldingT = 0;
    double turSkift = Double.NaN, turTopp = Double.NaN, turBoost = Double.NaN, turRo = 0, turKjort = 0;
    double tankL = Double.NaN, tankPct = Double.NaN, tankRekk = Double.NaN;
    JSONObject dagstat = null;
    String varsler = "";

    // ringbuffer for grafene: 5 maalinger i sekundet i 3 minutter
    static final int N = 900;
    final float[] gV = new float[N], gRpm = new float[N], gBoost = new float[N], gHp = new float[N];
    int gPos = 0, gAnt = 0;

    // ---------- skjerm ----------
    int side = 0;
    Tavle tavle;
    WebView web;
    String webUrl = "";
    final List<Button> nav = new ArrayList<>();
    String turValg = "tripp";

    // ---------- timer (2.4): R4 er fasiten, saa radioen, telefonen og ESP-skjermen viser det samme ----------
    String tVarmer = "DIESEL";
    int tKjor = 30, tStart = 7 * 60;
    String dslTimer = "", wbTimer = "";
    long dslTimerT = 0, wbTimerT = 0, tSpurt = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pref = getSharedPreferences("caravelle", MODE_PRIVATE);
        r4Ip = pref.getString("r4", null);
        pcIp = pref.getString("pc", null);
        side = pref.getInt("side", 0);
        if (pref.getInt("sideVer", 0) < 24) { side = 0; pref.edit().putInt("sideVer", 24).apply(); }
        tVarmer = pref.getString("tVarmer", "DIESEL"); tKjor = pref.getInt("tKjor", 30); tStart = pref.getInt("tStart", 7 * 60);
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) { lock = wm.createMulticastLock("caravelle"); lock.setReferenceCounted(false); lock.acquire(); }
        } catch (Exception e) { lock = null; }
        bygg();
        startTraad(new Runnable() { public void run() { lytt(R4_UT); } });
        startTraad(new Runnable() { public void run() { lytt(R4_INN); } });
        startTraad(new Runnable() { public void run() { lytt(STROM); } });
        startTraad(new Runnable() { public void run() { leter(); } });
        bleStart();
        ui.post(tikk);
        visSide(side);
    }

    void startTraad(Runnable r) { Thread t = new Thread(r); t.setDaemon(true); t.start(); }

    void bygg() {
        LinearLayout rot = new LinearLayout(this);
        rot.setOrientation(LinearLayout.VERTICAL);
        rot.setBackgroundColor(Color.rgb(3, 9, 15));
        FrameLayout midt = new FrameLayout(this);
        tavle = new Tavle(this);
        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient());
        web.setVisibility(View.GONE);
        midt.addView(tavle, new FrameLayout.LayoutParams(-1, -1));
        midt.addView(web, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bunn = new LinearLayout(this);
        bunn.setOrientation(LinearLayout.HORIZONTAL);
        bunn.setBackgroundColor(Color.rgb(8, 20, 32));
        for (int i = 0; i < SIDER.length; i++) {
            final int nr = i;
            Button k = new Button(this);
            k.setText(SIDER[i]);
            k.setAllCaps(false);
            k.setTextSize(15);
            k.setTypeface(Typeface.DEFAULT_BOLD);
            k.setTextColor(Color.WHITE);
            k.setPadding(0, 0, 0, 0);
            k.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { visSide(nr); } });
            if (i == 9) k.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View x) { skrivIp(); return true; } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            lp.setMargins(3, 3, 3, 3);
            bunn.addView(k, lp);
            nav.add(k);
        }
        rot.addView(midt, new LinearLayout.LayoutParams(-1, 0, 1f));
        rot.addView(bunn, new LinearLayout.LayoutParams(-1, dp(56)));
        setContentView(rot);
    }

    int dp(int x) { return Math.round(x * getResources().getDisplayMetrics().density); }

    void visSide(int s) {
        side = s;
        if (s == 4) timerSjekk();
        pref.edit().putInt("side", s).apply();
        for (int i = 0; i < nav.size(); i++) nav.get(i).setBackgroundColor(i == s ? Color.rgb(30, 110, 170) : Color.rgb(22, 40, 56));
        boolean nett = s >= 8;
        web.setVisibility(nett ? View.VISIBLE : View.GONE);
        tavle.setVisibility(nett ? View.GONE : View.VISIBLE);
        if (nett) {
            String url = null;
            if (s == 8 && pcIp != null) url = "http://" + pcIp + PC_SIDE;
            if (s == 9 && r4Ip != null) url = "http://" + r4Ip + "/";
            if (url == null) {
                webUrl = "";
                web.loadData("<html><body style='background:#03090f;color:#cde;font-family:sans-serif;padding:30px;font-size:20px'>"
                        + (s == 8 ? "Fant ikke PC-en. Den sender hjerteslag naar Node-RED kjorer." : "Leter etter R4 ... Hold inne R4-knappen for aa skrive adressen selv.")
                        + "</body></html>", "text/html", "utf-8");
            } else if (!url.equals(webUrl)) { webUrl = url; web.loadUrl(url); }
        }
        tavle.invalidate();
    }

    final Runnable tikk = new Runnable() {
        public void run() {
            if (side < 8) tavle.invalidate();
            ui.postDelayed(this, 150);
        }
    };

    void skrivIp() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_PHONE);
        e.setText(r4Ip == null ? "" : r4Ip);
        new AlertDialog.Builder(this).setTitle("R4-kortets adresse").setView(e)
                .setPositiveButton("OK", (d, w) -> {
                    String ip = e.getText().toString().trim();
                    if (ip.length() > 6) { settR4(ip); webUrl = ""; visSide(9); }
                })
                .setNegativeButton("Avbryt", null).show();
    }

    // ---------- Bluetooth-bro (ESP-skjermen V69) ----------
    // Naar radioens WiFi brukes til traadloes CarPlay, kommer R4-meldingene og live-data via skjermen over Bluetooth LE.
    static final UUID BLE_SVC = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID BLE_RX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID BLE_TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    BluetoothAdapter ba;
    volatile BluetoothGatt gatt;
    volatile BluetoothGattCharacteristic bleRx;
    volatile boolean bleKlar = false, bleSkanner = false;
    volatile long bleT = 0, bleForsok = 0;
    volatile String bleTxt = "starter ...", bleVer = "";
    final ByteArrayOutputStream bleBuf = new ByteArrayOutputStream();

    String[] bleTillatelser() {
        if (Build.VERSION.SDK_INT >= 31) return new String[] { "android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT" };
        return new String[] { "android.permission.ACCESS_FINE_LOCATION" };
    }

    boolean bleLov() {
        if (Build.VERSION.SDK_INT < 23) return true;
        for (String t : bleTillatelser()) if (checkSelfPermission(t) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    void bleStart() {
        try {
            BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
            ba = bm == null ? null : bm.getAdapter();
        } catch (Exception e) { ba = null; }
        if (ba == null) { bleTxt = "radioen har ikke Bluetooth LE"; return; }
        if (Build.VERSION.SDK_INT >= 23 && !bleLov()) {
            bleTxt = "venter paa tillatelse";
            try { requestPermissions(bleTillatelser(), 77); } catch (Exception ignored) { }
        }
        startTraad(new Runnable() { public void run() { bleLeter(); } });
    }

    void bleLeter() {
        while (kjorer) {
            try {
                long n = System.currentTimeMillis();
                if (!bleLov()) bleTxt = "mangler tillatelse (Bluetooth i appinnstillinger)";
                else if (!ba.isEnabled()) bleTxt = "Bluetooth er av paa radioen";
                else if (bleKlar && n - bleT > 20000) { bleTxt = "skjermen svarer ikke, kobler paa nytt"; bleLukk(); }
                else if (!bleKlar && gatt != null && n - bleForsok > 20000) { bleTxt = "tilkobling hang, proever igjen"; bleLukk(); }
                else if (!bleKlar && gatt == null && !bleSkanner) bleSkann();
                if (bleKlar && n - bleT > 8000) bleSkriv("PING");
            } catch (Exception e) { bleTxt = "feil: " + e.getClass().getSimpleName(); }
            sov(4000);
        }
    }

    void bleLukk() {
        bleKlar = false; bleRx = null;
        BluetoothGatt g = gatt; gatt = null;
        try { if (g != null) { g.disconnect(); g.close(); } } catch (Exception ignored) { }
    }

    final ScanCallback bleScanCb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            if (gatt != null || r == null || r.getDevice() == null) return;
            bleStoppSkann();
            bleKoble(r.getDevice());
        }
        @Override public void onScanFailed(int kode) { bleSkanner = false; bleTxt = "skanning feilet (" + kode + ")"; }
    };

    void bleSkann() {
        try {
            BluetoothLeScanner sc = ba.getBluetoothLeScanner();
            if (sc == null) { bleTxt = "skanner ikke tilgjengelig"; return; }
            List<ScanFilter> f = new ArrayList<>();
            f.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(BLE_SVC)).build());
            ScanSettings st = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
            bleSkanner = true; bleTxt = "leter etter ESP-skjermen ...";
            sc.startScan(f, st, bleScanCb);
            ui.postDelayed(new Runnable() { public void run() { if (bleSkanner) { bleStoppSkann(); if (gatt == null) bleTxt = "fant ikke ESP-skjermen (V69), proever igjen"; } } }, 10000);
        } catch (SecurityException e) { bleSkanner = false; bleTxt = "mangler tillatelse"; }
        catch (Exception e) { bleSkanner = false; bleTxt = "skanning feilet"; }
    }

    void bleStoppSkann() {
        bleSkanner = false;
        try { BluetoothLeScanner sc = ba.getBluetoothLeScanner(); if (sc != null) sc.stopScan(bleScanCb); } catch (Exception ignored) { }
    }

    void bleKoble(BluetoothDevice d) {
        bleTxt = "kobler til skjermen ...";
        bleForsok = System.currentTimeMillis();
        try {
            if (Build.VERSION.SDK_INT >= 23) gatt = d.connectGatt(this, false, bleCb, BluetoothDevice.TRANSPORT_LE);
            else gatt = d.connectGatt(this, false, bleCb);
        } catch (Exception e) { gatt = null; bleTxt = "tilkobling feilet"; }
    }

    final BluetoothGattCallback bleCb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int ny) {
            try {
                if (ny == BluetoothProfile.STATE_CONNECTED) {
                    bleTxt = "koblet, setter opp ...";
                    if (!g.requestMtu(247)) g.discoverServices();
                } else if (ny == BluetoothProfile.STATE_DISCONNECTED) {
                    bleKlar = false; bleRx = null; bleTxt = "frakoblet";
                    try { g.close(); } catch (Exception ignored) { }
                    if (gatt == g) gatt = null;
                }
            } catch (Exception e) { bleTxt = "feil ved tilkobling"; }
        }
        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            try { g.discoverServices(); } catch (Exception ignored) { }
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            try {
                BluetoothGattService sv = g.getService(BLE_SVC);
                if (sv == null) { bleTxt = "skjermen mangler Caravelle-tjenesten"; bleLukk(); return; }
                BluetoothGattCharacteristic tx = sv.getCharacteristic(BLE_TX);
                bleRx = sv.getCharacteristic(BLE_RX);
                if (tx == null || bleRx == null) { bleTxt = "feil tjeneste paa skjermen"; bleLukk(); return; }
                g.setCharacteristicNotification(tx, true);
                BluetoothGattDescriptor de = tx.getDescriptor(CCCD);
                if (de != null) { de.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE); g.writeDescriptor(de); }
                synchronized (bleBuf) { bleBuf.reset(); }
                bleT = System.currentTimeMillis();
                bleKlar = true; bleTxt = "koblet";
            } catch (Exception e) { bleTxt = "oppsett feilet"; }
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch, byte[] verdi) { bleData(verdi); }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic ch) { bleData(ch.getValue()); }
    };

    void bleData(byte[] b) {
        if (b == null) return;
        bleT = System.currentTimeMillis();
        List<String> linjer = new ArrayList<>();
        synchronized (bleBuf) {
            for (byte x : b) {
                if (x == '\n') { linjer.add(new String(bleBuf.toByteArray(), Charset.forName("UTF-8"))); bleBuf.reset(); }
                else if (bleBuf.size() < 65536) bleBuf.write(x);
            }
        }
        for (String l : linjer) {
            if (l.length() < 2 || l.charAt(1) != '|') continue;
            String t = l.substring(2).trim();
            char k = l.charAt(0);
            if (k == '0') r4Linje(t, null);
            else if (k == '3') { if (t.startsWith("{")) strom(t, null); }
            else if (k == 'V') { if (t.startsWith("ESP")) bleVer = t; }
        }
    }

    @SuppressWarnings("deprecation")
    void bleSkriv(String kmd) {
        try {
            BluetoothGatt g = gatt; BluetoothGattCharacteristic c = bleRx;
            if (g == null || c == null) return;
            c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            c.setValue(kmd.getBytes("US-ASCII"));
            g.writeCharacteristic(c);
        } catch (Exception ignored) { }
    }

    @Override
    public void onRequestPermissionsResult(int kode, String[] tl, int[] svar) {
        if (kode == 77) bleTxt = bleLov() ? "tillatelse gitt" : "tillatelse avslaatt";
    }

    // ---------- nettverk ----------
    void settR4(String ip) {
        r4T = System.currentTimeMillis();
        if (!ip.equals(r4Ip)) { r4Ip = ip; pref.edit().putString("r4", ip).apply(); }
    }

    void settPc(String ip) {
        pcT = System.currentTimeMillis();
        if (!ip.equals(pcIp)) { pcIp = ip; pref.edit().putString("pc", ip).apply(); }
    }

    List<String> mineIp() {
        List<String> l = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InterfaceAddress a : ni.getInterfaceAddresses())
                    if (a.getAddress() != null) l.add(a.getAddress().getHostAddress());
        } catch (Exception ignored) { }
        return l;
    }

    List<InetAddress> kringkast() {
        List<InetAddress> l = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress a : ni.getInterfaceAddresses())
                    if (a.getBroadcast() != null && !l.contains(a.getBroadcast())) l.add(a.getBroadcast());
            }
            InetAddress alle = InetAddress.getByName("255.255.255.255");
            if (!l.contains(alle)) l.add(alle);
        } catch (Exception ignored) { }
        return l;
    }

    DatagramSocket lagSokkel(int port) throws Exception {
        DatagramSocket s = new DatagramSocket(null);
        s.setReuseAddress(true);
        s.setBroadcast(true);
        s.bind(new InetSocketAddress(port));
        return s;
    }

    void lytt(int port) {
        byte[] buf = new byte[port == STROM ? 16384 : 1024];
        DatagramSocket s = null;
        while (kjorer) {
            try {
                if (s == null) {
                    s = lagSokkel(port);
                    if (port == R4_UT) s5020 = s; else if (port == R4_INN) s5021 = s; else s5023 = s;
                }
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                String fra = p.getAddress().getHostAddress();
                String t = new String(p.getData(), 0, p.getLength(), Charset.forName("UTF-8")).trim();
                if (port == STROM) { if (t.startsWith("{")) strom(t, fra); continue; }
                if (mineIp().contains(fra)) continue;
                if (port == R4_INN) { if (t.startsWith("PC:HB")) settPc(fra); continue; }
                r4UdpT = System.currentTimeMillis();
                r4Linje(t, fra);
            } catch (Exception e) {
                try { if (s != null) s.close(); } catch (Exception ignored) { }
                s = null;
                sov(2000);
            }
        }
    }

    void leter() {
        while (kjorer) {
            long n = System.currentTimeMillis();
            boolean trenger = r4T == 0 || n - r4T > 90000;
            if (trenger) send("WIFI", false);
            sov(trenger ? 5000 : 30000);
        }
    }

    void sov(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    // Sender en kommando til R4: direkte til R4-ens adresse og som kringkasting (R4 utfoerer den bare en gang)
    void send(final String kmd, final boolean vis) {
        if (vis) settMelding("Sendt: " + kmd);
        if (bleKlar && (r4UdpT == 0 || System.currentTimeMillis() - r4UdpT > 15000)) { bleSkriv(kmd); if (vis) settMelding("Sendt via Bluetooth: " + kmd); return; }
        startTraad(new Runnable() {
            public void run() {
                try {
                    DatagramSocket s = new DatagramSocket();
                    s.setBroadcast(true);
                    byte[] b = kmd.getBytes("US-ASCII");
                    if (r4Ip != null) try { s.send(new DatagramPacket(b, b.length, InetAddress.getByName(r4Ip), R4_INN)); } catch (Exception ignored) { }
                    for (InetAddress a : kringkast()) try { s.send(new DatagramPacket(b, b.length, a, R4_INN)); } catch (Exception ignored) { }
                    s.close();
                } catch (Exception ignored) { }
            }
        });
    }

    void settMelding(String m) { synchronized (laas) { melding = m; meldingT = System.currentTimeMillis(); } }

    // ---------- tolking ----------
    static final Pattern P_KM = Pattern.compile(">>> KM: odo=(\\S+) tripp=(\\S+) dag=(\\S+) tank=(\\S+) fart=(\\S+) trippTid=(\\d+) dagTid=(\\d+)");
    static final Pattern P_LIV = Pattern.compile("R4:LIV (\\S+) nett=(\\S+) nokkel=(\\S+) motor=(\\d) rpm=(\\d+)");
    static final Pattern P_DOR = Pattern.compile(">>> DOR:.*\\(b0=([0-9A-F]{2})\\)");
    static final Pattern P_DSL = Pattern.compile("DIESEL (STATUS|START|STOPP|INNSTILL): (.*?) <<<");
    static final Pattern P_DSLV = Pattern.compile("(GAAR|AV), feilkode (\\d+)(?:, batteri ([\\d.]+) V)?(?:, kupe (-?\\d+) C)?(?:, veksler (-?\\d+) C)?");
    static final Pattern P_INN = Pattern.compile("modus (NIVAA|TEMP), innstilt (\\d+)");
    static final Pattern P_TALL = Pattern.compile("^(KUPETEMP|UTETEMP|VANNTEMP|TURTALL)=(-?[\\d.]+)");

    static double tall(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return Double.NaN; } }

    void r4Linje(String t, String fra) {
        if (fra == null) r4T = System.currentTimeMillis();
        else if (t.contains(">>>") || t.startsWith("KUPETEMP") || t.startsWith("UTETEMP")) settR4(fra);
        long n = System.currentTimeMillis();
        synchronized (laas) {
            Matcher m;
            if ((m = P_KM.matcher(t)).find()) {
                odo = tall(m.group(1)); tripp = tall(m.group(2)); dag = tall(m.group(3)); tankKm = tall(m.group(4)); fartR4 = tall(m.group(5));
                trippTid = Long.parseLong(m.group(6)); dagTid = Long.parseLong(m.group(7)); kmT = n;
                if (n - stromT > 3000) leggTilGraf((float) fartR4, Float.NaN, Float.NaN, Float.NaN);
            } else if ((m = P_LIV.matcher(t)).find()) {
                r4Ver = m.group(1); r4Nett = m.group(2); nokkel = m.group(3); motor = Integer.parseInt(m.group(4)); rpmR4 = Integer.parseInt(m.group(5));
            } else if ((m = P_DOR.matcher(t)).find()) {
                dorB = Integer.parseInt(m.group(1), 16);
            } else if ((m = P_TALL.matcher(t)).find()) {
                double x = tall(m.group(2));
                switch (m.group(1)) { case "KUPETEMP": kupe = x; break; case "UTETEMP": ute = x; break; case "VANNTEMP": vann = x; break; default: rpmR4 = (int) x; }
            } else if ((m = P_DSL.matcher(t)).find()) {
                String x = m.group(2);
                dslTxt = x; dslT = n;
                Matcher q = P_DSLV.matcher(x);
                if (q.find()) {
                    dslGaar = q.group(1).equals("GAAR");
                    if (q.group(3) != null) dslVolt = tall(q.group(3));
                    if (q.group(4) != null) dslKupe = tall(q.group(4));
                    if (q.group(5) != null) dslVeksler = tall(q.group(5));
                }
                Matcher q2 = P_INN.matcher(x);
                if (q2.find()) { dslModus = q2.group(1); dslInnst = Integer.parseInt(q2.group(2)); }
            } else if (t.contains("DIESEL TIMER:") || (t.contains("DIESEL:") && t.toLowerCase(Locale.ROOT).contains("timer"))) {
                dslTimer = t.replace(">>>", "").replace("<<<", "").trim(); dslTimerT = n;
                dslTxt = dslTimer; dslT = n;
            } else if (t.contains("DIESEL") && t.contains(">>>")) {
                dslTxt = t.replace(">>>", "").replace("<<<", "").trim(); dslT = n;
            } else if (t.contains("WEBASTO") && t.contains(">>>")) {
                wbTxt = t.replace(">>>", "").replace("<<<", "").trim(); wbT = n;
                String lt = t.toLowerCase(Locale.ROOT);
                if (lt.contains("timer") || lt.contains("stopper")) { wbTimer = wbTxt; wbTimerT = n; }
            }
        }
    }

    static double jd(JSONObject o, String k) {
        if (o == null || !o.has(k) || o.isNull(k)) return Double.NaN;
        return o.optDouble(k, Double.NaN);
    }

    void strom(String t, String fra) {
        try {
            JSONObject o = new JSONObject(t);
            if (!"CV".equals(o.optString("k"))) return;
            if (fra != null) settPc(fra);
            synchronized (laas) {
                stromT = System.currentTimeMillis();
                v = jd(o, "v"); rpm = jd(o, "rpm"); boost = jd(o, "boost"); hp = jd(o, "hp"); nm = jd(o, "nm");
                kv = jd(o, "kv"); lpm = jd(o, "lpm"); lpmSnitt = jd(o, "lpmSnitt"); last = jd(o, "last");
                gear = o.optString("gear", "");
                // 2.3: girforslaget vises bare naar det er tydelig, som paa HDMI-skjermen (KJORECOMPUTER 1)
                String gr = o.optString("ghost", ""); gop = jd(o, "gop");
                long nn = System.currentTimeMillis();
                if (!gr.equals(ghostRaa)) { ghostRaa = gr; ghostFra = nn; }
                boolean tydelig = Double.isNaN(gop) ? nn - ghostFra >= 1500 : gop >= 0.35;
                ghost = (!gr.isEmpty() && !gr.equals(gear) && tydelig) ? gr : "";
                JSONObject tu = o.optJSONObject("tur");
                if (tu != null) { turSkift = jd(tu, "skift"); turTopp = jd(tu, "topp"); turBoost = jd(tu, "boost"); turRo = jd(tu, "ro"); turKjort = jd(tu, "kjort"); }
                JSONObject km = o.optJSONObject("km");   // 2.2: tripp og km-teller via Node-RED (samme som TUR-siden paa PC-en)
                if (km != null && (kmT == 0 || System.currentTimeMillis() - kmT > 30000)) {
                    double kt = jd(km, "tripp"), ko = jd(km, "odo");
                    if (!Double.isNaN(kt)) tripp = kt;
                    if (!Double.isNaN(ko)) odo = ko;
                }
                JSONObject ta = o.optJSONObject("tank");
                if (ta != null) { tankL = jd(ta, "l"); tankPct = jd(ta, "pct"); tankRekk = jd(ta, "km"); }
                JSONObject ds = o.optJSONObject("dagstat");
                if (ds != null) dagstat = ds;
                JSONObject va = o.optJSONObject("varsel");
                if (va != null) varsler = va.optString("v", "");
                leggTilGraf((float) v, (float) rpm, (float) boost, (float) hp);
            }
        } catch (Exception ignored) { }
    }

    void leggTilGraf(float a, float b, float c, float d) {
        gV[gPos] = a; gRpm[gPos] = b; gBoost[gPos] = c; gHp[gPos] = d;
        gPos = (gPos + 1) % N;
        if (gAnt < N) gAnt++;
    }

    // ---------- tegning ----------
    static final int BG = Color.rgb(3, 9, 15), KORT = Color.rgb(9, 24, 38), KANT = Color.rgb(38, 88, 120),
            TEKST = Color.rgb(230, 244, 255), DEMP = Color.rgb(140, 176, 196), BLAA = Color.rgb(47, 150, 230),
            GRONN = Color.rgb(60, 210, 120), GUL = Color.rgb(255, 196, 60), ORANSJE = Color.rgb(255, 140, 50),
            ROED = Color.rgb(255, 50, 60), GULL = Color.rgb(255, 210, 122);

    class Knapp { RectF r; String a; Knapp(RectF r, String a) { this.r = r; this.a = a; } }

    class Tavle extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Knapp> knapper = new ArrayList<>();
        String trykket = ""; long trykketT = 0;
        float s = 1f, W, H;

        Tavle(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
            if (e.getAction() == MotionEvent.ACTION_UP) {
                for (int i = knapper.size() - 1; i >= 0; i--) {
                    Knapp k = knapper.get(i);
                    if (k.r.contains(e.getX(), e.getY())) { trykket = k.a; trykketT = System.currentTimeMillis(); handling(k.a); invalidate(); return true; }
                }
            }
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            W = getWidth(); H = getHeight();
            s = Math.min(W / 1024f, H / 520f);
            knapper.clear();
            c.drawColor(BG);
            synchronized (laas) {
                switch (side) {
                    case 0: live(c); break;
                    case 1: kjor(c); break;
                    case 2: tur(c); break;
                    case 3: varmer(c); break;
                    case 4: timer(c); break;
                    case 5: bil(c); break;
                    case 6: graf(c); break;
                    default: status(c);
                }
                long n = System.currentTimeMillis();
                if (!melding.isEmpty() && n - meldingT < 5000) {
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(230, 10, 40, 60));
                    RectF r = new RectF(W * 0.2f, H - 46 * s, W * 0.8f, H - 8 * s);
                    c.drawRoundRect(r, 10 * s, 10 * s, p);
                    tekst(c, melding, W / 2, H - 21 * s, 18, TEKST, Paint.Align.CENTER, false);
                }
            }
        }

        // ----- hjelpere -----
        void tekst(Canvas c, String t, float x, float y, float st, int farge, Paint.Align al, boolean fet) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(farge);
            p.setTextSize(st * s);
            p.setTextAlign(al);
            p.setTypeface(fet ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            c.drawText(t, x, y, p);
        }

        void kort(Canvas c, RectF r, int kant) {
            p.setStyle(Paint.Style.FILL); p.setColor(KORT);
            c.drawRoundRect(r, 12 * s, 12 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f * s); p.setColor(kant);
            c.drawRoundRect(r, 12 * s, 12 * s, p);
        }

        void flis(Canvas c, RectF r, String lab, String verdi, String enhet, String sub, int farge, String handl) {
            boolean hit = handl != null && handl.equals(trykket) && System.currentTimeMillis() - trykketT < 500;
            kort(c, r, hit ? Color.WHITE : (handl != null && handl.equals("TUR:" + turValg) ? GULL : KANT));
            float h = r.height();
            float stor = Math.min(h * 0.42f / s, r.width() * 0.22f / s);
            tekst(c, lab, r.left + 10 * s, r.top + 18 * s, 12, DEMP, Paint.Align.LEFT, true);
            tekst(c, verdi, r.left + 10 * s, r.top + 18 * s + stor * s * 1.0f, stor, farge, Paint.Align.LEFT, true);
            p.setTextSize(stor * s); p.setTypeface(Typeface.DEFAULT_BOLD);
            float bv = p.measureText(verdi);
            tekst(c, enhet, r.left + 14 * s + bv, r.top + 18 * s + stor * s, 13, DEMP, Paint.Align.LEFT, false);
            if (sub != null) tekst(c, sub, r.left + 10 * s, r.bottom - 8 * s, 12, DEMP, Paint.Align.LEFT, false);
            if (handl != null) knapper.add(new Knapp(r, handl));
        }

        void knapp(Canvas c, RectF r, String t, int farge, String handl) {
            boolean hit = handl.equals(trykket) && System.currentTimeMillis() - trykketT < 700;
            p.setStyle(Paint.Style.FILL);
            p.setColor(hit ? farge : Color.argb(255, Color.red(farge) / 4, Color.green(farge) / 4, Color.blue(farge) / 4));
            c.drawRoundRect(r, 14 * s, 14 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f * s); p.setColor(hit ? Color.WHITE : farge);
            c.drawRoundRect(r, 14 * s, 14 * s, p);
            float st = Math.min(22, r.height() / s * 0.4f);
            tekst(c, t, r.centerX(), r.centerY() + st * s * 0.35f, st, hit ? Color.BLACK : TEKST, Paint.Align.CENTER, true);
            knapper.add(new Knapp(r, handl));
        }

        // Maaler med bue: verdien fyller buen fra min, rod sone fra rodFra
        void maaler(Canvas c, float cx, float cy, float r, double min, double max, double val, String tittel, String enhet,
                    double rodFra, int des, String under) {
            RectF o = new RectF(cx - r, cy - r, cx + r, cy + r);
            p.setStyle(Paint.Style.FILL); p.setColor(KORT); c.drawCircle(cx, cy, r * 1.06f, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(r * 0.09f); p.setColor(Color.rgb(20, 48, 70)); c.drawArc(o, 135, 270, false, p);
            if (rodFra < max) {
                float a0 = (float) ((rodFra - min) / (max - min) * 270);
                p.setColor(Color.argb(150, 255, 40, 50)); c.drawArc(o, 135 + a0, 270 - a0, false, p);
            }
            if (!Double.isNaN(val)) {
                double k = Math.max(0, Math.min(1, (val - min) / (max - min)));
                int farge = k < 0.5 ? BLAA : (k < 0.72 ? GRONN : (k < 0.88 ? GUL : ROED));
                p.setColor(farge); p.setStrokeWidth(r * 0.09f);
                c.drawArc(o, 135, (float) (k * 270), false, p);
                double ang = Math.toRadians(135 + k * 270);
                p.setStrokeWidth(r * 0.05f); p.setColor(ROED);
                c.drawLine(cx + (float) Math.cos(ang) * r * 0.25f, cy + (float) Math.sin(ang) * r * 0.25f,
                        cx + (float) Math.cos(ang) * r * 0.86f, cy + (float) Math.sin(ang) * r * 0.86f, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(30, 40, 50)); c.drawCircle(cx, cy, r * 0.08f, p);
            float ts = r / s;
            tekst(c, tittel, cx, cy - r * 0.38f, ts * 0.13f, DEMP, Paint.Align.CENTER, true);
            tekst(c, fmt(val, des), cx, cy + r * 0.42f, ts * 0.3f, TEKST, Paint.Align.CENTER, true);
            tekst(c, enhet, cx, cy + r * 0.62f, ts * 0.12f, DEMP, Paint.Align.CENTER, false);
            if (under != null) tekst(c, under, cx, cy + r * 0.92f, ts * 0.12f, GULL, Paint.Align.CENTER, true);
        }

        boolean fersk(long t, long ms) { return t != 0 && System.currentTimeMillis() - t < ms; }

        double fart() { return fersk(stromT, 3000) ? v : (fersk(kmT, 5000) ? fartR4 : Double.NaN); }

        double turtall() { return fersk(stromT, 3000) ? rpm : (motor == 1 ? rpmR4 : Double.NaN); }

        // ----- LIVE -----
        void live(Canvas c) {
            float hBunn = H * 0.24f;
            float hM = H - hBunn - 10 * s;
            float rStor = Math.min(hM * 0.47f, W * 0.2f), rSmaa = rStor * 0.72f;
            maaler(c, W / 2, hM * 0.52f, rStor, -0.7, 1.5, boost, "TURBO", "bar", 1.2, 2, fmt(turtall(), 0) + " o/min");
            maaler(c, W * 0.17f, hM * 0.56f, rSmaa, 0, 140, hp, "EFFEKT", "hk", 90, 0, null);
            maaler(c, W * 0.83f, hM * 0.56f, rSmaa, 0, 350, nm, "MOMENT", "Nm", 300, 0, null);
            float y = H - hBunn, bw = (W - 50 * s) / 4f;
            String g = gear.isEmpty() ? "\u2013" : gear;
            flis(c, new RectF(10 * s, y, 10 * s + bw, H - 8 * s), "FART", fmt(fart(), 0), "km/t", null, TEKST, null);
            flis(c, new RectF(20 * s + bw, y, 20 * s + 2 * bw, H - 8 * s), "GIR", g, ghost.isEmpty() ? "" : "\u2192 " + ghost, null, ghost.isEmpty() ? TEKST : GUL, null);
            flis(c, new RectF(30 * s + 2 * bw, y, 30 * s + 3 * bw, H - 8 * s), "FORBRUK", fmt(lpm, 2), "l/mil", "snitt " + fmt(lpmSnitt, 2), TEKST, null);
            flis(c, new RectF(40 * s + 3 * bw, y, 40 * s + 4 * bw, H - 8 * s), "KJ\u00d8LEVANN", fmt(Double.isNaN(kv) ? vann : kv, 0), "\u00b0C", null, TEKST, null);
            if (!fersk(stromT, 3000)) tekst(c, "Ingen live-data fra PC-en (turtall, boost og effekt kommer naar PC-en og KKL er paa)", W / 2, 22 * s, 14, GUL, Paint.Align.CENTER, false);
            if (fersk(stromT, 3000) && rpm >= 3000 && (System.currentTimeMillis() / 150) % 2 == 0) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(10 * s); p.setColor(ROED);
                c.drawRect(5 * s, 5 * s, W - 5 * s, H - 5 * s, p);
            }
        }

        // ----- KJOER (stor fart og gir) -----
        void kjor(Canvas c) {
            float vw = W * 0.62f;
            kort(c, new RectF(10 * s, 10 * s, vw, H * 0.62f), KANT);
            tekst(c, "FART", 26 * s, 36 * s, 14, DEMP, Paint.Align.LEFT, true);
            tekst(c, fmt(fart(), 0), vw / 2, H * 0.48f, Math.min(H * 0.38f, vw * 0.3f) / s, TEKST, Paint.Align.CENTER, true);
            tekst(c, "km/t", vw / 2, H * 0.58f, 18, DEMP, Paint.Align.CENTER, false);
            RectF gr = new RectF(vw + 10 * s, 10 * s, W - 10 * s, H * 0.62f);
            kort(c, gr, KANT);
            tekst(c, "GIR", gr.left + 16 * s, 36 * s, 14, DEMP, Paint.Align.LEFT, true);
            tekst(c, gear.isEmpty() ? "\u2013" : gear, gr.centerX(), gr.top + gr.height() * 0.72f, gr.height() * 0.6f / s, TEKST, Paint.Align.CENTER, true);
            if (!ghost.isEmpty()) tekst(c, "\u2192 " + ghost, gr.right - 16 * s, gr.top + 40 * s, 30, GUL, Paint.Align.RIGHT, true);
            float y = H * 0.62f + 10 * s, rh = 26 * s;
            stolpe(c, new RectF(10 * s, y, W - 10 * s, y + rh), "TURTALL", turtall(), 0, 5000, 3000, 0, "o/min");
            stolpe(c, new RectF(10 * s, y + rh + 8 * s, W - 10 * s, y + 2 * rh + 8 * s), "BOOST", boost, -0.7, 1.5, 1.2, 2, "bar");
            float ty = y + 2 * rh + 18 * s, bw = (W - 50 * s) / 4f;
            flis(c, new RectF(10 * s, ty, 10 * s + bw, H - 8 * s), "TRIPP", fmt(tripp, 1), "km", null, TEKST, null);
            flis(c, new RectF(20 * s + bw, ty, 20 * s + 2 * bw, H - 8 * s), "REKKEVIDDE", fmt(tankRekk, 0), "km", null, TEKST, null);
            flis(c, new RectF(30 * s + 2 * bw, ty, 30 * s + 3 * bw, H - 8 * s), "FORBRUK", fmt(lpm, 2), "l/mil", null, TEKST, null);
            boolean glatt = !Double.isNaN(ute) && ute < 3;
            flis(c, new RectF(40 * s + 3 * bw, ty, 40 * s + 4 * bw, H - 8 * s), "UTE", fmt(ute, 0), "\u00b0C", glatt ? "GLATT" : null, glatt ? Color.rgb(127, 216, 255) : TEKST, null);
        }

        void stolpe(Canvas c, RectF r, String lab, double val, double min, double max, double rod, int des, String enh) {
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(16, 36, 52)); c.drawRoundRect(r, 8 * s, 8 * s, p);
            float x0 = r.left + 120 * s, x1 = r.right - 140 * s;
            if (!Double.isNaN(val)) {
                double k = Math.max(0, Math.min(1, (val - min) / (max - min)));
                p.setColor(val >= rod ? ROED : (k > 0.6 ? GUL : BLAA));
                c.drawRoundRect(new RectF(x0, r.top + 5 * s, x0 + (float) k * (x1 - x0), r.bottom - 5 * s), 5 * s, 5 * s, p);
            }
            tekst(c, lab, r.left + 10 * s, r.centerY() + 6 * s, 15, DEMP, Paint.Align.LEFT, true);
            tekst(c, fmt(val, des) + " " + enh, r.right - 10 * s, r.centerY() + 7 * s, 18, TEKST, Paint.Align.RIGHT, true);
        }

        // ----- TUR -----
        void tur(Canvas c) {
            float lw = W * 0.58f, th = (H - 70 * s) / 3f, tw = (lw - 30 * s) / 3f;
            double krPrKm = krPerKm();
            String[][] f = {
                    { "tripp", "TRIPP", fmt(tripp, 1), "km", "kj\u00f8retid " + tid(trippTid) },
                    { "kost", "TURKOSTNAD", fmt(tripp * krPrKm, 0), "kr", fmt(krPrKm, 2) + " kr/km" },
                    { "snitt", "SNITTFART", fmt(turKjort > 30 ? tripp / (turKjort / 3600.0) : Double.NaN, 0), "km/t", "n\u00e5r den ruller" },
                    { "topp", "TOPPFART", fmt(turTopp, 0), "km/t", "denne turen" },
                    { "skift", "GIRSKIFT", fmt(turSkift, 0), "", tripp > 0.5 ? fmt(turSkift / tripp, 1) + " per km" : "" },
                    { "boost", "H\u00d8YESTE BOOST", fmt(turBoost, 2), "bar", "denne turen" },
                    { "forbruk", "FORBRUK", fmt(Double.isNaN(lpmSnitt) ? 1.0 : lpmSnitt, 2), "l/mil", "snitt" },
                    { "liter", "LITER BRUKT", fmt(tripp / 10.0 * (Double.isNaN(lpmSnitt) ? 1.0 : lpmSnitt), 1), "L", "denne turen" },
                    { "dag", "I DAG", fmt(dag, 0), "km", fmt(dag * krPrKm, 0) + " kr" } };
            for (int i = 0; i < 9; i++) {
                int rr = i / 3, kk = i % 3;
                RectF r = new RectF(10 * s + kk * (tw + 5 * s), 10 * s + rr * (th + 5 * s), 10 * s + kk * (tw + 5 * s) + tw, 10 * s + rr * (th + 5 * s) + th);
                flis(c, r, f[i][1], f[i][2], f[i][3], f[i][4], i == 1 ? GULL : TEKST, "TUR:" + f[i][0]);
            }
            RectF ro = new RectF(10 * s, H - 50 * s, lw - 10 * s, H - 8 * s);
            kort(c, ro, "ro".equals(turValg) ? GULL : KANT);
            double sum = turRo + turKjort, pct = sum > 0 ? turRo / sum : 0;
            tekst(c, "KJ\u00d8RT " + tid((long) turKjort) + "  \u00b7  I RO MED MOTOR P\u00c5 " + tid((long) turRo) + (sum > 60 ? "  (" + Math.round(pct * 100) + " %)" : ""),
                    ro.left + 10 * s, ro.top + 17 * s, 12, DEMP, Paint.Align.LEFT, true);
            float bx0 = ro.left + 10 * s, bx1 = ro.right - 10 * s, by = ro.top + 25 * s;
            p.setStyle(Paint.Style.FILL);
            p.setColor(GRONN); c.drawRect(bx0, by, bx0 + (float) (1 - pct) * (bx1 - bx0), by + 10 * s, p);
            p.setColor(GUL); c.drawRect(bx0 + (float) (1 - pct) * (bx1 - bx0), by, bx1, by + 10 * s, p);
            knapper.add(new Knapp(ro, "TUR:ro"));
            // graf for valgt tall, siste 14 dager
            RectF g = new RectF(lw + 5 * s, 10 * s, W - 10 * s, H - 8 * s);
            kort(c, g, KANT);
            String[] info = turInfo(turValg);
            tekst(c, info[0] + " \u2013 siste 14 dager", g.left + 12 * s, g.top + 24 * s, 15, TEKST, Paint.Align.LEFT, true);
            float[] vals = new float[14]; String[] navn = new String[14];
            float maks = 0.0001f, sumV = 0; int antV = 0;
            Calendar cal = Calendar.getInstance();
            for (int i = 13; i >= 0; i--) {
                Calendar d = (Calendar) cal.clone(); d.add(Calendar.DAY_OF_MONTH, -i);
                String key = String.format(Locale.US, "%04d-%02d-%02d", d.get(Calendar.YEAR), d.get(Calendar.MONTH) + 1, d.get(Calendar.DAY_OF_MONTH));
                JSONObject o = dagstat == null ? null : dagstat.optJSONObject(key);
                float x = (float) dagVerdi(turValg, o);
                vals[13 - i] = x; navn[13 - i] = d.get(Calendar.DAY_OF_MONTH) + "." + (d.get(Calendar.MONTH) + 1);
                if (x > maks) maks = x;
                if (x > 0) { sumV += x; antV++; }
            }
            float gx0 = g.left + 12 * s, gx1 = g.right - 12 * s, gy0 = g.top + 50 * s, gy1 = g.bottom - 50 * s;
            float bw = (gx1 - gx0) / 14f;
            for (int i = 0; i < 14; i++) {
                float h = vals[i] / maks * (gy1 - gy0);
                p.setStyle(Paint.Style.FILL); p.setColor(i == 13 ? GULL : BLAA);
                if (vals[i] > 0) c.drawRect(gx0 + i * bw + 3 * s, gy1 - Math.max(h, 2 * s), gx0 + (i + 1) * bw - 3 * s, gy1, p);
                if (vals[i] > 0) tekst(c, fmt(vals[i], Integer.parseInt(info[2])), gx0 + (i + 0.5f) * bw, gy1 - h - 5 * s, 10, TEKST, Paint.Align.CENTER, true);
                if (i % 2 == 1 || i == 13) tekst(c, navn[i], gx0 + (i + 0.5f) * bw, gy1 + 16 * s, 10, DEMP, Paint.Align.CENTER, false);
            }
            String sumTxt = antV == 0 ? "Ingen data enn\u00e5. Tallene samles fra 25.12 av." :
                    ("tripp kost skift liter dag".contains(turValg) ? "Sum: " + fmt(sumV, Integer.parseInt(info[2])) + " " + info[1] + "  \u00b7  snitt per kj\u00f8redag: " + fmt(sumV / antV, Integer.parseInt(info[2]))
                            : "H\u00f8yeste: " + fmt(maks, Integer.parseInt(info[2])) + " " + info[1] + "  \u00b7  snitt: " + fmt(sumV / antV, Integer.parseInt(info[2])));
            tekst(c, sumTxt, g.centerX(), g.bottom - 14 * s, 13, DEMP, Paint.Align.CENTER, false);
        }

        // ----- VARMER -----
        void varmer(Canvas c) {
            float mid = W * 0.42f;
            RectF wb = new RectF(10 * s, 10 * s, mid - 5 * s, H - 8 * s);
            RectF ds = new RectF(mid + 5 * s, 10 * s, W - 10 * s, H - 8 * s);
            boolean wbGaar = wbTxt.contains("GAAR") || wbTxt.contains("START BEKREFTET");
            kort(c, wb, wbGaar ? ORANSJE : KANT);
            kort(c, ds, dslGaar ? ORANSJE : KANT);
            tekst(c, "WEBASTO", wb.left + 16 * s, wb.top + 30 * s, 20, TEKST, Paint.Align.LEFT, true);
            tekst(c, "original \u00b7 via CAN", wb.right - 16 * s, wb.top + 30 * s, 12, DEMP, Paint.Align.RIGHT, false);
            tekst(c, fmt(Double.isNaN(vann) ? kv : vann, 0) + "\u00b0", wb.centerX(), wb.top + wb.height() * 0.42f, 64, wbGaar ? GULL : TEKST, Paint.Align.CENTER, false);
            tekst(c, "KJ\u00d8LEVANN", wb.centerX(), wb.top + wb.height() * 0.42f + 22 * s, 12, DEMP, Paint.Align.CENTER, true);
            tekst(c, forkort(wbTxt, 40), wb.centerX(), wb.top + wb.height() * 0.58f, 13, DEMP, Paint.Align.CENTER, false);
            float bh = Math.min(70 * s, wb.height() * 0.18f);
            float by = wb.bottom - bh - 12 * s, bw = (wb.width() - 36 * s) / 2;
            knapp(c, new RectF(wb.left + 12 * s, by, wb.left + 12 * s + bw, by + bh), "START", GRONN, "WEBASTO:START");
            knapp(c, new RectF(wb.right - 12 * s - bw, by, wb.right - 12 * s, by + bh), "STOPP", ROED, "WEBASTO:STOP");
            knapp(c, new RectF(wb.left + 12 * s, by - bh * 0.7f - 8 * s, wb.right - 12 * s, by - 8 * s), "STATUS", BLAA, "WEBASTO:STATUS");

            tekst(c, "KINAVARMER", ds.left + 16 * s, ds.top + 30 * s, 20, TEKST, Paint.Align.LEFT, true);
            tekst(c, "Bluetooth \u00b7 via R4", ds.right - 16 * s, ds.top + 30 * s, 12, DEMP, Paint.Align.RIGHT, false);
            tekst(c, dslGaar ? "G\u00c5R" : (dslT == 0 ? "UKJENT" : "AV"), ds.left + 16 * s, ds.top + 62 * s, 22, dslGaar ? ORANSJE : DEMP, Paint.Align.LEFT, true);
            String inn = dslInnst > 0 ? ("TEMP".equals(dslModus) ? "innstilt " + dslInnst + "\u00b0" : "styrke " + dslInnst) : "";
            tekst(c, inn, ds.right - 16 * s, ds.top + 62 * s, 20, GULL, Paint.Align.RIGHT, true);
            float ky = ds.top + ds.height() * 0.42f, k3 = ds.width() / 3f;
            String[][] tl = { { "KUP\u00c9", fmt(Double.isNaN(dslKupe) ? kupe : dslKupe, 0) + "\u00b0" },
                    { "VEKSLER", dslGaar ? fmt(dslVeksler, 0) + "\u00b0" : "\u2013" },
                    { "BATTERI", dslGaar && dslVolt > 1 ? fmt(dslVolt, 1) + " V" : "\u2013" } };
            for (int i = 0; i < 3; i++) {
                tekst(c, tl[i][1], ds.left + k3 * (i + 0.5f), ky, 38, TEKST, Paint.Align.CENTER, false);
                tekst(c, tl[i][0], ds.left + k3 * (i + 0.5f), ky + 20 * s, 12, DEMP, Paint.Align.CENTER, true);
            }
            tekst(c, forkort(dslTxt, 60) + (dslT > 0 ? "  (" + siden(dslT) + ")" : ""), ds.centerX(), ky + 46 * s, 12, DEMP, Paint.Align.CENTER, false);
            float bw2 = (ds.width() - 36 * s) / 2;
            knapp(c, new RectF(ds.left + 12 * s, by, ds.left + 12 * s + bw2, by + bh), "START", GRONN, "DIESEL:START");
            knapp(c, new RectF(ds.right - 12 * s - bw2, by, ds.right - 12 * s, by + bh), "STOPP", ROED, "DIESEL:STOP");
            float y2 = by - bh * 0.7f - 8 * s, w4 = (ds.width() - 24 * s - 24 * s) / 4f;
            String[][] k = { { "\u2212", "DIESEL:NED" }, { "STYRKE/TEMP", "DIESEL:MODUS" }, { "STATUS", "DIESEL:STATUS" }, { "+", "DIESEL:OPP" } };
            for (int i = 0; i < 4; i++)
                knapp(c, new RectF(ds.left + 12 * s + i * (w4 + 8 * s), y2, ds.left + 12 * s + i * (w4 + 8 * s) + w4, y2 + bh * 0.7f), k[i][0], BLAA, k[i][1]);
        }

        // ----- TIMER -----
        void timer(Canvas c) {
            float mid = W * 0.58f;
            RectF v = new RectF(10 * s, 10 * s, mid - 5 * s, H - 8 * s);
            RectF h = new RectF(mid + 5 * s, 10 * s, W - 10 * s, H - 8 * s);
            kort(c, v, KANT);
            tekst(c, "SETT TIMER", v.left + 16 * s, v.top + 30 * s, 20, TEKST, Paint.Align.LEFT, true);
            tekst(c, "lagres i R4 \u00b7 virker uten PC og telefon", v.right - 16 * s, v.top + 30 * s, 12, DEMP, Paint.Align.RIGHT, false);
            float bx = v.left + 12 * s, bw3 = (v.width() - 24 * s - 16 * s) / 3, rh = Math.min(54 * s, v.height() * 0.13f);
            float y = v.top + 44 * s;
            String[][] vv = { { "KINAVARMER", "DIESEL" }, { "WEBASTO", "WEBASTO" }, { "BEGGE", "BEGGE" } };
            for (int i = 0; i < 3; i++) valg(c, new RectF(bx + i * (bw3 + 8 * s), y, bx + i * (bw3 + 8 * s) + bw3, y + rh), vv[i][0], tVarmer.equals(vv[i][1]), "TV:" + vv[i][1]);
            y += rh + 12 * s;
            tekst(c, "START KL.", v.left + 16 * s, y + 16 * s, 12, DEMP, Paint.Align.LEFT, true);
            int om = minTilStart();
            tekst(c, (om > 0 && om <= 1440 && klokkeOm(System.currentTimeMillis(), om).startsWith("i morgen") ? "i morgen" : "i dag") + " \u00b7 om " + (om / 60 > 0 ? (om / 60) + " t " : "") + (om % 60) + " min",
                    v.right - 16 * s, y + 16 * s, 13, DEMP, Paint.Align.RIGHT, false);
            float ty = y + 20 * s, th = rh * 1.5f;
            tekst(c, klokke(tStart), v.centerX(), ty + th * 0.82f, th * 0.85f / s, GULL, Paint.Align.CENTER, true);
            float kw = (v.width() - 24 * s) * 0.17f;
            knapp(c, new RectF(bx, ty, bx + kw, ty + th * 0.45f), "\u22121 t", BLAA, "TK:-60");
            knapp(c, new RectF(bx, ty + th * 0.55f, bx + kw, ty + th), "\u221210", BLAA, "TK:-10");
            knapp(c, new RectF(v.right - 12 * s - kw, ty, v.right - 12 * s, ty + th * 0.45f), "+1 t", BLAA, "TK:60");
            knapp(c, new RectF(v.right - 12 * s - kw, ty + th * 0.55f, v.right - 12 * s, ty + th), "+10", BLAA, "TK:10");
            y = ty + th + 10 * s;
            knapp(c, new RectF(bx, y, bx + kw * 1.6f, y + rh * 0.8f), "OM 15 MIN", BLAA, "TNAA");
            tekst(c, "KJ\u00d8RETID", bx + kw * 1.6f + 14 * s, y + rh * 0.55f, 12, DEMP, Paint.Align.LEFT, true);
            int[] mm = { 20, 30, 45, 60, 90 };
            float mx0 = bx + kw * 1.6f + 90 * s, mw = (v.right - 12 * s - mx0 - 4 * 6 * s) / 5;
            for (int i = 0; i < 5; i++) valg(c, new RectF(mx0 + i * (mw + 6 * s), y, mx0 + i * (mw + 6 * s) + mw, y + rh * 0.8f), mm[i] + "", tKjor == mm[i], "TM:" + mm[i]);
            float by = v.bottom - rh - 12 * s, bw2 = (v.width() - 36 * s) / 2;
            knapp(c, new RectF(bx, by, bx + bw2, by + rh), "SETT TIMER", GRONN, "TSETT");
            knapp(c, new RectF(v.right - 12 * s - bw2, by, v.right - 12 * s, by + rh), "AVBRYT", ROED, "TAVBRYT");

            kort(c, h, KANT);
            tekst(c, "DETTE STAAR I R4", h.left + 16 * s, h.top + 30 * s, 20, TEKST, Paint.Align.LEFT, true);
            float hy = h.top + 70 * s;
            String dt = timerTolk(dslTimer, dslTimerT), wt = timerTolk(wbTimer, wbTimerT);
            tekst(c, "KINAVARMER", h.left + 16 * s, hy, 14, DEMP, Paint.Align.LEFT, true);
            tekst(c, forkort(dt, 40), h.left + 16 * s, hy + 30 * s, 19, dt.startsWith("starter") || dt.startsWith("G\u00c5R") ? GULL : TEKST, Paint.Align.LEFT, true);
            if (dslTimerT > 0) tekst(c, "sjekket for " + siden(dslTimerT) + " siden", h.left + 16 * s, hy + 50 * s, 12, DEMP, Paint.Align.LEFT, false);
            hy += 100 * s;
            tekst(c, "WEBASTO", h.left + 16 * s, hy, 14, DEMP, Paint.Align.LEFT, true);
            tekst(c, forkort(wt, 40), h.left + 16 * s, hy + 30 * s, 19, wt.startsWith("starter") || wt.startsWith("G\u00c5R") ? GULL : TEKST, Paint.Align.LEFT, true);
            if (wbTimerT > 0) tekst(c, "sjekket for " + siden(wbTimerT) + " siden", h.left + 16 * s, hy + 50 * s, 12, DEMP, Paint.Align.LEFT, false);
            tekst(c, "Samme timer vises p\u00e5 telefonen og ESP-skjermen.", h.left + 16 * s, h.bottom - rh - 30 * s, 12, DEMP, Paint.Align.LEFT, false);
            knapp(c, new RectF(h.left + 12 * s, h.bottom - rh - 12 * s, h.right - 12 * s, h.bottom - 12 * s), "SJEKK R4", BLAA, "TSJEKK");
        }

        void valg(Canvas c, RectF r, String t, boolean paa, String handl) {
            p.setStyle(Paint.Style.FILL); p.setColor(paa ? Color.rgb(30, 110, 170) : Color.rgb(22, 40, 56));
            c.drawRoundRect(r, 12 * s, 12 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(paa ? Color.WHITE : KANT);
            c.drawRoundRect(r, 12 * s, 12 * s, p);
            float st = Math.min(18, r.height() / s * 0.38f);
            tekst(c, t, r.centerX(), r.centerY() + st * s * 0.35f, st, TEKST, Paint.Align.CENTER, true);
            knapper.add(new Knapp(r, handl));
        }

        // ----- BIL -----
        void bil(Canvas c) {
            float bx = 30 * s, by = 30 * s, bw = W * 0.5f, bh = H * 0.7f;
            RectF kropp = new RectF(bx + bw * 0.15f, by, bx + bw * 0.85f, by + bh);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(20, 40, 58)); c.drawRoundRect(kropp, 40 * s, 40 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(KANT); c.drawRoundRect(kropp, 40 * s, 40 * s, p);
            tekst(c, "FRONT", kropp.centerX(), kropp.top + 24 * s, 12, DEMP, Paint.Align.CENTER, true);
            boolean kjent = dorB >= 0;
            boolean forer = kjent && (dorB & 1) != 0, skyV = kjent && (dorB & 4) != 0, skyH = kjent && (dorB & 8) != 0;
            dor(c, new RectF(kropp.left - 14 * s, kropp.top + bh * 0.15f, kropp.left + 4 * s, kropp.top + bh * 0.33f), forer, "F\u00d8RER");
            dor(c, new RectF(kropp.left - 14 * s, kropp.top + bh * 0.4f, kropp.left + 4 * s, kropp.top + bh * 0.68f), skyV, "SKYVED\u00d8R V");
            dor(c, new RectF(kropp.right - 4 * s, kropp.top + bh * 0.4f, kropp.right + 14 * s, kropp.top + bh * 0.68f), skyH, "SKYVED\u00d8R H");
            tekst(c, kjent ? (forer || skyV || skyH ? "D\u00d8R \u00c5PEN" : "ALLE D\u00d8RER LUKKET") : "d\u00f8rer: venter p\u00e5 R4", kropp.centerX(), kropp.bottom + 30 * s, 18,
                    forer || skyV || skyH ? ROED : (kjent ? GRONN : DEMP), Paint.Align.CENTER, true);
            float x = W * 0.58f, w = W - x - 10 * s, h = (H - 50 * s) / 4f;
            flis(c, new RectF(x, 10 * s, x + w / 2 - 5 * s, 10 * s + h), "KUP\u00c9", fmt(kupe, 1), "\u00b0C", null, TEKST, null);
            flis(c, new RectF(x + w / 2 + 5 * s, 10 * s, x + w, 10 * s + h), "UTE", fmt(ute, 1), "\u00b0C", null, TEKST, null);
            flis(c, new RectF(x, 20 * s + h, x + w / 2 - 5 * s, 20 * s + 2 * h), "KJ\u00d8LEVANN", fmt(Double.isNaN(vann) ? kv : vann, 0), "\u00b0C", null, TEKST, null);
            flis(c, new RectF(x + w / 2 + 5 * s, 20 * s + h, x + w, 20 * s + 2 * h), "N\u00d8KKEL", nokkelTekst(), "", motor == 1 ? "motor g\u00e5r" : "motor av", TEKST, null);
            flis(c, new RectF(x, 30 * s + 2 * h, x + w, 30 * s + 3 * h), "KILOMETERSTAND", Double.isNaN(odo) ? "\u2013" : tusen(Math.floor(odo)), "km", null, TEKST, null);
            flis(c, new RectF(x, 40 * s + 3 * h, x + w, 40 * s + 4 * h), "DIESEL I TANKEN", fmt(tankL, 0), "L", fmt(tankPct, 0) + " %  \u00b7  rekkevidde " + fmt(tankRekk, 0) + " km", TEKST, null);
        }

        void dor(Canvas c, RectF r, boolean aapen, String navn) {
            p.setStyle(Paint.Style.FILL); p.setColor(aapen ? ROED : Color.rgb(40, 90, 70)); c.drawRoundRect(r, 4 * s, 4 * s, p);
            if (aapen) tekst(c, navn, r.centerX(), r.top - 6 * s, 11, ROED, Paint.Align.CENTER, true);
        }

        // ----- GRAF (siste 3 minutter) -----
        void graf(Canvas c) {
            float h = (H - 50 * s) / 4f;
            linje(c, new RectF(10 * s, 10 * s, W - 10 * s, 10 * s + h), gV, "FART", "km/t", 0, 140, BLAA, 0);
            linje(c, new RectF(10 * s, 20 * s + h, W - 10 * s, 20 * s + 2 * h), gRpm, "TURTALL", "o/min", 0, 5000, GRONN, 0);
            linje(c, new RectF(10 * s, 30 * s + 2 * h, W - 10 * s, 30 * s + 3 * h), gBoost, "BOOST", "bar", -0.7f, 1.5f, ORANSJE, 2);
            linje(c, new RectF(10 * s, 40 * s + 3 * h, W - 10 * s, 40 * s + 4 * h), gHp, "EFFEKT", "hk", 0, 140, ROED, 0);
        }

        void linje(Canvas c, RectF r, float[] d, String lab, String enh, float min, float max, int farge, int des) {
            kort(c, r, KANT);
            float sist = Float.NaN, mx = -1e9f;
            Path pa = new Path(); boolean start = true;
            for (int i = 0; i < gAnt; i++) {
                int idx = (gPos - gAnt + i + N) % N;
                float x = d[idx];
                float px = r.left + 8 * s + (r.width() - 16 * s) * (i + N - gAnt) / (float) (N - 1);
                if (Float.isNaN(x)) { start = true; continue; }
                float k = Math.max(0, Math.min(1, (x - min) / (max - min)));
                float py = r.bottom - 6 * s - k * (r.height() - 26 * s);
                if (start) { pa.moveTo(px, py); start = false; } else pa.lineTo(px, py);
                sist = x; if (x > mx) mx = x;
            }
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f * s); p.setColor(farge);
            c.drawPath(pa, p);
            tekst(c, lab, r.left + 12 * s, r.top + 18 * s, 13, DEMP, Paint.Align.LEFT, true);
            tekst(c, fmt(sist, des) + " " + enh + (mx > -1e8f ? "   (h\u00f8yest " + fmt(mx, des) + ")" : ""), r.right - 12 * s, r.top + 18 * s, 14, TEKST, Paint.Align.RIGHT, true);
        }

        // ----- STATUS -----
        void status(Canvas c) {
            long n = System.currentTimeMillis();
            String[][] rad = {
                    { "BLUETOOTH", bleKlar ? "koblet til skjermen (" + (bleVer.isEmpty() ? "ESP" : bleVer) + ")" + (fersk(r4UdpT, 15000) ? ", WiFi brukes" : ", R4 via skjermen") : bleTxt, bleKlar ? "OK" : "AV" },
                    { "R4", r4Ip == null ? "leter ..." : r4Ip + "  " + r4Ver + "  nett " + r4Nett, fersk(r4T, 60000) ? "OK" : "BORTE" },
                    { "PC / NODE-RED", pcIp == null ? "ikke funnet" : pcIp, fersk(pcT, 20000) ? "OK" : "AV" },
                    { "LIVE-DATA FRA PC", fersk(stromT, 3000) ? "5 pakker i sekundet" : (stromT == 0 ? "ingen enn\u00e5" : "sist for " + siden(stromT)), fersk(stromT, 3000) ? "OK" : "AV" },
                    { "KKL (motordata)", fersk(stromT, 3000) && !Double.isNaN(hp) ? "effekt og boost kommer" : "ingen motordata", fersk(stromT, 3000) && !Double.isNaN(hp) ? "OK" : "AV" },
                    { "KILOMETER FRA R4", kmT == 0 ? "ingen enn\u00e5" : "sist for " + siden(kmT), fersk(kmT, 60000) ? "OK" : "AV" },
                    { "KINAVARMER", dslT == 0 ? "ikke sjekket" : forkort(dslTxt, 50), dslT == 0 ? "?" : (dslGaar ? "G\u00c5R" : "AV") },
                    { "VARSLER", varsler.isEmpty() ? "ingen" : varsler.replace("!", "").replace("|", ", "), varsler.isEmpty() ? "OK" : "!" },
                    { "APPEN", "Caravelle " + VERSJON, "OK" } };
            float h = (H - 20 * s) / rad.length;
            for (int i = 0; i < rad.length; i++) {
                RectF r = new RectF(10 * s, 10 * s + i * h, W - 10 * s, 10 * s + (i + 1) * h - 5 * s);
                kort(c, r, KANT);
                String st = rad[i][2];
                int farge = st.equals("OK") || st.equals("G\u00c5R") ? GRONN : (st.equals("?") ? GUL : ROED);
                p.setStyle(Paint.Style.FILL); p.setColor(farge); c.drawCircle(r.left + 22 * s, r.centerY(), 9 * s, p);
                tekst(c, rad[i][0], r.left + 44 * s, r.centerY() + 7 * s, 18, TEKST, Paint.Align.LEFT, true);
                tekst(c, rad[i][1], r.left + W * 0.32f, r.centerY() + 7 * s, 16, DEMP, Paint.Align.LEFT, false);
                tekst(c, st, r.right - 16 * s, r.centerY() + 7 * s, 18, farge, Paint.Align.RIGHT, true);
            }
            knapper.add(new Knapp(new RectF(10 * s, 10 * s, W - 10 * s, 10 * s + h), "FINN"));
        }
    }

    // ---------- handlinger ----------
    void handling(String a) {
        if (a.startsWith("TUR:")) { turValg = a.substring(4); return; }
        if (a.startsWith("TV:")) { tVarmer = a.substring(3); pref.edit().putString("tVarmer", tVarmer).apply(); return; }
        if (a.startsWith("TK:")) { tStart = ((tStart + Integer.parseInt(a.substring(3))) % 1440 + 1440) % 1440; pref.edit().putInt("tStart", tStart).apply(); return; }
        if (a.equals("TNAA")) { Calendar k = Calendar.getInstance(); tStart = ((k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE) + 15 + 4) / 5 * 5) % 1440; pref.edit().putInt("tStart", tStart).apply(); return; }
        if (a.startsWith("TM:")) { tKjor = Integer.parseInt(a.substring(3)); pref.edit().putInt("tKjor", tKjor).apply(); return; }
        if (a.equals("TSETT")) { timerSett(); return; }
        if (a.equals("TAVBRYT")) { timerSerie(":CANCEL", "Avbryter timer ..."); return; }
        if (a.equals("TSJEKK")) { tSpurt = 0; timerSjekk(); return; }
        if (a.equals("FINN")) { r4T = 0; send("WIFI", false); settMelding("Leter etter R4 ..."); return; }
        send(a, true);
        if (a.startsWith("DIESEL:")) settMelding("Sendt til Kinavarmeren via R4 (Bluetooth tar 20\u2013100 s)");
    }

    int minTilStart() {
        Calendar k = Calendar.getInstance();
        int naa = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
        int m = tStart - naa;
        if (m <= 0) m += 1440;
        return m;
    }

    List<String> timerListe() {
        List<String> l = new ArrayList<>();
        if (tVarmer.equals("BEGGE")) { l.add("DIESEL"); l.add("WEBASTO"); } else l.add(tVarmer);
        return l;
    }

    // sender kommandoene med litt mellomrom (Bluetooth taaler bare en om gangen)
    void timerSerie(String hale, String txt) {
        settMelding(txt);
        List<String> l = timerListe();
        for (int i = 0; i < l.size(); i++) {
            final String k = l.get(i) + hale;
            ui.postDelayed(new Runnable() { public void run() { send(k, false); } }, i * 900L);
        }
        ui.postDelayed(new Runnable() { public void run() { tSpurt = 0; timerSjekk(); } }, l.size() * 900L + 2500L);
    }

    void timerSett() {
        timerSerie(":TIMER=" + minTilStart() + "," + tKjor, "Setter timer: start kl. " + klokke(tStart) + ", " + tKjor + " min");
    }

    void timerSjekk() {
        long n = System.currentTimeMillis();
        if (n - tSpurt < 20000) return;
        tSpurt = n;
        send("DIESEL:INFO", false);
        ui.postDelayed(new Runnable() { public void run() { send("WEBASTO:STATUS", false); } }, 900);
    }

    static String klokke(int min) { min = ((min % 1440) + 1440) % 1440; return String.format(Locale.US, "%02d:%02d", min / 60, min % 60); }

    static String klokkeOm(long fra, long min) {
        Calendar k = Calendar.getInstance(); k.setTimeInMillis(fra + min * 60000L);
        Calendar i = Calendar.getInstance();
        String d = k.get(Calendar.DAY_OF_YEAR) != i.get(Calendar.DAY_OF_YEAR) ? "i morgen " : "";
        return d + "kl. " + String.format(Locale.US, "%02d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE));
    }

    static final Pattern P_TSTART = Pattern.compile("(?i)start(?:er)? om (\\d+) min, kjoretid (\\d+)");
    static final Pattern P_TSTOPP = Pattern.compile("(?i)stopper(?: automatisk)? om (\\d+) min");

    // gjoer R4-teksten om til klokkeslett
    static String timerTolk(String x, long t) {
        if (x == null || x.isEmpty() || t == 0) return "ikke sjekket enn\u00e5";
        Matcher m = P_TSTART.matcher(x);
        if (m.find()) return "starter " + klokkeOm(t, Long.parseLong(m.group(1))) + ", g\u00e5r i " + m.group(2) + " min";
        m = P_TSTOPP.matcher(x);
        if (m.find()) return "G\u00c5R \u2013 stopper " + klokkeOm(t, Long.parseLong(m.group(1)));
        String l = x.toLowerCase(Locale.ROOT);
        if (l.contains("ingen timer")) return "ingen timer";
        if (l.contains("avbrutt") || l.contains("cancel")) return "timer avbrutt";
        if (l.contains("ferdig")) return "ferdig, varmeren er stoppet";
        return forkort(x.replace("DIESEL TIMER:", "").replace("WEBASTO:", "").replace("DIESEL:", "").trim(), 60);
    }

    // ---------- tekst og tall ----------
    static String fmt(double x, int des) {
        if (Double.isNaN(x) || Double.isInfinite(x)) return "\u2013";
        return String.format(Locale.US, "%." + des + "f", x).replace('.', ',');
    }

    static String tusen(double x) {
        String t = String.format(Locale.US, "%.0f", x);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < t.length(); i++) { if (i > 0 && (t.length() - i) % 3 == 0) b.append(' '); b.append(t.charAt(i)); }
        return b.toString();
    }

    static String tid(long sek) {
        long h = sek / 3600, m = (sek % 3600) / 60;
        return h > 0 ? h + " t " + m + " min" : m + " min";
    }

    static String siden(long t) {
        long sek = (System.currentTimeMillis() - t) / 1000;
        return sek < 90 ? sek + " s" : (sek < 5400 ? (sek / 60) + " min" : (sek / 3600) + " t");
    }

    static String forkort(String t, int n) { return t == null ? "" : (t.length() > n ? t.substring(0, n - 1) + "\u2026" : t); }

    String nokkelTekst() {
        switch (nokkel) { case "UT": return "ute"; case "INN": return "i"; case "TENNING": return "tenning"; default: return "\u2013"; }
    }

    double krPerKm() {
        double l = Double.isNaN(lpmSnitt) ? 1.0 : lpmSnitt;
        return l / 10.0 * pref.getFloat("pris", 22.5f);
    }

    String[] turInfo(String k) {
        switch (k) {
            case "kost": return new String[] { "Kostnad per dag", "kr", "0" };
            case "snitt": return new String[] { "Snittfart per dag", "km/t", "0" };
            case "topp": return new String[] { "Toppfart per dag", "km/t", "0" };
            case "skift": return new String[] { "Girskift per dag", "", "0" };
            case "boost": return new String[] { "H\u00f8yeste boost per dag", "bar", "2" };
            case "forbruk": return new String[] { "Forbruk per dag", "l/mil", "2" };
            case "liter": return new String[] { "Liter brukt per dag", "L", "1" };
            case "ro": return new String[] { "Tid i ro med motor p\u00e5", "%", "0" };
            default: return new String[] { "Kj\u00f8rt per dag", "km", "0" };
        }
    }

    double dagVerdi(String k, JSONObject o) {
        if (o == null) return 0;
        double km = o.optDouble("km", 0), kj = o.optDouble("kjort", 0), ro = o.optDouble("ro", 0);
        double l = o.optDouble("lpm", Double.NaN); if (Double.isNaN(l) || l <= 0) l = Double.isNaN(lpmSnitt) ? 1.0 : lpmSnitt;
        switch (k) {
            case "kost": return km / 10.0 * l * pref.getFloat("pris", 22.5f);
            case "snitt": return kj > 60 ? km / (kj / 3600.0) : 0;
            case "topp": return o.optDouble("topp", 0);
            case "skift": return o.optDouble("skift", 0);
            case "boost": return o.optDouble("boost", 0);
            case "forbruk": return km > 0 ? l : 0;
            case "liter": return km / 10.0 * l;
            case "ro": return kj + ro > 60 ? ro / (kj + ro) * 100 : 0;
            default: return km;
        }
    }

    @Override
    public void onBackPressed() {
        if (side >= 8 && web.canGoBack()) web.goBack();
        else visSide(0);
    }

    @Override
    protected void onDestroy() {
        kjorer = false;
        try { if (gatt != null) gatt.close(); } catch (Exception ignored) { }
        try { if (s5020 != null) s5020.close(); } catch (Exception ignored) { }
        try { if (s5021 != null) s5021.close(); } catch (Exception ignored) { }
        try { if (s5023 != null) s5023.close(); } catch (Exception ignored) { }
        try { if (lock != null) lock.release(); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
