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
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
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
import java.io.DataInputStream;
import java.io.BufferedInputStream;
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

    static final String VERSJON = "3.20";
    static final int R4_UT = 5020, R4_INN = 5021, STROM = 5023, R4_PC = 5024, PC_KMD = 5025, PC_FG = 5026;   // 3.1: R4 via PC-en, kommandoer og fartsgrense til PC-en
    static final String PC_SIDE = ":1880/dashboard/phone-ultimate-v3";
    static final String[] SIDER = { "KJ\u00d8R", "\u00d8VELSE", "LIVE", "TUR", "VARMER", "TIMER", "BIL", "GRAF", "REKORD", "SPILL", "STATUS", "PC", "R4" };   // 3.2: REKORD og SPILL
    static int sideNr(String n) { for (int i = 0; i < SIDER.length; i++) if (SIDER[i].equals(n)) return i; return 0; }
    static boolean erNett(int s) { return s >= 0 && s < SIDER.length && (SIDER[s].equals("PC") || SIDER[s].equals("R4")); }

    final Handler ui = new Handler(Looper.getMainLooper());
    SharedPreferences pref;
    WifiManager.MulticastLock lock;
    volatile boolean kjorer = true;
    DatagramSocket s5020, s5021, s5023, s5024;

    // ---------- data ----------
    final Object laas = new Object();
    volatile String r4Ip, pcIp;
    volatile long r4T, pcT, stromT, kmT, r4UdpT, r4PcT, fgSendtT, campT, campSpurt;
    volatile String campTxt = ""; volatile boolean campPaa = false;
    // 3.2: rekorder, 0-100, velkomst og spill
    double rB100, rB60, rTopp, rBoost, rHp, aSist100 = Double.NaN, aSist60 = Double.NaN;
    long a0T = 0, aStoppT = 0, rLagretT = 0, rNullT = 0, velkomstT = 0;
    boolean aKlar = false, a60 = false, rEndret = false;
    String spill = "SNAKE";
    int[] snX = new int[400], snY = new int[400]; int snLen = 0, snDx = 1, snDy = 0, snNyDx = 1, snNyDy = 0, snMatX, snMatY, snPoeng = 0, snBest = 0;
    boolean snLever = false; long snT = 0; final java.util.Random rnd = new java.util.Random();
    static final int SN_B = 24, SN_H = 14;
    int treFase = 0; long treT = 0, treGront = 0, treStage = 0, treA1 = 0; double treSist = Double.NaN, treBest = 0, treEtterGul = Double.NaN; boolean treRodt = false;
    int treRoll = 350;   // 3.4: rollout i ms - bilen bruker litt tid paa aa rulle ut av lyset, saa man slipper foer groent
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
        final Thread.UncaughtExceptionHandler gml = Thread.getDefaultUncaughtExceptionHandler();   // 3.19: husk siste krasj
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread th, Throwable e) {
                try {
                    java.io.StringWriter sw = new java.io.StringWriter(); e.printStackTrace(new java.io.PrintWriter(sw));
                    String st = sw.toString(); if (st.length() > 1500) st = st.substring(0, 1500);
                    getSharedPreferences("caravelle", MODE_PRIVATE).edit().putString("krasj", new java.text.SimpleDateFormat("dd.MM HH:mm", Locale.US).format(new java.util.Date()) + " " + st).commit();
                } catch (Throwable ignored) { }
                if (gml != null) gml.uncaughtException(th, e);
            }
        });
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pref = getSharedPreferences("caravelle", MODE_PRIVATE);
        r4Ip = pref.getString("r4", null);
        pcIp = pref.getString("pc", null);
        side = pref.getInt("side", 0);
        if (pref.getInt("sideVer", 0) < 32) { side = 0; pref.edit().putInt("sideVer", 32).apply(); }
        rekHent(); velkomstT = System.currentTimeMillis();
        // 3.8: startet av radioen ved oppstart -> legg appen i bakgrunnen, saa den sender data uten aa vaere i veien
        if (getIntent() != null && getIntent().getBooleanExtra("fraOppstart", false)) ui.postDelayed(new Runnable() { public void run() { try { moveTaskToBack(true); } catch (Exception ignored) { } } }, 2500);
        else if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this) && !pref.getBoolean("spurtOverlay", false)) {
            pref.edit().putBoolean("spurtOverlay", true).apply();
            settMelding("Tillat \u00abvis over andre apper\u00bb, s\u00e5 starter Caravelle av seg selv");
            ui.postDelayed(new Runnable() { public void run() { aapneOverlay(); } }, 2500);
        }
        if (side < 0 || side >= SIDER.length) side = 0;
        ovLast();
        tVarmer = pref.getString("tVarmer", "DIESEL"); tKjor = pref.getInt("tKjor", 30); tStart = pref.getInt("tStart", 7 * 60);
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) { lock = wm.createMulticastLock("caravelle"); lock.setReferenceCounted(false); lock.acquire(); }
        } catch (Exception e) { lock = null; }
        bygg();
        startTraad(new Runnable() { public void run() { lytt(R4_UT); } });
        startTraad(new Runnable() { public void run() { lytt(R4_INN); } });
        startTraad(new Runnable() { public void run() { lytt(STROM); } });
        startTraad(new Runnable() { public void run() { lytt(R4_PC); } });
        startTraad(new Runnable() { public void run() { leter(); } });
        bleStart();
        ui.post(tikk);
        visSide(side);
    }

    void startTraad(Runnable r) { Thread t = new Thread(r); t.setDaemon(true); t.start(); }

    void bygg() {
        LinearLayout rot = new LinearLayout(this);
        rot.setOrientation(LinearLayout.HORIZONTAL);   // 3.0: menyen som en stripe til venstre
        rot.setBackgroundColor(Color.BLACK);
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
        bunn.setOrientation(LinearLayout.VERTICAL);
        bunn.setBackgroundColor(Color.BLACK);
        bunn.setPadding(0, dp(4), 0, dp(4));
        for (int i = 0; i < SIDER.length; i++) {
            final int nr = i;
            Button k = new Button(this);
            k.setText(SIDER[i]);
            k.setAllCaps(false);
            k.setTextSize(14);
            k.setTypeface(TFB);
            k.setTextColor(Color.rgb(140, 140, 140));
            k.setLetterSpacing(0.08f);
            k.setPadding(0, 0, 0, 0);
            k.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { visSide(nr); } });
            if (SIDER[i].equals("R4")) k.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View x) { skrivIp(); return true; } });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
            lp.setMargins(0, 1, 0, 1);
            bunn.addView(k, lp);
            nav.add(k);
        }
        View strek = new View(this);
        strek.setBackgroundColor(Color.rgb(28, 28, 28));
        rot.addView(bunn, new LinearLayout.LayoutParams(dp(92), -1));
        rot.addView(strek, new LinearLayout.LayoutParams(dp(1), -1));
        rot.addView(midt, new LinearLayout.LayoutParams(0, -1, 1f));
        setContentView(rot);
    }

    int dp(int x) { return Math.round(x * getResources().getDisplayMetrics().density); }

    void visSide(int s) {
        side = s;
        gkApen = false; skarApen = false; qrApen = false; skiltMeny = false;   // 3.18: lukk sider som ligger oppaa
        if (SIDER[s].equals("TIMER")) timerSjekk();
        pref.edit().putInt("side", s).apply();
        for (int i = 0; i < nav.size(); i++) {
            nav.get(i).setBackgroundColor(i == s ? Color.rgb(26, 15, 5) : Color.BLACK);
            nav.get(i).setTextColor(i == s ? ORANSJE : Color.rgb(140, 140, 140));
        }
        boolean nett = erNett(s);
        web.setVisibility(nett ? View.VISIBLE : View.GONE);
        tavle.setVisibility(nett ? View.GONE : View.VISIBLE);
        if (nett) {
            String url = null;
            if (SIDER[s].equals("PC") && pcIp != null) url = "http://" + pcIp + PC_SIDE;
            if (SIDER[s].equals("R4") && r4Ip != null) url = "http://" + r4Ip + "/";
            if (url == null) {
                webUrl = "";
                web.loadData("<html><body style='background:#000;color:#ddd;font-family:sans-serif;padding:30px;font-size:20px'>"
                        + (SIDER[s].equals("PC") ? "Fant ikke PC-en. Den sender hjerteslag naar Node-RED kjorer." : "Leter etter R4 ... Hold inne R4-knappen for aa skrive adressen selv.")
                        + "</body></html>", "text/html", "utf-8");
            } else if (!url.equals(webUrl)) { webUrl = url; web.loadUrl(url); }
        }
        tavle.invalidate();
    }

    final Runnable tikk = new Runnable() {
        public void run() {
            ovTikk();
            rekTikk();
            spillTikk();
            if (!erNett(side)) tavle.invalidate();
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
                    if (ip.length() > 6) { settR4(ip); webUrl = ""; visSide(sideNr("R4")); }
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
        if (Build.VERSION.SDK_INT >= 23 && (!bleLov() || !lovPos())) {
            bleTxt = "venter paa tillatelse";
            try {
                String[] bt = bleTillatelser(); String[] alle = java.util.Arrays.copyOf(bt, bt.length + 1);
                alle[bt.length] = "android.permission.ACCESS_FINE_LOCATION";
                if (Build.VERSION.SDK_INT >= 33) { alle = java.util.Arrays.copyOf(alle, alle.length + 1); alle[alle.length - 1] = "android.permission.POST_NOTIFICATIONS"; }   // 3.18: varselet for GPS-tjenesten
                requestPermissions(alle, 77);
            } catch (Exception ignored) { }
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

    // ---------- 3.0: oevelseskjoering, GPS og fartsgrenser ----------
    int ovGrense = 0, ovAutoGrense = 0, ovVeiNr = -1, ovManVei = -2;
    boolean ovAuto = true, ovGps = false;
    long gpsT = 0; float gpsNoy = -1; int gpsSat = -1;   // 3.11: naar GPS sist ga posisjon
    String ovVei = "";
    int ovMyke = 0, ovStarter = 0, ovHard = 0, ovTurt = 0; long ovTurtT = 0; double ovFortSek = 0;   // 3.12: hoeyt turtall og tid over grensa
    double ovDagSek = 0, ovDagKm = 0, ovOktSek = 0;
    String ovDato = "";
    long ovSistT = 0, ovStoppT = 0, ovLagretT = 0, ovHardT = 0;
    boolean ovIStart = false; double ovMaksAks = 0;
    final double[] ovHist = new double[8]; final long[] ovHistT = new long[8]; int ovHistPos = 0;
    final Fartsgrenser ovFg = new Fartsgrenser();
    LocationManager lm; boolean gpsPaa = false; long gpsForsok = 0;
    int ovKandidat = 0, ovKandAnt = 0;
    // 3.18: poeng for oekta (pluss for god kjoering, minus for feil)
    int ovRolig = 0, ovGirOk = 0, ovKvelt = 0; double ovGronnSek = 0, ovOktKm = 0;
    long ovFristT = 0; int ovForrigeGrense = 0; double ovFartMaks = 0; boolean ovStoppTalt = true;
    String ovGhostMaal = ""; long ovGhostT = 0; long ovKveltKandT = 0; double ovSisteRpm = 0;
    String ovHend = ""; long ovHendT = 0; int ovGronnMinSist = 0, ovOverSist = 0;
    void hend(String x) { ovHend = x; ovHendT = System.currentTimeMillis(); }
    boolean skiltMeny = false, skarApen = false, qrApen = false; long ovOvSendtT = 0;
    int ovPoeng() {
        int pluss = ovMyke * 3 + ovRolig * 2 + ovGirOk * 2 + (int) (ovGronnSek / 60);
        int minus = ovHard * 10 + ovKvelt * 5 + ovTurt * 5 + (int) (ovFortSek / 5);
        return pluss - minus;
    }
    // siste oekter: "dato|km|min|poeng;..."
    void ovArkiver() {
        if (ovOktSek < 60) return;
        Calendar k = Calendar.getInstance();
        String d = String.format(Locale.US, "%02d.%02d %02d:%02d", k.get(Calendar.DAY_OF_MONTH), k.get(Calendar.MONTH) + 1, k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE));
        String ny = d + "|" + String.format(Locale.US, "%.1f", ovOktKm) + "|" + (int) (ovOktSek / 60) + "|" + ovPoeng();
        String gml = pref.getString("ovArkiv", "");
        String[] dl = gml.isEmpty() ? new String[0] : gml.split(";");
        StringBuilder b = new StringBuilder(ny);
        for (int i = 0; i < dl.length && i < 9; i++) b.append(';').append(dl[i]);
        int best = Math.max(pref.getInt("ovBest", Integer.MIN_VALUE), ovPoeng());
        pref.edit().putString("ovArkiv", b.toString()).putInt("ovBest", best).apply();
    }

    static String idag() { Calendar k = Calendar.getInstance(); return k.get(Calendar.YEAR) + "-" + k.get(Calendar.DAY_OF_YEAR); }
    void ovLast() {
        ovDato = pref.getString("ovDato", "");
        if (ovDato.equals(idag())) { ovDagSek = pref.getFloat("ovDagSek", 0); ovDagKm = pref.getFloat("ovDagKm", 0); }
        else { ovDato = idag(); ovDagSek = 0; ovDagKm = 0; }
        ovMyke = pref.getInt("ovMyke", 0); ovStarter = pref.getInt("ovStarter", 0); ovHard = pref.getInt("ovHard", 0); ovTurt = pref.getInt("ovTurt", 0); ovFortSek = pref.getFloat("ovFortSek", 0); ovOktSek = pref.getFloat("ovOktSek", 0);
        ovRolig = pref.getInt("ovRolig", 0); ovGirOk = pref.getInt("ovGirOk", 0); ovKvelt = pref.getInt("ovKvelt", 0); ovGronnSek = pref.getFloat("ovGronnSek", 0); ovOktKm = pref.getFloat("ovOktKm", 0); ovGronnMinSist = (int) (ovGronnSek / 60); ovOverSist = (int) (ovFortSek / 5);
        gkLes();
        startTraad(new Runnable() { public void run() { ovFg.last(MainActivity.this); } });
    }
    // 3.14: GIRKART - egne skiftpunkt per gir (turtall x belastning), sendes til PC-en
    static final int[][] GK_PROF = { { 1800, 2550, 1225, 1650 }, { 1625, 2400, 1325, 1780 }, { 1450, 2200, 1450, 1950 } };   // som CALC A0 paa PC-en: opp lav/hoey last, ned lav/hoey last
    static final int GK_RMIN = 900, GK_RMAX = 3500;
    static final String[] GK_MOD = { "ROLIG", "NORMAL", "EKSTRA_FOLSOM" };
    final int[][] girK = new int[5][4]; int gkMod = 1, gkMn = 0; boolean gkApen = false; long gkSendtT = 0; double gl = Double.NaN;
    void gkLes() {
        gkMod = Math.max(0, Math.min(2, pref.getInt("gkMod", 1))); gkMn = pref.getInt("gkMn", 0);
        String[] g = pref.getString("girK", "").split(";");
        for (int i = 0; i < 5 && i < g.length; i++) { String[] v = g[i].split(","); for (int j = 0; j < 4 && j < v.length; j++) try { girK[i][j] = Integer.parseInt(v[j].trim()); } catch (Exception e) { girK[i][j] = 0; } }
    }
    void gkLagre() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 5; i++) { if (i > 0) b.append(';'); b.append(girK[i][0]).append(',').append(girK[i][1]).append(',').append(girK[i][2]).append(',').append(girK[i][3]); }
        pref.edit().putString("girK", b.toString()).putInt("gkMod", gkMod).putInt("gkMn", gkMn).apply();
    }
    void gkSend() {
        if (pcIp == null) return;
        gkSendtT = System.currentTimeMillis();
        StringBuilder b = new StringBuilder("{\"k\":\"GIRKART\",\"d\":[");
        for (int i = 0; i < 5; i++) { if (i > 0) b.append(','); b.append('[').append(girK[i][0]).append(',').append(girK[i][1]).append(',').append(girK[i][2]).append(',').append(girK[i][3]).append(']'); }
        b.append("],\"m\":\"").append(GK_MOD[gkMod]).append("\",\"mn\":").append(gkMn).append('}');
        sendPc(PC_FG, b.toString());
    }
    int gkRpm(int g, int i) { return GK_PROF[gkMod][i] + girK[g - 1][i]; }
    void ovLagre() {
        pref.edit().putString("ovDato", ovDato).putFloat("ovDagSek", (float) ovDagSek).putFloat("ovDagKm", (float) ovDagKm)
                .putInt("ovMyke", ovMyke).putInt("ovStarter", ovStarter).putInt("ovHard", ovHard).putInt("ovTurt", ovTurt).putFloat("ovFortSek", (float) ovFortSek).putFloat("ovOktSek", (float) ovOktSek)
                .putInt("ovRolig", ovRolig).putInt("ovGirOk", ovGirOk).putInt("ovKvelt", ovKvelt).putFloat("ovGronnSek", (float) ovGronnSek).putFloat("ovOktKm", (float) ovOktKm).apply();
    }
    double fartNaa() {
        long n = System.currentTimeMillis();
        if (stromT != 0 && n - stromT < 3000) return v;
        if (kmT != 0 && n - kmT < 5000) return fartR4;
        return Double.NaN;
    }
    // kjoeres hvert 150 ms: teller tid, km, myke starter og harde bremsinger
    void ovTikk() {
        long n = System.currentTimeMillis();
        if (!idag().equals(ovDato)) { ovDato = idag(); ovDagSek = 0; ovDagKm = 0; }
        if (gpsForsok == 0 || (!gpsPaa && n - gpsForsok > 10000)) { gpsForsok = n; gpsStart(); }
        // 3.11: ingen ny GPS-posisjon paa 6 s -> ikke vis en gammel grense som om den gjelder
        if (gpsT != 0 && n - gpsT > 6000 && ovAutoGrense != 0) { ovAutoGrense = 0; ovVeiNr = -1; if (ovAuto) ovGrense = 0; }
        if (pcIp != null && n - gkSendtT >= 20000) gkSend();   // 3.14: girkartet hvert 20. sekund
        if (pcIp != null && n - fgSendtT >= 1000) {   // 3.18: sendes alltid, ogsaa uten GPS (grense valgt for haand)   // 3.1: fartsgrensen til PC-en (HDMI-skjermen viser skiltet)
            fgSendtT = n;
            String vei = ovVei == null ? "" : ovVei.replace("\\", "").replace("\"", "'");
            sendPc(PC_FG, "{\"k\":\"FG\",\"g\":" + ovAutoGrense + ",\"auto\":" + (ovAuto ? "true" : "false") + ",\"vist\":" + ovGrense + ",\"vei\":\"" + vei + "\"" + (Double.isNaN(gpsLat) ? "" : String.format(Locale.US, ",\"la\":%.6f,\"lo\":%.6f", gpsLat, gpsLon)) + "}");
        }
        double f = fartNaa();
        if (ovSistT == 0) ovSistT = n;
        double dt = (n - ovSistT) / 1000.0; ovSistT = n;
        {   // 3.18: kvelt motor = turtallet faller til 0 mens noekkelen staar paa tenning
            double rk = (stromT != 0 && n - stromT < 3000) ? rpm : Double.NaN;
            if (!Double.isNaN(rk)) {
                if (ovSisteRpm > 400 && rk < 80 && "TENNING".equals(nokkel)) ovKveltKandT = n;
                ovSisteRpm = rk;
            }
            if (ovKveltKandT != 0 && n - ovKveltKandT > 4000) {
                if ("TENNING".equals(nokkel) && (Double.isNaN(rk) || rk < 80)) { ovKvelt++; hend("\u22125 KVELT MOTOR"); ovLagre(); }
                ovKveltKandT = 0;
            }
        }
        {   // 3.18: oektdata ut paa nettet hvert 2. sekund (for mobilappen senere)
            if (n - ovOvSendtT >= 2000) { ovOvSendtT = n; ovSendData(); }
        }
        if (dt <= 0 || dt > 2 || Double.isNaN(f)) return;
        if (f > 3) { ovDagSek += dt; ovOktSek += dt; ovDagKm += f * dt / 3600.0; ovOktKm += f * dt / 3600.0; }
        // 3.18: 10 s frist naar grensa gaar ned
        if (ovGrense > 0 && ovForrigeGrense > 0 && ovGrense < ovForrigeGrense) ovFristT = n + 10000;
        ovForrigeGrense = ovGrense;
        if (ovGrense > 0 && f > ovGrense + 5 && n > ovFristT) ovFortSek += dt;   // 3.12
        double rpNaa = (stromT != 0 && n - stromT < 3000) ? rpm : (motor == 1 ? rpmR4 : Double.NaN);
        if (f > 3 && !Double.isNaN(rpNaa) && rpNaa >= 1500 && rpNaa <= 2500 && (ovGrense <= 0 || f <= ovGrense)) ovGronnSek += dt;
        // rolig stopp: ned fra over 15 km/t til stillestaaende uten hard brems
        if (f > ovFartMaks) ovFartMaks = f;
        if (f > 8) ovStoppTalt = false;
        if (f < 1.5 && !ovStoppTalt) { ovStoppTalt = true; if (ovFartMaks > 15 && n - ovHardT > 8000) { ovRolig++; hend("+2 ROLIG STOPP"); ovLagre(); } ovFartMaks = 0; }
        // girforslag fulgt innen 6 s
        { String gh = ghost == null ? "" : ghost.trim();
          if (!gh.isEmpty() && !gh.equals(ovGhostMaal)) { ovGhostMaal = gh; ovGhostT = n; }
          if (!ovGhostMaal.isEmpty() && gear != null && gear.trim().equals(ovGhostMaal) && n - ovGhostT < 6000) { ovGirOk++; hend("+2 GIRFORSLAG FULGT"); ovGhostMaal = ""; ovLagre(); }
          if (!ovGhostMaal.isEmpty() && n - ovGhostT >= 6000 && gh.isEmpty()) ovGhostMaal = ""; }
        if (!Double.isNaN(rpNaa) && rpNaa > 3000 && f > 3 && n - ovTurtT > 5000) { ovTurt++; ovTurtT = n; hend("\u22125 H\u00d8YT TURTALL"); ovLagre(); }
        if (n - ovHistT[(ovHistPos + 7) % 8] >= 250) { ovHist[ovHistPos] = f; ovHistT[ovHistPos] = n; ovHistPos = (ovHistPos + 1) % 8; }
        // fart for ca. 1 s siden
        int j = (ovHistPos + 4) % 8; double f1 = ovHist[j]; long t1 = ovHistT[j];
        if (t1 != 0 && n - t1 > 700 && n - t1 < 1600) {
            double aks = (f - f1) / ((n - t1) / 1000.0);   // km/t per sekund
            if (aks < -12 && f1 > 15 && n - ovHardT > 4000) { ovHard++; ovHardT = n; hend("\u221210 HARD BREMS"); ovLagre(); }
            if (ovIStart && aks > ovMaksAks) ovMaksAks = aks;
        }
        if (f < 2) { if (ovStoppT == 0) ovStoppT = n; if (n - ovStoppT > 2000) { ovIStart = true; ovMaksAks = 0; } }
        else ovStoppT = 0;
        if (ovIStart && f > 20) { ovIStart = false; ovStarter++; if (ovMaksAks < 8) { ovMyke++; hend("+3 MYK START"); } ovLagre(); }
        if ((int) (ovGronnSek / 60) > ovGronnMinSist) { ovGronnMinSist = (int) (ovGronnSek / 60); hend("+1 RIKTIG TURTALL"); }
        if ((int) (ovFortSek / 5) > ovOverSist) { ovOverSist = (int) (ovFortSek / 5); hend("\u22121 OVER FARTSGRENSA"); }
        if (n - ovLagretT > 30000) { ovLagretT = n; ovLagre(); }
    }

    // 3.18: tegner alle sidene som bilder og sender dem til PC-en (Skrivebord\Claude\App-sider)
    volatile String bildeTxt = "";
    void sendBilder() {
        final String ip = pcIp;
        if (ip == null) { settMelding("Ingen kontakt med PC-en"); return; }
        int w = tavle.getWidth(), h = tavle.getHeight();
        if (w < 10 || h < 10) return;
        final List<String> navn = new ArrayList<>(); final List<byte[]> data = new ArrayList<>();
        int gml = side; boolean g1 = gkApen, g2 = skarApen, g3 = qrApen, g4 = skiltMeny;
        String gm = melding; melding = "";
        int nr = 1;
        for (int i = 0; i < SIDER.length + 3; i++) {
            String nv;
            gkApen = false; skarApen = false; qrApen = false; skiltMeny = false;
            if (i < SIDER.length) { if (erNett(i)) continue; side = i; nv = SIDER[i]; }
            else { side = java.util.Arrays.asList(SIDER).indexOf("\u00d8VELSE"); if (side < 0) side = 0;
                   if (i == SIDER.length) { gkApen = true; nv = "GIRKART"; } else if (i == SIDER.length + 1) { skarApen = true; nv = "SKAAR"; } else { skiltMeny = true; nv = "OVELSE-SKILTMENY"; } }
            try {
                android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
                tavle.draw(new Canvas(bm));
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bo); bm.recycle();
                String rent = nv.replace("\u00d8", "O").replace("\u00c5", "AA").replace("\u00c6", "AE").replaceAll("[^A-Za-z0-9_-]", "_");
                navn.add(String.format(Locale.US, "%02d_%s", nr++, rent)); data.add(bo.toByteArray());
            } catch (Throwable e) { }
        }
        side = gml; gkApen = g1; skarApen = g2; qrApen = g3; skiltMeny = g4; melding = gm;
        tavle.invalidate();
        bildeTxt = "sender " + data.size() + " bilder ...";
        settMelding("Sender " + data.size() + " bilder til PC-en ...");
        startTraad(new Runnable() { public void run() {
            int ok = 0;
            for (int i = 0; i < data.size(); i++) {
                try {
                    java.net.HttpURLConnection k = (java.net.HttpURLConnection) new java.net.URL("http://" + ip + ":1880/cv/bilde?navn=" + navn.get(i)).openConnection();
                    k.setConnectTimeout(4000); k.setReadTimeout(8000); k.setDoOutput(true); k.setRequestMethod("POST");
                    k.setRequestProperty("Content-Type", "text/plain");
                    byte[] b = android.util.Base64.encode(data.get(i), android.util.Base64.NO_WRAP);
                    java.io.OutputStream o = k.getOutputStream(); o.write(b); o.close();
                    if (k.getResponseCode() == 200) ok++;
                    k.disconnect();
                } catch (Exception ignored) { }
            }
            bildeTxt = ok + " av " + data.size() + " bilder sendt";
            settMelding(ok == data.size() ? "Alle " + ok + " bildene er sendt til PC-en" : "Sendt " + ok + " av " + data.size() + " \u2013 har du kj\u00f8rt Node-RED-Samlepakke?");
        } });
    }
    static final int OV_PORT = 5027;
    void ovSendData() {
        final String j = "{\"k\":\"OV\",\"p\":" + ovPoeng() + ",\"myke\":" + ovMyke + ",\"starter\":" + ovStarter + ",\"rolig\":" + ovRolig + ",\"girok\":" + ovGirOk
                + ",\"gronnmin\":" + (int) (ovGronnSek / 60) + ",\"hard\":" + ovHard + ",\"kvelt\":" + ovKvelt + ",\"turt\":" + ovTurt + ",\"over\":" + (int) ovFortSek
                + ",\"km\":" + String.format(Locale.US, "%.2f", ovOktKm) + ",\"min\":" + (int) (ovOktSek / 60) + ",\"g\":" + ovGrense + ",\"auto\":" + (ovAuto ? "true" : "false")
                + ",\"frist\":" + (System.currentTimeMillis() < ovFristT ? "true" : "false") + "}";
        startTraad(new Runnable() { public void run() {
            try { DatagramSocket s = new DatagramSocket(); s.setBroadcast(true); byte[] b = j.getBytes("UTF-8");
                  for (InetAddress a : kringkast()) try { s.send(new DatagramPacket(b, b.length, a, OV_PORT)); } catch (Exception ignored) { }
                  s.close(); } catch (Exception ignored) { }
        } });
    }
    // 3.12: poeng for oekta, 100 er perfekt
    int ovSkaar() {
        int p = 100 - ovHard * 10 - (ovStarter - ovMyke) * 4 - ovTurt * 5 - (int) Math.min(40, ovFortSek / 5);
        return Math.max(0, Math.min(100, p));
    }
    boolean lovPos() {
        if (Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }
    // 3.19: GPS-tjenesten startes bare naar appen er synlig (ellers stenger Android appen)
    boolean synlig = false, gpsTjeneste = false;
    void gpsTjenesteStart() {
        if (gpsTjeneste || !synlig || !lovPos() || !hasWindowFocus()) return;
        try {
            Intent gi = new Intent(this, GpsTjeneste.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(gi); else startService(gi);
            gpsTjeneste = true;
        } catch (Throwable e) { gpsTjeneste = true; pref.edit().putString("krasj", "GPS-tjeneste: " + e).apply(); }
    }
    @Override protected void onPause() { super.onPause(); synlig = false; }
    @SuppressWarnings("MissingPermission")
    void gpsStart() {
        if (gpsPaa || !lovPos()) return;
        try {
            lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gpsLytter, Looper.getMainLooper());
            gpsPaa = true;
            gpsTjenesteStart();
        } catch (Exception e) { gpsPaa = false; }
    }
    final LocationListener gpsLytter = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            ovGps = true;
            gpsLat = l.getLatitude(); gpsLon = l.getLongitude();   // 3.8: posisjonen sendes til PC-en
            gpsT = System.currentTimeMillis(); gpsNoy = l.hasAccuracy() ? l.getAccuracy() : -1;
            try { Bundle ex = l.getExtras(); gpsSat = ex != null ? ex.getInt("satellites", -1) : -1; } catch (Exception e) { gpsSat = -1; }
            if (!ovFg.klar) return;
            float br = (l.hasBearing() && l.hasSpeed() && l.getSpeed() > 3) ? l.getBearing() : -1;
            int w = ovFg.finn(l.getLatitude(), l.getLongitude(), br);
            if (w < 0) { ovAutoGrense = 0; ovVeiNr = -1; return; }
            int g = ovFg.fart[w];
            // to like treff paa rad foer grensa byttes, saa den ikke hopper i kryss
            if (g == ovKandidat) ovKandAnt++; else { ovKandidat = g; ovKandAnt = 1; }
            if (ovKandAnt < 2 && ovAutoGrense != 0) return;
            ovAutoGrense = g; ovVeiNr = w; ovVei = ovFg.navnFor(w);
            if (!ovAuto && ovManVei != w && g != ovGrense) ovAuto = true;   // ny vei med ny grense: tilbake til AUTO
            if (ovAuto) ovGrense = g;
        }
        @Override public void onStatusChanged(String p, int st, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    // Fartsgrenser fra OpenStreetMap, lagt inn i appen ved bygging (Ostlandet: Oslo, Viken, Vestfold og sor i Innlandet)
    static class Fartsgrenser {
        volatile boolean klar = false; volatile String feil = "";
        int[] start, navnNr, lat, lon; byte[] fart; String[] navn;
        int[] celleStart, celleSeg; int celler;
        static final int LA0 = 5890, LO0 = 470, NLA = 210, NLO = 146;   // 3.1: hele Ostlandet 58,9-61,0 N og 9,4-12,3 O   // celler paa 0,01 grad bredde x 0,02 grad lengde

        void last(Context ctx) {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(ctx.getAssets().open("fartsgrenser.bin"), 65536))) {
                byte[] m = new byte[4]; in.readFully(m);
                if (m[0] != 'C' || m[1] != 'V' || m[2] != 'F' || m[3] != '1') { feil = "feil i kartfila"; return; }
                int nn = in.readInt(); navn = new String[nn];
                for (int i = 0; i < nn; i++) navn[i] = in.readUTF();
                int nw = in.readInt();
                fart = new byte[nw]; navnNr = new int[nw]; start = new int[nw + 1];
                int[] ant = new int[nw]; int tot = 0;
                for (int i = 0; i < nw; i++) { fart[i] = in.readByte(); navnNr[i] = in.readInt(); ant[i] = in.readInt(); start[i] = tot; tot += ant[i]; }
                start[nw] = tot;
                lat = new int[tot]; lon = new int[tot];
                for (int i = 0; i < tot; i++) { lat[i] = in.readInt(); lon[i] = in.readInt(); }
                // rutenett: hvert veistykke (punkt i til i+1) i alle celler det kan ligge i
                celler = NLA * NLO;
                int[] cnt = new int[celler + 1];
                for (int pass = 0; pass < 2; pass++) {
                    int[] pos = pass == 1 ? cnt.clone() : null;
                    for (int w = 0; w < nw; w++) for (int i = start[w]; i < start[w + 1] - 1; i++) {
                        int a0 = cLa(Math.min(lat[i], lat[i + 1])), a1 = cLa(Math.max(lat[i], lat[i + 1]));
                        int o0 = cLo(Math.min(lon[i], lon[i + 1])), o1 = cLo(Math.max(lon[i], lon[i + 1]));
                        for (int a = Math.max(0, a0); a <= Math.min(NLA - 1, a1); a++) for (int o = Math.max(0, o0); o <= Math.min(NLO - 1, o1); o++) {
                            int c = a * NLO + o;
                            if (pass == 0) cnt[c + 1]++; else celleSeg[pos[c]++] = i;
                        }
                    }
                    if (pass == 0) { for (int c = 0; c < celler; c++) cnt[c + 1] += cnt[c]; celleSeg = new int[cnt[celler]]; }
                }
                celleStart = cnt;
                klar = true;
            } catch (java.io.FileNotFoundException e) { feil = "ingen kartdata i appen \u2013 velg grense for h\u00e5nd"; }
            catch (Exception e) { feil = "kunne ikke lese kartet"; }
        }
        static int cLa(int la) { return la / 10000 - LA0; }
        static int cLo(int lo) { return lo / 20000 - LO0; }
        int veiFor(int punkt) {   // binaersok: hvilken vei punktet tilhoerer
            int lo = 0, hi = start.length - 2;
            while (lo < hi) { int m = (lo + hi + 1) >>> 1; if (start[m] <= punkt) lo = m; else hi = m - 1; }
            return lo;
        }
        String navnFor(int w) { int n = navnNr[w]; return n >= 0 && n < navn.length ? navn[n] : ""; }
        // naermeste vei innen 30 m (retning teller med naar vi kjoerer)
        int finn(double la, double lo, float br) {
            if (!klar) return -1;
            int a = (int) Math.floor(la * 100) - LA0, o = (int) Math.floor(lo * 50) - LO0;
            double kx = Math.cos(Math.toRadians(la)) * 111320.0, ky = 110540.0;
            double best = 30; int bestW = -1;
            for (int da = -1; da <= 1; da++) for (int dob = -1; dob <= 1; dob++) {
                int aa = a + da, oo = o + dob;
                if (aa < 0 || aa >= NLA || oo < 0 || oo >= NLO) continue;
                int c = aa * NLO + oo;
                for (int k = celleStart[c]; k < celleStart[c + 1]; k++) {
                    int i = celleSeg[k];
                    double x1 = (lon[i] / 1e6 - lo) * kx, y1 = (lat[i] / 1e6 - la) * ky;
                    double x2 = (lon[i + 1] / 1e6 - lo) * kx, y2 = (lat[i + 1] / 1e6 - la) * ky;
                    double dx = x2 - x1, dy = y2 - y1, l2 = dx * dx + dy * dy;
                    double t = l2 > 0 ? Math.max(0, Math.min(1, -(x1 * dx + y1 * dy) / l2)) : 0;
                    double px = x1 + t * dx, py = y1 + t * dy;
                    double d = Math.sqrt(px * px + py * py);
                    if (br >= 0 && l2 > 4) {
                        double sb = Math.toDegrees(Math.atan2(dx, dy));
                        double diff = Math.abs(((sb - br) % 180 + 180) % 180);
                        if (diff > 90) diff = 180 - diff;
                        if (diff > 40) d += 20;
                    }
                    if (d < best) { best = d; bestW = i; }
                }
            }
            return bestW < 0 ? -1 : veiFor(bestW);
        }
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
                    if (port == R4_UT) s5020 = s; else if (port == R4_INN) s5021 = s; else if (port == STROM) s5023 = s; else s5024 = s;
                }
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                String fra = p.getAddress().getHostAddress();
                String t = new String(p.getData(), 0, p.getLength(), Charset.forName("UTF-8")).trim();
                if (port == R4_PC) { r4PcT = System.currentTimeMillis(); if (fra != null) settPc(fra); r4Linje(t, null); continue; }   // 3.1: R4-linjer som PC-en sender videre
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
        boolean viaPc = r4PcT != 0 && System.currentTimeMillis() - r4PcT < 15000;   // 3.1: PC-en sender videre til R4 over USB
        if (bleKlar && !viaPc && (r4UdpT == 0 || System.currentTimeMillis() - r4UdpT > 15000)) { bleSkriv(kmd); if (vis) settMelding("Sendt via Bluetooth: " + kmd); return; }
        startTraad(new Runnable() {
            public void run() {
                try {
                    DatagramSocket s = new DatagramSocket();
                    s.setBroadcast(true);
                    byte[] b = kmd.getBytes("US-ASCII");
                    if (r4Ip != null) try { s.send(new DatagramPacket(b, b.length, InetAddress.getByName(r4Ip), R4_INN)); } catch (Exception ignored) { }
                    for (InetAddress a : kringkast()) try { s.send(new DatagramPacket(b, b.length, a, R4_INN)); } catch (Exception ignored) { }
                    String pc = pcIp; if (pc != null) try { s.send(new DatagramPacket(b, b.length, InetAddress.getByName(pc), PC_KMD)); } catch (Exception ignored) { }
                    s.close();
                } catch (Exception ignored) { }
            }
        });
    }

    // ---------- 3.2: rekorder og 0-100 (maales av seg selv fra stillestaaende) ----------
    void rekHent() {
        rB100 = pref.getFloat("rB100", 0); rB60 = pref.getFloat("rB60", 0); rTopp = pref.getFloat("rTopp", 0);
        rBoost = pref.getFloat("rBoost", 0); rHp = pref.getFloat("rHp", 0);
        snBest = pref.getInt("snBest", 0); treBest = pref.getFloat("treBest", 0); treRoll = pref.getInt("treRoll3", 350);
    }
    void rekLagre() {
        pref.edit().putFloat("rB100", (float) rB100).putFloat("rB60", (float) rB60).putFloat("rTopp", (float) rTopp)
            .putFloat("rBoost", (float) rBoost).putFloat("rHp", (float) rHp).apply();
        rEndret = false; rLagretT = System.currentTimeMillis();
    }
    static String sek(double x) { return String.format(Locale.US, "%.1f", x).replace('.', ','); }
    void rekTikk() {
        long n = System.currentTimeMillis();
        double f = fartNaa();
        if (!Double.isNaN(f)) {
            if (f < 1) { if (aStoppT == 0) aStoppT = n; if (n - aStoppT > 1000 && !aKlar) { aKlar = true; a0T = 0; a60 = false; } }
            else {
                aStoppT = 0;
                if (aKlar && a0T == 0) { a0T = n; a60 = false; }
                if (a0T != 0) {
                    double t = (n - a0T) / 1000.0;
                    if (!a60 && f >= 60) { a60 = true; aSist60 = t; if (rB60 <= 0 || t < rB60) { rB60 = t; rEndret = true; } }
                    if (f >= 100) {
                        aSist100 = t; aKlar = false; a0T = 0;
                        if (rB100 <= 0 || t < rB100) { rB100 = t; rEndret = true; settMelding("NY REKORD 0\u2013100: " + sek(t) + " s!"); }
                        else settMelding("0\u2013100: " + sek(t) + " s  (rekord " + sek(rB100) + " s)");
                    } else if (t > 40 || f < 1) { aKlar = false; a0T = 0; }
                }
            }
            if (f > rTopp && f < 220) { rTopp = f; rEndret = true; }
        }
        if (stromT != 0 && n - stromT < 3000) {
            if (!Double.isNaN(boost) && boost > rBoost && boost < 4) { rBoost = boost; rEndret = true; }
            if (!Double.isNaN(hp) && hp > rHp && hp < 400) { rHp = hp; rEndret = true; }
        }
        if (rEndret && n - rLagretT > 5000) rekLagre();
    }

    // ---------- 3.2: spill (bare naar bilen staar stille) ----------
    boolean staarStille() { double f = fartNaa(); return Double.isNaN(f) || f < 3; }
    void snStart() {
        snLen = 4; for (int i = 0; i < snLen; i++) { snX[i] = 8 - i; snY[i] = SN_H / 2; }
        snDx = snNyDx = 1; snDy = snNyDy = 0; snPoeng = 0; snLever = true; snT = System.currentTimeMillis(); snMat();
    }
    void snMat() {
        for (int k = 0; k < 200; k++) {
            int x = rnd.nextInt(SN_B), y = rnd.nextInt(SN_H); boolean opptatt = false;
            for (int i = 0; i < snLen; i++) if (snX[i] == x && snY[i] == y) { opptatt = true; break; }
            if (!opptatt) { snMatX = x; snMatY = y; return; }
        }
    }
    void spillTikk() {
        long n = System.currentTimeMillis();
        if (!SIDER[side].equals("SPILL")) { snLever = false; return; }
        if (!staarStille()) { snLever = false; treFase = 0; return; }
        if (snLever && n - snT >= Math.max(90, 190 - snPoeng * 3)) {
            snT = n;
            if (snNyDx != -snDx || snNyDy != -snDy) { snDx = snNyDx; snDy = snNyDy; }
            int nx = snX[0] + snDx, ny = snY[0] + snDy;
            boolean dod = nx < 0 || ny < 0 || nx >= SN_B || ny >= SN_H;
            for (int i = 0; i < snLen - 1 && !dod; i++) if (snX[i] == nx && snY[i] == ny) dod = true;
            if (dod) { snLever = false; if (snPoeng > snBest) { snBest = snPoeng; pref.edit().putInt("snBest", snBest).apply(); settMelding("NY REKORD I SNAKE: " + snPoeng); } return; }
            boolean spiser = nx == snMatX && ny == snMatY;
            if (spiser && snLen < snX.length) snLen++;
            for (int i = snLen - 1; i > 0; i--) { snX[i] = snX[i - 1]; snY[i] = snY[i - 1]; }
            snX[0] = nx; snY[0] = ny;
            if (spiser) { snPoeng++; snMat(); }
        }
        // juletre: tre gule med 0,5 s mellom, saa groent (som bracket racing, full tree)
    }
    // 3.4: som paa stripa: reaksjon = (trykk + rollout) - groent. Full tree: 0,5 s fra siste gule til groent.
    void treTrykk() {
        long n = System.currentTimeMillis();
        // 3.6: START = PRE-STAGE, 0,5 s senere STAGE, saa en tilfeldig ventetid 0,5-2,0 s, saa tre gule med 0,500 s mellom og groent
        if (treFase == 0 || treFase == 5) {
            treFase = 1; treT = n; treStage = n + 500; treA1 = treStage + 500 + rnd.nextInt(1501); treGront = treA1 + 1500;
            treRodt = false; treSist = Double.NaN; treEtterGul = Double.NaN; return;
        }
        long gront = treGront;
        double r = (n + treRoll - gront) / 1000.0;
        treEtterGul = (n - (gront - 500)) / 1000.0;
        treSist = r; treFase = 5; treRodt = r < 0;
        String rt = String.format(Locale.US, "%.3f", Math.abs(r)).replace('.', ',');
        if (treRodt) { settMelding("R\u00d8DT LYS! -" + rt + " s"); return; }   // 3.7: rollout 0,350 = perfekt naar du slipper 0,15 s etter siste gule
        if (treBest <= 0 || r < treBest) { treBest = r; pref.edit().putFloat("treBest", (float) r).apply(); settMelding("NY REKORD REAKSJON: " + rt + " s"); }
    }

    // 3.1: liten pakke til PC-en (fartsgrensen)
    void sendPc(final int port, final String t) {
        final String ip = pcIp; if (ip == null) return;
        startTraad(new Runnable() {
            public void run() {
                try { DatagramSocket s = new DatagramSocket(); byte[] b = t.getBytes("UTF-8"); s.send(new DatagramPacket(b, b.length, InetAddress.getByName(ip), port)); s.close(); } catch (Exception ignored) { }
            }
        });
    }
    // 3.9: radioen slaar av vanlig WiFi naar hotspotet (CarPlay) er paa, og husker det etter omstart.
    // Er hotspotet av og WiFi av, slaar appen paa WiFi (eller aapner WiFi-bryteren hvis Android ikke lar appen gjoere det selv).
    long wifiPanelT = 0;
    boolean hotspotPaa(WifiManager w) {
        try { java.lang.reflect.Method m = w.getClass().getMethod("isWifiApEnabled"); return (Boolean) m.invoke(w); } catch (Exception e) { return false; }
    }
    @SuppressWarnings("deprecation")
    void wifiSjekk() {
        try {
            final WifiManager w = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w == null || w.isWifiEnabled() || hotspotPaa(w)) return;
            boolean ok = false;
            try { ok = w.setWifiEnabled(true); } catch (Exception ignored) { }
            settMelding(ok ? "WiFi var av - sl\u00e5r det p\u00e5 (Caravelle-nett)" : "WiFi er av - sl\u00e5 det p\u00e5, s\u00e5 kommer Caravelle-nett");
            ui.postDelayed(new Runnable() { public void run() {
                try {
                    if (w.isWifiEnabled() || hotspotPaa(w)) return;
                    long n = System.currentTimeMillis();
                    if (Build.VERSION.SDK_INT >= 29 && n - wifiPanelT > 600000) { wifiPanelT = n; startActivity(new android.content.Intent(android.provider.Settings.Panel.ACTION_WIFI)); }
                } catch (Exception ignored) { }
            } }, 4000);
        } catch (Exception ignored) { }
    }

    void aapneOverlay() {
        try { startActivity(new android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { }
    }
    boolean autostartOk() { return Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(this); }
    volatile double gpsLat = Double.NaN, gpsLon = Double.NaN;

    void campSjekk() {
        long n = System.currentTimeMillis();
        if (n - campSpurt < 30000) return;
        campSpurt = n;
        send("CAMPING", false);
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

    volatile long tidKorr = 0; volatile boolean tidKjent = false;   // 3.19: radioen tror klokka er 02:00 etter oppstart
    Calendar naaKal() { Calendar k = Calendar.getInstance(); if (tidKorr != 0) k.setTimeInMillis(System.currentTimeMillis() + tidKorr); return k; }
    String wbBuss = ""; long wbBussT = 0;   // 3.18: Webasto-status fra bussen (R4 v33)
    int dslAutoStart = 0;   // 3.17: START sendes en gang til av seg selv hvis varmeren bare vaaknet
    void r4Linje(String t, String fra) {
        { int bi = t.indexOf(">>> WEBASTO BUSS: "); if (bi >= 0) { wbBuss = t.substring(bi + 18).replace("<<<", "").trim(); wbBussT = System.currentTimeMillis(); } }
        if (t.contains("DIESEL START:") && (t.contains("START SENDT, MEN") || t.contains("FORBINDELSEN BRUTT ETTER START")) && dslAutoStart < 1) {
            dslAutoStart++;
            final String kmd = "DIESEL:START";
            ui.postDelayed(new Runnable() { public void run() { send(kmd, true); } }, 3000);
            settMelding("Kinavarmeren v\u00e5knet \u2013 sender START en gang til");
        }
        if (fra == null) r4T = System.currentTimeMillis();
        else if (t.contains(">>>") || t.startsWith("KUPETEMP") || t.startsWith("UTETEMP")) settR4(fra);
        long n = System.currentTimeMillis();
        { int ci = t.indexOf(">>> CAMPING: "); if (ci >= 0) { String x = t.substring(ci + 13).replace("<<<", "").trim(); campTxt = x; campPaa = x.startsWith("PAA"); campT = n; } }
        synchronized (laas) {
            Matcher m;
            if ((m = P_KM.matcher(t)).find()) {
                odo = tall(m.group(1)); tripp = tall(m.group(2)); dag = tall(m.group(3)); tankKm = tall(m.group(4)); fartR4 = tall(m.group(5));
                trippTid = Long.parseLong(m.group(6)); dagTid = Long.parseLong(m.group(7)); kmT = n;
                if (n - stromT > 3000) leggTilGraf((float) fartR4, Float.NaN, Float.NaN, Float.NaN);
            } else if ((m = P_LIV.matcher(t)).find()) {
                if (m.group(3).equals("TENNING") && !"TENNING".equals(nokkel) && !"?".equals(nokkel)) velkomstT = n;   // 3.2: velkomst naar tenningen kommer paa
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
                kv = jd(o, "kv"); lpm = jd(o, "lpm"); lpmSnitt = jd(o, "lpmSnitt"); last = jd(o, "last"); gl = jd(o, "gl");
                { double pt = jd(o, "t"); if (!Double.isNaN(pt) && pt > 1.7e12) { long kr = (long) pt - System.currentTimeMillis(); tidKorr = Math.abs(kr) > 90000 ? kr : 0; tidKjent = true; } }   // 3.19: PC-ens klokke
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
    // 3.0: svart, hvite tall og oransje detaljer - i stil med Himalayan 450
    static final int BG = Color.BLACK, KORT = Color.rgb(11, 11, 11), KANT = Color.rgb(42, 42, 42),
            TEKST = Color.rgb(244, 244, 244), DEMP = Color.rgb(166, 166, 166), BLAA = Color.rgb(90, 169, 255),
            GRONN = Color.rgb(61, 220, 132), GUL = Color.rgb(255, 181, 107), ORANSJE = Color.rgb(255, 138, 31),
            ROED = Color.rgb(255, 82, 70), GULL = Color.rgb(255, 138, 31), NOYTRAL = Color.rgb(70, 70, 70);
    static final Typeface TF = Typeface.create("sans-serif-condensed", Typeface.NORMAL), TFB = Typeface.create("sans-serif-condensed", Typeface.BOLD);

    class Knapp { RectF r; String a; Knapp(RectF r, String a) { this.r = r; this.a = a; } }

    class Tavle extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Knapp> knapper = new ArrayList<>();
        String trykket = ""; long trykketT = 0;
        RectF trykkLys = null; long trykkLysT = 0;
        class GkH { float x, y, x0, x1; int g, i; GkH(float x, float y, float x0, float x1, int g, int i) { this.x = x; this.y = y; this.x0 = x0; this.x1 = x1; this.g = g; this.i = i; } }
        final List<GkH> gkH = new ArrayList<>(); GkH gkDrag = null;
        float s = 1f, W, H;

        Tavle(Context c) { super(c); }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (gkApen) {   // 3.14: dra punktene i girkartet sidelengs
                int act = e.getActionMasked(); float x = e.getX(), y = e.getY();
                if (act == MotionEvent.ACTION_DOWN) {
                    gkDrag = null; float best = 34 * s;
                    for (GkH h : gkH) { float d = (float) Math.hypot(x - h.x, y - h.y); if (d < best) { best = d; gkDrag = h; } }
                    return true;
                }
                if (act == MotionEvent.ACTION_MOVE && gkDrag != null) {
                    float k = (x - gkDrag.x0) / (gkDrag.x1 - gkDrag.x0);
                    int rpmNy = Math.round((GK_RMIN + k * (GK_RMAX - GK_RMIN)) / 25f) * 25;
                    rpmNy = Math.max(GK_RMIN, Math.min(GK_RMAX, rpmNy));
                    girK[gkDrag.g - 1][gkDrag.i] = rpmNy - GK_PROF[gkMod][gkDrag.i];
                    invalidate(); return true;
                }
                if (act == MotionEvent.ACTION_UP && gkDrag != null) { gkDrag = null; gkLagre(); invalidate(); return true; }
            }
            if (e.getAction() == MotionEvent.ACTION_DOWN) {   // 3.18: knappen lyser med en gang fingeren treffer
                for (int i = knapper.size() - 1; i >= 0; i--) {
                    Knapp k = knapper.get(i);
                    if (k.r.contains(e.getX(), e.getY())) { trykkLys = k.r; trykkLysT = System.currentTimeMillis(); invalidate(); break; }
                }
                return true;
            }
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
                if (gkApen) girkart(c); else if (skarApen) skar(c); else
                switch (SIDER[side]) {
                    case "LIVE": live(c); break;
                    case "KJ\u00d8R": kjor(c); break;
                    case "\u00d8VELSE": ovelse(c); break;
                    case "TUR": tur(c); break;
                    case "VARMER": varmer(c); break;
                    case "TIMER": timer(c); break;
                    case "BIL": bil(c); break;
                    case "GRAF": graf(c); break;
                    case "REKORD": rekord(c); break;
                    case "SPILL": spillSide(c); break;
                    default: status(c);
                }
                long n = System.currentTimeMillis();
                if (trykkLys != null && n - trykkLysT < 450) {   // 3.18: lys paa knappen du trykket
                    int a = (int) (110 * (1 - (n - trykkLysT) / 450f));
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(a, 255, 255, 255)); c.drawRoundRect(trykkLys, 14 * s, 14 * s, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * s); p.setColor(Color.argb(Math.min(255, a * 2 + 40), 255, 255, 255)); c.drawRoundRect(trykkLys, 14 * s, 14 * s, p);
                    postInvalidateDelayed(30);
                }
                if (velkomstT != 0 && n - velkomstT < 7000) velkomst(c);   // 3.2
                if (!melding.isEmpty() && n - meldingT < 5000) {
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(235, 26, 26, 26));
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
            p.setTypeface(fet ? TFB : TF);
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
            p.setTextSize(stor * s); p.setTypeface(TFB);
            float bv = p.measureText(verdi);
            tekst(c, enhet, r.left + 14 * s + bv, r.top + 18 * s + stor * s, 13, DEMP, Paint.Align.LEFT, false);
            if (sub != null) tekst(c, sub, r.left + 10 * s, r.bottom - 8 * s, 12, DEMP, Paint.Align.LEFT, false);
            if (handl != null) knapper.add(new Knapp(r, handl));
        }

        void knapp(Canvas c, RectF r, String t, int farge, String handl) {
            if (farge == BLAA) farge = NOYTRAL;
            boolean hit = handl.equals(trykket) && System.currentTimeMillis() - trykketT < 700;
            p.setStyle(Paint.Style.FILL);
            p.setColor(hit ? farge : Color.argb(255, Color.red(farge) / 7, Color.green(farge) / 7, Color.blue(farge) / 7));
            c.drawRoundRect(r, 14 * s, 14 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f * s); p.setColor(hit ? Color.WHITE : farge);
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
            p.setStrokeWidth(r * 0.09f); p.setColor(Color.rgb(27, 27, 27)); c.drawArc(o, 135, 270, false, p);
            if (rodFra < max) {
                float a0 = (float) ((rodFra - min) / (max - min) * 270);
                p.setColor(Color.argb(150, 255, 40, 50)); c.drawArc(o, 135 + a0, 270 - a0, false, p);
            }
            if (!Double.isNaN(val)) {
                double k = Math.max(0, Math.min(1, (val - min) / (max - min)));
                int farge = k < 0.85 ? ORANSJE : ROED;
                p.setColor(farge); p.setStrokeWidth(r * 0.09f);
                c.drawArc(o, 135, (float) (k * 270), false, p);
                double ang = Math.toRadians(135 + k * 270);
                p.setStrokeWidth(r * 0.05f); p.setColor(ROED);
                c.drawLine(cx + (float) Math.cos(ang) * r * 0.25f, cy + (float) Math.sin(ang) * r * 0.25f,
                        cx + (float) Math.cos(ang) * r * 0.86f, cy + (float) Math.sin(ang) * r * 0.86f, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(40, 40, 40)); c.drawCircle(cx, cy, r * 0.08f, p);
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

        // ----- KJOER (3.0: stor rund fartsmaaler, gir under, fliser paa sidene) -----
        void topplinje(Canvas c, String midt) {
            Calendar k = naaKal();   // 3.19
            tekst(c, String.format(Locale.US, "%02d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE)), 22 * s, 34 * s, 30, GULL, Paint.Align.LEFT, true);   // 3.1: storre klokke
            if (midt != null) tekst(c, midt, W / 2, 28 * s, 14, ORANSJE, Paint.Align.CENTER, true);
            float x = W - 22 * s;
            String u = Double.isNaN(ute) ? "" : "ute " + fmt(ute, 0) + "\u00b0";
            if (!u.isEmpty()) { tekst(c, u, x, 28 * s, 15, DEMP, Paint.Align.RIGHT, false); p.setTextSize(15 * s); x -= p.measureText(u) + 22 * s; }
            if (!Double.isNaN(ute) && ute <= 3 && ute > -40) { String is = "\u2744 MULIG GLATT"; tekst(c, is, x, 28 * s, 15, BLAA, Paint.Align.RIGHT, true); p.setTextSize(15 * s); x -= p.measureText(is) + 22 * s; }   // 3.2: isvarsel
            String[] nv = { "PC", "BLUETOOTH", "R4" };
            boolean[] ok = { fersk(stromT, 5000) || fersk(pcT, 30000), bleKlar || fersk(r4PcT, 15000), fersk(r4T, 30000) };   // 3.2: blaa ogsaa naar PC-broen gjoer jobben
            int[] fa = { GRONN, BLAA, GRONN };
            for (int i = 0; i < 3; i++) {
                p.setTypeface(TF); p.setTextSize(14 * s);
                float w = p.measureText(nv[i]);
                tekst(c, nv[i], x, 28 * s, 14, DEMP, Paint.Align.RIGHT, false);
                p.setStyle(Paint.Style.FILL); p.setColor(ok[i] ? fa[i] : Color.rgb(90, 40, 36));
                c.drawCircle(x - w - 9 * s, 23 * s, 4 * s, p);
                x -= w + 30 * s;
            }
            p.setColor(Color.rgb(28, 28, 28)); c.drawRect(0, 44 * s, W, 45 * s, p);
        }

        void flis3(Canvas c, RectF r, String lab, String val, String enh, String sub, double bar, int barFarge) {
            kort(c, r, KANT);
            tekst(c, lab, r.left + 18 * s, r.top + 24 * s, 13, DEMP, Paint.Align.LEFT, true);
            float st = Math.min(52, r.height() / s * 0.42f);
            tekst(c, val, r.left + 18 * s, r.top + 26 * s + st * s * 0.92f, st, TEKST, Paint.Align.LEFT, true);
            p.setTextSize(st * s); p.setTypeface(TFB);
            tekst(c, enh, r.left + 22 * s + p.measureText(val), r.top + 26 * s + st * s * 0.92f, 17, DEMP, Paint.Align.LEFT, false);
            if (!Double.isNaN(bar)) {
                float y = r.bottom - 16 * s;
                p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(30, 30, 30));
                c.drawRoundRect(new RectF(r.left + 18 * s, y, r.right - 18 * s, y + 6 * s), 3 * s, 3 * s, p);
                p.setColor(barFarge);
                c.drawRoundRect(new RectF(r.left + 18 * s, y, r.left + 18 * s + (float) Math.max(0, Math.min(1, bar)) * (r.width() - 36 * s), y + 6 * s), 3 * s, 3 * s, p);
            } else if (sub != null) tekst(c, sub, r.left + 18 * s, r.bottom - 12 * s, 15, DEMP, Paint.Align.LEFT, false);
        }

        void kjor(Canvas c) {
            topplinje(c, null);
            float top = 56 * s, bunn = H - 12 * s;
            float colW = Math.min(200 * s, W * 0.21f);
            float hh = (bunn - top - 28 * s) / 3f;
            String[] lab = { "TURBO", "EFFEKT", "FORBRUK" };
            for (int i = 0; i < 3; i++) {
                RectF r = new RectF(18 * s, top + i * (hh + 14 * s), 18 * s + colW, top + i * (hh + 14 * s) + hh);
                if (i == 0) flis3(c, r, lab[i], fmt(boost, 2), " bar", null, Double.isNaN(boost) ? Double.NaN : boost / 2.0, boost >= 1.2 ? ROED : ORANSJE);
                else if (i == 1) flis3(c, r, lab[i], fmt(hp, 0), " hk", Double.isNaN(nm) ? null : fmt(nm, 0) + " Nm", Double.NaN, 0);
                else flis3(c, r, lab[i], fmt(lpm, 2), " l/mil", Double.isNaN(lpmSnitt) ? null : "snitt " + fmt(lpmSnitt, 2), Double.NaN, 0);
            }
            for (int i = 0; i < 3; i++) {
                RectF r = new RectF(W - 18 * s - colW, top + i * (hh + 14 * s), W - 18 * s, top + i * (hh + 14 * s) + hh);
                if (i == 0) flis3(c, r, "KJ\u00d8LEVANN", fmt(Double.isNaN(kv) ? vann : kv, 0), "\u00b0", null, Double.NaN, 0);
                else if (i == 1) flis3(c, r, "TUR", fmt(tripp, 1), " km", Double.isNaN(dag) ? null : "i dag " + fmt(dag, 0) + " km", Double.NaN, 0);
                else flis3(c, r, "REKKEVIDDE", fmt(tankRekk, 0), " km", Double.isNaN(tankL) ? null : fmt(tankL, 0) + " L igjen", Double.NaN, 0);
            }
            float l = 18 * s + colW + 16 * s, rr = W - 18 * s - colW - 16 * s;
            float cx = (l + rr) / 2f, avail = Math.min(rr - l, bunn - top);
            float rad = avail * 0.44f, cy = top + rad + 14 * s;
            RectF o = new RectF(cx - rad, cy - rad, cx + rad, cy + rad);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(rad * 0.11f);
            p.setColor(Color.rgb(27, 27, 27)); c.drawArc(o, 135, 270, false, p);
            double rp = turtall();
            if (!Double.isNaN(rp)) {
                double k = Math.max(0, Math.min(1, rp / 5000.0));
                p.setColor(rp >= 3000 ? ROED : ORANSJE); c.drawArc(o, 135, (float) (k * 270), false, p);
            }
            p.setStrokeCap(Paint.Cap.BUTT);
            for (int i = 0; i <= 5; i++) {
                double a = Math.toRadians(135 + i * 54);
                tekst(c, "" + i, cx + (float) Math.cos(a) * rad * 0.8f, cy + (float) Math.sin(a) * rad * 0.8f + 6 * s, 16, Color.rgb(110, 110, 110), Paint.Align.CENTER, false);
            }
            tekst(c, "KM/T", cx, cy - rad * 0.42f, 15, DEMP, Paint.Align.CENTER, true);
            tekst(c, fmt(fart(), 0), cx, cy + rad * 0.22f, rad * 0.62f / s, TEKST, Paint.Align.CENTER, true);
            tekst(c, Double.isNaN(rp) ? "" : fmt(rp, 0) + " o/min", cx, cy + rad * 0.44f, 20, Color.rgb(181, 181, 181), Paint.Align.CENTER, false);
            float gs = 64 * s, gy = Math.min(bunn - gs, cy + rad * 0.62f);
            RectF gr = new RectF(cx - gs - 6 * s, gy, cx - 6 * s, gy + gs);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(ORANSJE);
            c.drawRoundRect(gr, 16 * s, 16 * s, p);
            tekst(c, gear.isEmpty() ? "\u2013" : gear, gr.centerX(), gr.centerY() + 15 * s, 42, ORANSJE, Paint.Align.CENTER, true);
            tekst(c, "GIR", cx + 8 * s, gy + 24 * s, 15, DEMP, Paint.Align.LEFT, false);
            tekst(c, ghost.isEmpty() ? "" : "\u2192 " + ghost + " n\u00e5", cx + 8 * s, gy + 48 * s, 20, TEKST, Paint.Align.LEFT, true);
            if (!fersk(stromT, 3000)) tekst(c, "Ingen live-data fra PC-en", cx, top + 4 * s, 14, GUL, Paint.Align.CENTER, false);
        }

        void stolpe(Canvas c, RectF r, String lab, double val, double min, double max, double rod, int des, String enh) {
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(26, 26, 26)); c.drawRoundRect(r, 8 * s, 8 * s, p);
            float x0 = r.left + 120 * s, x1 = r.right - 140 * s;
            if (!Double.isNaN(val)) {
                double k = Math.max(0, Math.min(1, (val - min) / (max - min)));
                p.setColor(val >= rod ? ROED : ORANSJE);
                c.drawRoundRect(new RectF(x0, r.top + 5 * s, x0 + (float) k * (x1 - x0), r.bottom - 5 * s), 5 * s, 5 * s, p);
            }
            tekst(c, lab, r.left + 10 * s, r.centerY() + 6 * s, 15, DEMP, Paint.Align.LEFT, true);
            tekst(c, fmt(val, des) + " " + enh, r.right - 10 * s, r.centerY() + 7 * s, 18, TEKST, Paint.Align.RIGHT, true);
        }

        // ----- OVELSESKJOERING (3.0) -----
        void ovelse(Canvas c) {
            String dagTxt = "i dag " + (int) (ovDagSek / 60) + " min \u00b7 " + fmt(ovDagKm, 0) + " km";
            topplinje(c, "\u00d8VELSESKJ\u00d8RING");
            long nn = System.currentTimeMillis();
            float top = 58 * s, bunn = H - 12 * s;
            float hoyreW = Math.min(300 * s, W * 0.3f), gx0 = 18 * s, gx1 = 18 * s + hoyreW, mx0 = gx1 + 22 * s, mx1 = W - 18 * s;   // 3.14: giret til venstre
            double f = fart();
            int g = ovGrense;
            boolean frist = nn < ovFristT;
            // skilt (3.18: trykk paa skiltet for aa velge grense)
            float sk = Math.min(150 * s, (bunn - top) * 0.34f), sx = mx0 + sk / 2, sy = top + sk / 2 + 6 * s;
            boolean blink = frist && (nn / 300) % 2 == 0;
            if (g > 0) {
                p.setStyle(Paint.Style.FILL); p.setColor(blink ? Color.rgb(255, 230, 120) : Color.WHITE); c.drawCircle(sx, sy, sk / 2, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(sk * 0.085f); p.setColor(Color.rgb(232, 72, 60)); c.drawCircle(sx, sy, sk / 2 - sk * 0.045f, p);
                tekst(c, "" + g, sx, sy + sk * 0.17f, sk * 0.48f / s, Color.rgb(17, 17, 17), Paint.Align.CENTER, true);
            } else {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * s); p.setColor(KANT); c.drawCircle(sx, sy, sk / 2, p);
                tekst(c, "?", sx, sy + sk * 0.17f, sk * 0.48f / s, DEMP, Paint.Align.CENTER, true);
            }
            knapper.add(new Knapp(new RectF(sx - sk / 2, sy - sk / 2, sx + sk / 2, sy + sk / 2), "OVSKILT"));
            boolean autoOk = ovAuto && ovAutoGrense > 0;
            tekst(c, frist ? "NY GRENSE \u2013 10 S" : (ovAuto ? (autoOk ? "\u25cf AUTO" : "AUTO \u00b7 venter") : "MANUELL"), sx, sy + sk / 2 + 18 * s, 12, frist ? GUL : (autoOk ? GRONN : GUL), Paint.Align.CENTER, true);
            // fart
            int over = (g > 0 && !Double.isNaN(f)) ? (int) Math.round(f - g) : -99;
            int farge = g <= 0 || Double.isNaN(f) ? TEKST : (over <= 0 ? GRONN : (over <= 5 ? ORANSJE : ROED));
            String txt = g <= 0 ? "TRYKK P\u00c5 SKILTET" : (Double.isNaN(f) ? "VENTER P\u00c5 FART" : (over <= 0 ? "GODT \u2013 UNDER GRENSA" : (over <= 5 ? "LITT OVER \u2013 SLAKK AV" : "FOR FORT")));
            float skW = Math.min(230 * s, (mx1 - mx0) * 0.33f);
            float fx = mx0 + sk + 26 * s, fxe = mx1 - skW - 16 * s;
            tekst(c, "FART", fx, top + 18 * s, 15, DEMP, Paint.Align.LEFT, true);
            float fs = Math.min(sk * 1.2f, (fxe - fx) * 0.6f);
            tekst(c, fmt(f, 0), fx - 6 * s, top + 18 * s + fs * 0.88f, fs / s, farge, Paint.Align.LEFT, true);
            tekst(c, txt, fx, top + 18 * s + fs * 0.88f + 28 * s, 19, farge, Paint.Align.LEFT, true);
            String vei = ovAutoGrense > 0 ? (ovVei.isEmpty() ? "grense fra kartet" : ovVei) : (ovFg.klar ? (gpsT != 0 && nn - gpsT > 6000 ? "mistet GPS for " + siden(gpsT) : (ovGps ? "fant ikke veien i kartet" : "venter p\u00e5 GPS")) : (ovFg.feil.isEmpty() ? "laster kart ..." : ovFg.feil));
            tekst(c, ovAuto ? vei : "valgt for h\u00e5nd", fx, top + 18 * s + fs * 0.88f + 50 * s, 14, DEMP, Paint.Align.LEFT, false);
            // skaar (3.18: stor, trykk for SKAAR-siden)
            RectF sr = new RectF(mx1 - skW, top, mx1, top + sk + 30 * s);
            int pg = ovPoeng();
            kort(c, sr, pg >= 0 ? GRONN : ROED);
            tekst(c, "SK\u00c5R", sr.left + 16 * s, sr.top + 24 * s, 14, DEMP, Paint.Align.LEFT, true);
            tekst(c, "trykk for detaljer", sr.right - 14 * s, sr.top + 24 * s, 11, DEMP, Paint.Align.RIGHT, false);
            float ps = Math.min(sr.height() * 0.5f, sr.width() * 0.36f);
            tekst(c, "" + pg, sr.centerX(), sr.top + 34 * s + ps * 0.95f, ps / s, pg >= 0 ? GRONN : ROED, Paint.Align.CENTER, true);
            tekst(c, "poeng denne \u00f8kta", sr.centerX(), sr.bottom - 12 * s, 12, DEMP, Paint.Align.CENTER, false);
            knapper.add(new Knapp(sr, "OVSKAR"));
            // siste hendelse
            float hy = sr.bottom + 46 * s;
            if (!ovHend.isEmpty() && nn - ovHendT < 6000) {
                boolean plus = ovHend.startsWith("+");
                tekst(c, ovHend, (mx0 + mx1) / 2, hy, 30, plus ? GRONN : ROED, Paint.Align.CENTER, true);
            }
            // turtall
            RectF tr = new RectF(mx0, bunn - 74 * s, mx1, bunn);
            kort(c, tr, KANT);
            double rp = turtall();
            tekst(c, "TURTALL", tr.left + 16 * s, tr.top + 22 * s, 13, DEMP, Paint.Align.LEFT, true);
            tekst(c, Double.isNaN(rp) ? "\u2013" : fmt(rp, 0) + " o/min", tr.right - 16 * s, tr.top + 22 * s, 15, TEKST, Paint.Align.RIGHT, true);
            float bx0 = tr.left + 16 * s, bx1 = tr.right - 16 * s, by0 = tr.top + 34 * s, by1 = by0 + 16 * s;
            p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(26, 26, 26)); c.drawRoundRect(new RectF(bx0, by0, bx1, by1), 8 * s, 8 * s, p);
            p.setColor(Color.rgb(18, 57, 31)); c.drawRect(bx0 + (bx1 - bx0) * 1500f / 4000f, by0, bx0 + (bx1 - bx0) * 2500f / 4000f, by1, p);
            if (!Double.isNaN(rp)) {
                float k = (float) Math.max(0, Math.min(1, rp / 4000.0));
                p.setColor(rp > 3000 ? ROED : (rp > 2500 ? ORANSJE : (rp >= 1500 ? GRONN : Color.rgb(120, 120, 120))));
                c.drawRoundRect(new RectF(bx0, by0, bx0 + k * (bx1 - bx0), by1), 8 * s, 8 * s, p);
            }
            tekst(c, "gr\u00f8nt felt 1 500\u20132 500", (bx0 + bx1) / 2, by1 + 16 * s, 13, GRONN, Paint.Align.CENTER, false);
            tekst(c, "Fartsgrenser \u00a9 OpenStreetMap-bidragsytere", tr.right - 16 * s, by1 + 16 * s, 11, Color.rgb(90, 90, 90), Paint.Align.RIGHT, false);
            tekst(c, dagTxt + " \u00b7 denne \u00f8kta " + (int) (ovOktSek / 60) + " min \u00b7 " + fmt(ovOktKm, 1) + " km", mx1, bunn - 74 * s - 10 * s, 14, DEMP, Paint.Align.RIGHT, false);
            // gir
            float gb = bunn - 56 * s - 12 * s;
            RectF gk = new RectF(gx0, top, gx1, gb);
            String[] rad = girRaad();
            boolean raad = !rad[1].isEmpty();
            p.setStyle(Paint.Style.FILL); p.setColor(raad ? Color.rgb(20, 11, 4) : KORT); c.drawRoundRect(gk, 24 * s, 24 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(raad ? ORANSJE : KANT); c.drawRoundRect(gk, 24 * s, 24 * s, p);
            tekst(c, "GIR", gk.centerX(), gk.top + 30 * s, 16, GUL, Paint.Align.CENTER, true);
            knapper.add(new Knapp(gk, "GIRKART"));   // 3.14: trykk paa giret = girkartet
            tekst(c, "trykk for girkart", gk.centerX(), gk.top + 48 * s, 11, DEMP, Paint.Align.CENTER, false);
            float gsz = Math.min(gk.height() * 0.5f, gk.width() * 0.6f);
            tekst(c, gear.isEmpty() ? "\u2013" : gear, gk.centerX(), gk.top + 50 * s + gsz * 0.86f, gsz / s, TEKST, Paint.Align.CENTER, true);
            {   // 3.16: spoekelsesgir ved siden av hovedgiret - til hoeyre for opp, til venstre for ned
                int gi2 = -1, gh2 = -1;
                try { gi2 = Integer.parseInt(gear.trim()); } catch (Exception ignored) { }
                try { gh2 = Integer.parseInt(ghost.trim()); } catch (Exception ignored) { }
                if (gh2 < 1 && rad[1].startsWith("\u2191") && gi2 > 0) gh2 = gi2 + 1;
                if (gh2 < 1 && rad[1].startsWith("\u2193") && gi2 > 1) gh2 = gi2 - 1;
                if (gi2 > 0 && gh2 > 0 && gh2 != gi2) {
                    float gs2 = gsz * 0.55f, gy = gk.top + 50 * s + gsz * 0.86f;
                    float gxp = gh2 > gi2 ? gk.right - (gk.right - gk.centerX()) * 0.28f : gk.left + (gk.centerX() - gk.left) * 0.28f;
                    int pulse = 70 + (int) (50 * Math.abs(Math.sin(nn / 400.0)));
                    tekst(c, "" + gh2, gxp, gy - gsz * 0.12f, gs2 / s, Color.argb(pulse, 255, 255, 255), Paint.Align.CENTER, true);
                    tekst(c, gh2 > gi2 ? "\u203a" : "\u2039", gh2 > gi2 ? gxp - gs2 * 0.55f : gxp + gs2 * 0.55f, gy - gsz * 0.2f, gs2 * 0.5f / s, Color.argb(pulse, 240, 160, 60), Paint.Align.CENTER, true);
                }
            }
            tekst(c, rad[1], gk.centerX(), gk.bottom - 44 * s, 26, ORANSJE, Paint.Align.CENTER, true);
            tekst(c, rad[2], gk.centerX(), gk.bottom - 18 * s, 15, Color.rgb(201, 201, 201), Paint.Align.CENTER, false);
            knapp(c, new RectF(gx0, bunn - 56 * s, gx1, bunn), "START NY \u00d8KT", GRONN, "OVNY");
            // meny for fartsgrense (3.18)
            if (skiltMeny) {
                RectF m = new RectF(mx0 - 8 * s, sy + sk / 2 + 28 * s, mx1, sy + sk / 2 + 28 * s + 64 * s);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(12, 12, 12)); c.drawRoundRect(m, 14 * s, 14 * s, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(GULL); c.drawRoundRect(m, 14 * s, 14 * s, p);
                int[] gr = { 30, 40, 50, 60, 70, 80, 90, 110 };
                float bw = (m.width() - 16 * s - 8 * 6 * s) / 9f;
                for (int i = 0; i < gr.length; i++) valg(c, new RectF(m.left + 8 * s + i * (bw + 6 * s), m.top + 8 * s, m.left + 8 * s + i * (bw + 6 * s) + bw, m.bottom - 8 * s), "" + gr[i], !ovAuto && g == gr[i], "OVG:" + gr[i]);
                valg(c, new RectF(m.left + 8 * s + 8 * (bw + 6 * s), m.top + 8 * s, m.left + 8 * s + 8 * (bw + 6 * s) + bw, m.bottom - 8 * s), "AUTO", ovAuto, "OVG:AUTO");
            }
        }

        // ----- SKAAR (3.18) -----
        void skar(Canvas c) {
            tekst(c, "SK\u00c5R \u00b7 \u00d8VELSESKJ\u00d8RING", 16 * s, 34 * s, 22, GULL, Paint.Align.LEFT, true);
            int pg = ovPoeng();
            tekst(c, pg + " poeng", W - 16 * s, 36 * s, 26, pg >= 0 ? GRONN : ROED, Paint.Align.RIGHT, true);
            float top = 56 * s, bunn = H - 10 * s, lw = W * 0.6f;
            String[][] rader = {
                { "MYKE STARTER", ovMyke + " av " + ovStarter, "" + (ovMyke * 3), "+3 hver" },
                { "ROLIGE STOPP", "" + ovRolig, "" + (ovRolig * 2), "+2 hver" },
                { "GIRFORSLAG FULGT", "" + ovGirOk, "" + (ovGirOk * 2), "+2 hver" },
                { "RIKTIG TURTALL OG FART", (int) (ovGronnSek / 60) + " min", "" + (int) (ovGronnSek / 60), "+1 per min" },
                { "HARDE BREMSINGER", "" + ovHard, "" + (-ovHard * 10), "\u221210 hver" },
                { "KVELT MOTOR", "" + ovKvelt, "" + (-ovKvelt * 5), "\u22125 hver" },
                { "H\u00d8YT TURTALL", "" + ovTurt, "" + (-ovTurt * 5), "\u22125 hver" },
                { "OVER FARTSGRENSA", (int) ovFortSek + " s", "" + (-(int) (ovFortSek / 5)), "\u22121 per 5 s" } };
            float rh = (bunn - top - 60 * s) / rader.length;
            int maks = 1; for (String[] r : rader) maks = Math.max(maks, Math.abs(Integer.parseInt(r[2])));
            for (int i = 0; i < rader.length; i++) {
                float y = top + i * rh;
                RectF r = new RectF(16 * s, y, lw, y + rh - 6 * s);
                kort(c, r, KANT);
                int v = Integer.parseInt(rader[i][2]);
                tekst(c, rader[i][0], r.left + 12 * s, r.centerY() - 2 * s, 14, TEKST, Paint.Align.LEFT, true);
                tekst(c, rader[i][3], r.left + 12 * s, r.centerY() + 14 * s, 11, DEMP, Paint.Align.LEFT, false);
                tekst(c, rader[i][1], r.left + r.width() * 0.52f, r.centerY() + 6 * s, 16, TEKST, Paint.Align.RIGHT, true);
                float b0 = r.left + r.width() * 0.56f, b1 = r.right - 70 * s;
                p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(26, 26, 26)); c.drawRoundRect(new RectF(b0, r.centerY() - 6 * s, b1, r.centerY() + 6 * s), 6 * s, 6 * s, p);
                if (v != 0) { p.setColor(v > 0 ? GRONN : ROED); c.drawRoundRect(new RectF(b0, r.centerY() - 6 * s, b0 + (b1 - b0) * Math.abs(v) / (float) maks, r.centerY() + 6 * s), 6 * s, 6 * s, p); }
                tekst(c, (v > 0 ? "+" : "") + v, r.right - 12 * s, r.centerY() + 6 * s, 18, v > 0 ? GRONN : (v < 0 ? ROED : DEMP), Paint.Align.RIGHT, true);
            }
            tekst(c, (int) (ovOktSek / 60) + " min \u00b7 " + fmt(ovOktKm, 1) + " km denne \u00f8kta", 16 * s, bunn - 34 * s, 14, DEMP, Paint.Align.LEFT, false);
            // hoeyre: beste og siste oekter
            float hx = lw + 16 * s;
            RectF hb = new RectF(hx, top, W - 16 * s, bunn - 140 * s);
            kort(c, hb, KANT);
            int best = pref.getInt("ovBest", Integer.MIN_VALUE);
            tekst(c, "BESTE \u00d8KT", hb.left + 14 * s, hb.top + 24 * s, 13, DEMP, Paint.Align.LEFT, true);
            tekst(c, best == Integer.MIN_VALUE ? "\u2013" : best + " poeng", hb.right - 14 * s, hb.top + 24 * s, 16, GULL, Paint.Align.RIGHT, true);
            tekst(c, "SISTE \u00d8KTER", hb.left + 14 * s, hb.top + 52 * s, 13, DEMP, Paint.Align.LEFT, true);
            String ark = pref.getString("ovArkiv", "");
            String[] dl = ark.isEmpty() ? new String[0] : ark.split(";");
            float ly = hb.top + 76 * s;
            if (dl.length == 0) tekst(c, "ingen enn\u00e5 \u2013 START NY \u00d8KT lagrer \u00f8kta", hb.left + 14 * s, ly, 12, DEMP, Paint.Align.LEFT, false);
            for (int i = 0; i < dl.length && ly < hb.bottom - 8 * s; i++, ly += 24 * s) {
                String[] x = dl[i].split("\\|");
                if (x.length < 4) continue;
                tekst(c, x[0], hb.left + 14 * s, ly, 13, TEKST, Paint.Align.LEFT, false);
                tekst(c, x[1] + " km \u00b7 " + x[2] + " min", hb.left + hb.width() * 0.62f, ly, 12, DEMP, Paint.Align.RIGHT, false);
                tekst(c, x[3], hb.right - 14 * s, ly, 14, TEKST, Paint.Align.RIGHT, true);
            }
            float bw = (W - 16 * s - hx - 8 * s) / 2, by = bunn - 128 * s, bh = 56 * s;
            knapp(c, new RectF(hx, by, hx + bw, by + bh), "KOBLE TIL MOBIL", BLAA, "QR");
            knapp(c, new RectF(hx + bw + 8 * s, by, W - 16 * s, by + bh), "START NY \u00d8KT", GRONN, "OVNY");
            knapp(c, new RectF(hx, by + bh + 8 * s, W - 16 * s, bunn), "LUKK", GULL, "SKARLUKK");
            if (qrApen) qr(c);
        }

        android.graphics.Bitmap qrWifi = null, qrApp = null;
        void qr(Canvas c) {
            try {
                if (qrWifi == null) qrWifi = android.graphics.BitmapFactory.decodeStream(getAssets().open("qr_wifi.png"));
                if (qrApp == null) qrApp = android.graphics.BitmapFactory.decodeStream(getAssets().open("qr_app.png"));
            } catch (Exception ignored) { }
            p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(245, 0, 0, 0)); c.drawRect(0, 0, W, H, p);
            float q = Math.min(H - 140 * s, W * 0.36f), y0 = 70 * s;
            float x1 = W * 0.27f - q / 2, x2 = W * 0.73f - q / 2;
            p.setFilterBitmap(false);
            if (qrWifi != null) c.drawBitmap(qrWifi, null, new RectF(x1, y0, x1 + q, y0 + q), p);
            if (qrApp != null) c.drawBitmap(qrApp, null, new RectF(x2, y0, x2 + q, y0 + q), p);
            tekst(c, "1. SKANN: KOBLE TIL CARAVELLE-NETT", W * 0.27f, y0 - 18 * s, 16, GULL, Paint.Align.CENTER, true);
            tekst(c, "2. SKANN: LAST NED MOBILAPPEN", W * 0.73f, y0 - 18 * s, 16, GULL, Paint.Align.CENTER, true);
            tekst(c, "kameraet p\u00e5 telefonen kobler til uten passord", W * 0.27f, y0 + q + 24 * s, 13, DEMP, Paint.Align.CENTER, false);
            tekst(c, "virker n\u00e5r mobilappen er lagt p\u00e5 PC-en i bilen", W * 0.73f, y0 + q + 24 * s, 13, DEMP, Paint.Align.CENTER, false);
            knapp(c, new RectF(W / 2 - 110 * s, H - 64 * s, W / 2 + 110 * s, H - 12 * s), "LUKK", GULL, "QRLUKK");
        }

        // ----- GIRKART (3.14) -----
        void girkart(Canvas c) {
            gkH.clear();
            tekst(c, "GIRKART \u00b7 N\u00c5R SKAL GIRET FORESL\u00c5S", 16 * s, 34 * s, 22, GULL, Paint.Align.LEFT, true);
            String[] mn = { "ROLIG", "NORMAL", "EKSTRA F\u00d8LSOM" };
            float mw = 130 * s;
            for (int i = 0; i < 3; i++) valg(c, new RectF(W - 16 * s - (3 - i) * (mw + 8 * s) + 8 * s, 8 * s, W - 16 * s - (2 - i) * (mw + 8 * s), 46 * s), mn[i], gkMod == i, "GKM:" + i);
            float top = 56 * s, bunn = H - 10 * s, cw = (W - 32 * s - 2 * 10 * s) / 3f, ch = (bunn - top - 10 * s) / 2f;
            int giret = -1; try { giret = Integer.parseInt(gear.trim()); } catch (Exception ignored) { }
            double rp = turtall(), ld = !Double.isNaN(gl) ? gl : (Double.isNaN(last) ? Double.NaN : last / 100.0);
            for (int g = 1; g <= 5; g++) {
                int kol = (g - 1) % 3, rad = (g - 1) / 3;
                RectF r = new RectF(16 * s + kol * (cw + 10 * s), top + rad * (ch + 10 * s), 16 * s + kol * (cw + 10 * s) + cw, top + rad * (ch + 10 * s) + ch);
                kort(c, r, g == giret ? GULL : KANT);
                tekst(c, g + ". GIR", r.left + 12 * s, r.top + 22 * s, 16, g == giret ? GULL : TEKST, Paint.Align.LEFT, true);
                String v = (g < 5 ? "OPP " + gkRpm(g, 0) + "\u2013" + gkRpm(g, 1) : "") + (g > 1 ? (g < 5 ? "  " : "") + "NED " + gkRpm(g, 2) + "\u2013" + gkRpm(g, 3) : "");
                tekst(c, v, r.right - 12 * s, r.top + 22 * s, 11, DEMP, Paint.Align.RIGHT, false);
                float x0 = r.left + 34 * s, x1 = r.right - 14 * s, y0 = r.top + 34 * s, y1 = r.bottom - 22 * s;
                p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(14, 14, 14)); c.drawRect(x0, y0, x1, y1, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1 * s);
                for (int q = 1000; q <= 3000; q += 500) {
                    float x = x0 + (q - GK_RMIN) / (float) (GK_RMAX - GK_RMIN) * (x1 - x0);
                    p.setColor(Color.rgb(40, 40, 40)); c.drawLine(x, y0, x, y1, p);
                    tekst(c, q % 1000 == 0 ? (q / 1000) + "k" : (q / 1000) + ",5k", x, y1 + 15 * s, 10, DEMP, Paint.Align.CENTER, false);
                }
                tekst(c, "100%", r.left + 6 * s, y0 + 10 * s, 9, DEMP, Paint.Align.LEFT, false);
                tekst(c, "0%", r.left + 6 * s, y1, 9, DEMP, Paint.Align.LEFT, false);
                tekst(c, "last", r.left + 6 * s, (y0 + y1) / 2 + 4 * s, 9, DEMP, Paint.Align.LEFT, false);
                // linjer: opp (groenn) og ned (oransje); punktet nede = lav last, oppe = full last
                for (int par = 0; par < 2; par++) {
                    if (par == 0 && g == 5) continue;
                    if (par == 1 && g == 1) continue;
                    int i0 = par * 2, i1 = par * 2 + 1, farge = par == 0 ? GRONN : ORANSJE;
                    float xa = x0 + (gkRpm(g, i0) - GK_RMIN) / (float) (GK_RMAX - GK_RMIN) * (x1 - x0);
                    float xb = x0 + (gkRpm(g, i1) - GK_RMIN) / (float) (GK_RMAX - GK_RMIN) * (x1 - x0);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * s); p.setColor(farge); c.drawLine(xa, y1, xb, y0, p);
                    for (int k = 0; k < 2; k++) {
                        float hx = k == 0 ? xa : xb, hy = k == 0 ? y1 : y0;
                        boolean aktiv = gkDrag != null && gkDrag.g == g && gkDrag.i == (k == 0 ? i0 : i1);
                        p.setStyle(Paint.Style.FILL); p.setColor(aktiv ? Color.WHITE : farge); c.drawCircle(hx, hy, (aktiv ? 13 : 10) * s, p);
                        gkH.add(new GkH(hx, hy, x0, x1, g, k == 0 ? i0 : i1));
                    }
                }
                tekst(c, g < 5 ? "\u2191 opp" : "", x1 - 4 * s, y0 + 14 * s, 10, GRONN, Paint.Align.RIGHT, true);
                tekst(c, g > 1 ? "\u2193 ned" : "", x0 + 4 * s, y0 + 14 * s, 10, ORANSJE, Paint.Align.LEFT, true);
                // her er du naa
                if (g == giret && !Double.isNaN(rp) && !Double.isNaN(ld)) {
                    float lx = x0 + (float) Math.max(0, Math.min(1, (rp - GK_RMIN) / (GK_RMAX - GK_RMIN))) * (x1 - x0);
                    float ly = y1 - (float) Math.max(0, Math.min(1, ld)) * (y1 - y0);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f * s); p.setColor(Color.WHITE); c.drawCircle(lx, ly, 7 * s, p);
                }
            }
            // knapper i sjette rute
            RectF r = new RectF(16 * s + 2 * (cw + 10 * s), top + ch + 10 * s, 16 * s + 2 * (cw + 10 * s) + cw, bunn);
            float bh = (r.height() - 3 * 8 * s - 24 * s) / 3f;
            knapp(c, new RectF(r.left, r.top, r.right, r.top + bh), "SEND TIL PC", GRONN, "GKSEND");
            knapp(c, new RectF(r.left, r.top + bh + 8 * s, r.right, r.top + 2 * bh + 8 * s), "NULLSTILL", ORANSJE, "GKNULL");
            knapp(c, new RectF(r.left, r.top + 2 * bh + 16 * s, r.right, r.top + 3 * bh + 16 * s), "LUKK", GULL, "GKLUKK");
            tekst(c, pcIp == null ? "ingen kontakt med PC-en" : (gkSendtT == 0 ? "ikke sendt enn\u00e5" : "sendt til PC-en for " + siden(gkSendtT)), r.centerX(), r.bottom - 4 * s, 12, DEMP, Paint.Align.CENTER, false);
        }

        // {gjeldende gir, raad, tilleggstekst}
        String[] girRaad() {
            int gi = -1, gh = -1;
            try { gi = Integer.parseInt(gear.trim()); } catch (Exception ignored) { }
            try { gh = Integer.parseInt(ghost.trim()); } catch (Exception ignored) { }
            double rp = turtall(), f = fart();
            if (gi > 0 && gh > 0 && gh != gi) return new String[] { gear, gh > gi ? "\u2191 GIR OPP TIL " + gh : "\u2193 GIR NED TIL " + gh, "rolig, ingen hast" };
            if (gi > 0 && !Double.isNaN(rp)) {
                if (rp > 2700 && gi < 5) return new String[] { gear, "\u2191 GIR OPP TIL " + (gi + 1), "turtallet er h\u00f8yt" };
                if (rp < 1250 && gi > 1 && !Double.isNaN(f) && f > 12) return new String[] { gear, "\u2193 GIR NED TIL " + (gi - 1), "motoren g\u00e5r for tungt" };
            }
            return new String[] { gear, "", gi > 0 ? "fint gir" : "" };
        }

        // ----- TUR -----
        void tur(Canvas c) {
            float lw = W * 0.58f, th = (H - 70 * s) / 3f, tw = (lw - 30 * s) / 3f;
            double krPrKm = krPerKm();
            String[][] f = {
                    { "tripp", "TRIPP", fmt(tripp, 1), "km", "kj\u00f8retid " + tid(trippTid) },
                    { "kost", "TURKOSTNAD", fmt(tripp * krPrKm, 0), "kr", fmt(krPrKm, 2) + " kr/km" },
                    { "snitt", "SNITTFART", fmt(trippTid > 30 ? tripp / (trippTid / 3600.0) : Double.NaN, 0), "km/t", "n\u00e5r den ruller" },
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
            if (!wbBuss.isEmpty() && System.currentTimeMillis() - wbBussT < 6 * 3600000L) {   // 3.18: VARMER GAAR / BARE VIFTE / AV fra bussen
                String bt = wbBuss.replace("GAAR", "G\u00c5R");
                tekst(c, bt, wb.left + 16 * s, wb.top + 56 * s, 18, wbBuss.startsWith("VARMER") ? ORANSJE : (wbBuss.startsWith("BARE") ? BLAA : DEMP), Paint.Align.LEFT, true);
            }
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
            campSjekk();   // 3.1: CAMPING - ingen 2-timers grense paa Kinavarmeren
            { float cy = ky + 58 * s, ch = Math.min(40 * s, (by - bh * 0.7f - 16 * s) - cy);
              if (ch > 18 * s) {
                  valg(c, new RectF(ds.left + 12 * s, cy, ds.centerX() - 4 * s, cy + ch), campPaa ? "CAMPING P\u00c5" : "CAMPING (7 DAGER)", campPaa, "CAMPING");
                  tekst(c, campT == 0 ? "uten camping: av etter 2 t" : forkort(campPaa ? campTxt : "av \u00b7 sl\u00e5s av etter 2 t", 34), ds.centerX() + 8 * s, cy + ch * 0.62f, 12, campPaa ? GULL : DEMP, Paint.Align.LEFT, false);
              } }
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
            tekst(c, "DETTE ST\u00c5R I R4", h.left + 16 * s, h.top + 30 * s, 20, TEKST, Paint.Align.LEFT, true);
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
            p.setStyle(Paint.Style.FILL); p.setColor(paa ? Color.rgb(26, 15, 5) : Color.rgb(17, 17, 17));
            c.drawRoundRect(r, 12 * s, 12 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(paa ? ORANSJE : Color.rgb(51, 51, 51));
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

        // ----- 3.2: VELKOMST -----
        void velkomst(Canvas c) {
            p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(242, 0, 0, 0)); c.drawRect(0, 0, W, H, p);
            Calendar kk = naaKal(); int t = kk.get(Calendar.HOUR_OF_DAY);
            boolean usikker = !tidKjent && kk.get(Calendar.YEAR) < 2026;
            String hilsen = usikker ? "HEI" : t >= 5 && t < 10 ? "GOD MORGEN" : (t < 18 && t >= 10 ? "GOD DAG" : (t >= 18 && t < 23 ? "GOD KVELD" : "GOD NATT"));
            tekst(c, hilsen + ", JOAR", W / 2, H * 0.30f, 46, TEKST, Paint.Align.CENTER, true);
            p.setStyle(Paint.Style.FILL); p.setColor(ORANSJE); c.drawRect(W / 2 - 60 * s, H * 0.34f, W / 2 + 60 * s, H * 0.34f + 3 * s, p);
            String l1 = (Double.isNaN(ute) ? "" : "Ute " + fmt(ute, 0) + "\u00b0" + (ute <= 3 ? "  \u2744 mulig glatt" : "")) + (Double.isNaN(kupe) ? "" : "   \u00b7   kup\u00e9 " + fmt(kupe, 0) + "\u00b0");
            String l2 = (Double.isNaN(dag) ? "" : "I dag " + fmt(dag, 0) + " km") + (Double.isNaN(tankRekk) ? "" : "   \u00b7   rekkevidde " + fmt(tankRekk, 0) + " km");
            tekst(c, l1, W / 2, H * 0.50f, 24, !Double.isNaN(ute) && ute <= 3 ? BLAA : DEMP, Paint.Align.CENTER, false);
            tekst(c, l2, W / 2, H * 0.60f, 24, DEMP, Paint.Align.CENTER, false);
            tekst(c, rB100 > 0 ? "Rekord 0\u2013100: " + sek(rB100) + " s" : "", W / 2, H * 0.72f, 18, GULL, Paint.Align.CENTER, true);
            tekst(c, "trykk for \u00e5 lukke", W / 2, H - 24 * s, 13, Color.rgb(90, 90, 90), Paint.Align.CENTER, false);
            knapper.add(new Knapp(new RectF(0, 0, W, H), "VELKOMST_LUKK"));
        }

        // ----- 3.2: REKORD -----
        void rekord(Canvas c) {
            topplinje(c, "REKORDER");
            float top = 56 * s, gap = 10 * s, bw = (W - 20 * s - 2 * gap) / 3, bh = (H - top - 90 * s - gap) / 2;
            String[][] k = {
                { "0\u2013100 KM/T", rB100 > 0 ? sek(rB100) : "\u2013", "s", Double.isNaN(aSist100) ? "ingen m\u00e5ling i dag" : "siste " + sek(aSist100) + " s" },
                { "0\u201360 KM/T", rB60 > 0 ? sek(rB60) : "\u2013", "s", Double.isNaN(aSist60) ? "" : "siste " + sek(aSist60) + " s" },
                { "TOPPFART", rTopp > 0 ? fmt(rTopp, 0) : "\u2013", "km/t", "h\u00f8yeste m\u00e5lt" },
                { "MAKS BOOST", rBoost > 0 ? fmt(rBoost, 2) : "\u2013", "bar", "fra KKL" },
                { "MAKS EFFEKT", rHp > 0 ? fmt(rHp, 0) : "\u2013", "hk", "beregnet fra KKL" },
                { "REAKSJON", treBest > 0 ? String.format(Locale.US, "%.3f", treBest).replace('.', ',') : "\u2013", "s", "beste p\u00e5 juletreet" } };
            for (int i = 0; i < 6; i++) {
                float x = 10 * s + (i % 3) * (bw + gap), y = top + (i / 3) * (bh + gap);
                flis3(c, new RectF(x, y, x + bw, y + bh), k[i][0], k[i][1], k[i][2], k[i][3], Double.NaN, 0);
            }
            String st = a0T != 0 ? "M\u00c5LER  " + sek((System.currentTimeMillis() - a0T) / 1000.0) + " s" : (aKlar ? "KLAR \u2013 gi gass, s\u00e5 m\u00e5les 0\u2013100 av seg selv" : "Stopp helt opp, s\u00e5 er 0\u2013100 klar");
            tekst(c, st, 18 * s, H - 34 * s, 20, a0T != 0 ? ORANSJE : (aKlar ? GRONN : DEMP), Paint.Align.LEFT, true);
            boolean bekreft = System.currentTimeMillis() - rNullT < 3000;
            knapp(c, new RectF(W - 230 * s, H - 70 * s, W - 10 * s, H - 12 * s), bekreft ? "TRYKK IGJEN" : "NULLSTILL", ROED, "REKNULL");
        }

        // ----- 3.2: SPILL -----
        void spillSide(Canvas c) {
            topplinje(c, "SPILL");
            float top = 56 * s;
            valg(c, new RectF(10 * s, top, 170 * s, top + 44 * s), "SNAKE", spill.equals("SNAKE"), "SPILL:SNAKE");
            valg(c, new RectF(180 * s, top, 360 * s, top + 44 * s), "JULETRE", spill.equals("TRE"), "SPILL:TRE");
            if (!staarStille()) {
                tekst(c, "Spill bare n\u00e5r bilen st\u00e5r stille", W / 2, H * 0.55f, 30, ORANSJE, Paint.Align.CENTER, true);
                return;
            }
            float y0 = top + 56 * s;
            if (spill.equals("SNAKE")) {
                float bredde = W * 0.66f, rute = Math.min(bredde / SN_B, (H - y0 - 10 * s) / SN_H);
                float bx = 10 * s, by = y0;
                RectF brett = new RectF(bx, by, bx + rute * SN_B, by + rute * SN_H);
                kort(c, brett, KANT);
                p.setStyle(Paint.Style.FILL);
                p.setColor(ROED); c.drawCircle(bx + (snMatX + 0.5f) * rute, by + (snMatY + 0.5f) * rute, rute * 0.38f, p);
                for (int i = snLen - 1; i >= 0; i--) {
                    p.setColor(i == 0 ? ORANSJE : Color.rgb(200, 110, 30));
                    c.drawRoundRect(new RectF(bx + snX[i] * rute + 1.5f * s, by + snY[i] * rute + 1.5f * s, bx + (snX[i] + 1) * rute - 1.5f * s, by + (snY[i] + 1) * rute - 1.5f * s), 4 * s, 4 * s, p);
                }
                if (!snLever) tekst(c, snLen == 0 ? "TRYKK START" : "GAME OVER \u2013 " + snPoeng + " POENG", brett.centerX(), brett.centerY(), 30, TEKST, Paint.Align.CENTER, true);
                float px = brett.right + 16 * s, pw = W - 10 * s - px, k = Math.min(pw / 3, (H - y0 - 70 * s) / 3);
                tekst(c, "POENG " + snPoeng, px, y0 + 22 * s, 20, TEKST, Paint.Align.LEFT, true);
                tekst(c, "REKORD " + snBest, px + pw, y0 + 22 * s, 16, GULL, Paint.Align.RIGHT, true);
                float cx = px + pw / 2, cy = y0 + 40 * s + k * 1.5f;
                knapp(c, new RectF(cx - k / 2, cy - k * 1.5f, cx + k / 2, cy - k / 2), "\u25b2", BLAA, "SN:U");
                knapp(c, new RectF(cx - k * 1.5f, cy - k / 2, cx - k / 2, cy + k / 2), "\u25c0", BLAA, "SN:L");
                knapp(c, new RectF(cx + k / 2, cy - k / 2, cx + k * 1.5f, cy + k / 2), "\u25b6", BLAA, "SN:R");
                knapp(c, new RectF(cx - k / 2, cy + k / 2, cx + k / 2, cy + k * 1.5f), "\u25bc", BLAA, "SN:D");
                knapp(c, new RectF(px, H - 64 * s, px + pw, H - 12 * s), snLever ? "SPILLER ..." : "START", GRONN, "SN:START");
            } else {
                float r = Math.min(32 * s, (H - y0 - 40 * s) / 12.6f), tx = W * 0.25f;
                long n = System.currentTimeMillis();
                // 3.5: PRE-STAGE og STAGE oeverst (to smaa hvite lys hver side), saa kommer treet
                boolean pre = treFase >= 1, stg = treFase == 5 || (treFase == 1 && n >= treStage);
                float sr = r * 0.5f;
                for (int k = 0; k < 2; k++) {
                    boolean paa = k == 0 ? pre : stg;
                    p.setStyle(Paint.Style.FILL); p.setColor(paa ? Color.rgb(255, 244, 214) : Color.rgb(38, 36, 30));
                    float yy = y0 + sr * (1.2f + k * 2.4f);
                    c.drawCircle(tx - r * 1.6f, yy, sr, p); c.drawCircle(tx - r * 0.6f, yy, sr, p);
                    c.drawCircle(tx + r * 0.6f, yy, sr, p); c.drawCircle(tx + r * 1.6f, yy, sr, p);
                    tekst(c, k == 0 ? "PRE-STAGE" : "STAGE", tx - r * 2.6f, yy + 5 * s, 11, paa ? TEKST : DEMP, Paint.Align.RIGHT, true);
                }
                y0 += sr * 5.2f;
                for (int i = 0; i < 3; i++) {
                    boolean paa = treFase == 1 && n >= treA1 + i * 500L && n < treA1 + (i + 1) * 500L;
                    p.setStyle(Paint.Style.FILL); p.setColor(paa ? Color.rgb(255, 190, 40) : Color.rgb(40, 32, 10));
                    c.drawCircle(tx - r * 1.3f, y0 + r * (1.3f + i * 2.5f), r, p); c.drawCircle(tx + r * 1.3f, y0 + r * (1.3f + i * 2.5f), r, p);
                }
                float gy = y0 + r * (1.3f + 3 * 2.5f), ry = gy + r * 2.5f;
                p.setColor((treFase == 1 && n >= treGront) || (treFase == 5 && !treRodt) ? GRONN : Color.rgb(10, 40, 20));
                c.drawCircle(tx - r * 1.3f, gy, r, p); c.drawCircle(tx + r * 1.3f, gy, r, p);
                p.setColor(treRodt ? ROED : Color.rgb(45, 12, 10));
                c.drawCircle(tx - r * 1.3f, ry, r, p); c.drawCircle(tx + r * 1.3f, ry, r, p);
                float ox = W * 0.48f;
                tekst(c, Double.isNaN(treSist) ? "\u2013" : String.format(Locale.US, "%.3f", treSist).replace('.', ','), ox, y0 + 70 * s, 64, treRodt ? ROED : TEKST, Paint.Align.LEFT, true);
                tekst(c, treRodt ? "R\u00d8DT LYS \u2013 for tidlig" : "REAKSJONSTID (s)  \u00b7  0,000 er perfekt", ox, y0 + 98 * s, 15, DEMP, Paint.Align.LEFT, false);
                if (!Double.isNaN(treEtterGul)) tekst(c, "slapp " + String.format(Locale.US, "%.3f", treEtterGul).replace('.', ',') + " s etter siste gule", ox, y0 + 160 * s, 15, DEMP, Paint.Align.LEFT, false);
                float ry2 = y0 + 176 * s, rk = 52 * s;
                tekst(c, "ROLLOUT " + String.format(Locale.US, "%.3f", treRoll / 1000.0).replace('.', ',') + " s", ox + 2 * rk + 24 * s, ry2 + rk * 0.62f, 18, TEKST, Paint.Align.LEFT, true);
                knapp(c, new RectF(ox, ry2, ox + rk, ry2 + rk), "\u2212", BLAA, "TREROLL:-5");
                knapp(c, new RectF(ox + rk + 10 * s, ry2, ox + 2 * rk + 10 * s, ry2 + rk), "+", BLAA, "TREROLL:5");
                tekst(c, "Beste: " + (treBest > 0 ? String.format(Locale.US, "%.3f", treBest).replace('.', ',') + " s" : "\u2013"), ox, y0 + 130 * s, 20, GULL, Paint.Align.LEFT, true);
                String knt = treFase == 0 || treFase == 5 ? "START TREET" : "GASS!";
                knapp(c, new RectF(ox, H - 150 * s, W - 14 * s, H - 14 * s), knt, treFase == 0 || treFase == 5 ? BLAA : GRONN, "TRE");
            }
        }

        // ----- STATUS -----
        void status(Canvas c) {
            long n = System.currentTimeMillis();
            String[][] rad = {
                    { "BLUETOOTH", bleKlar ? "koblet til skjermen (" + (bleVer.isEmpty() ? "ESP" : bleVer) + ")" + (fersk(r4UdpT, 15000) ? ", WiFi brukes" : ", R4 via skjermen") : (fersk(r4PcT, 15000) || fersk(r4UdpT, 15000) ? "ikke i bruk \u2013 PC-en tar seg av det" : bleTxt), bleKlar ? "OK" : (fersk(r4PcT, 15000) || fersk(r4UdpT, 15000) ? "IKKE I BRUK" : "AV") },
                    { "R4", r4Ip == null ? "leter ..." : r4Ip + "  " + r4Ver + "  nett " + r4Nett, fersk(r4T, 60000) ? "OK" : "BORTE" },
                    { "PC / NODE-RED", pcIp == null ? "ikke funnet" : pcIp, fersk(pcT, 20000) ? "OK" : "AV" },
                    { "LIVE-DATA FRA PC", fersk(stromT, 3000) ? "5 pakker i sekundet" : (stromT == 0 ? "ingen enn\u00e5" : "sist for " + siden(stromT)), fersk(stromT, 3000) ? "OK" : "AV" },
                    { "KKL (motordata)", fersk(stromT, 3000) && !Double.isNaN(hp) ? "effekt og boost kommer" : "ingen motordata", fersk(stromT, 3000) && !Double.isNaN(hp) ? "OK" : "AV" },
                    { "R4 VIA PC", fersk(r4PcT, 15000) ? "PC-en sender R4-data og kommandoer videre (USB)" : (r4PcT == 0 ? "ingen enn\u00e5" : "sist for " + siden(r4PcT)), fersk(r4PcT, 15000) ? "OK" : "AV" },
                    { "KILOMETER FRA R4", kmT == 0 ? "ingen enn\u00e5" : "sist for " + siden(kmT), fersk(kmT, 60000) ? "OK" : "AV" },
                    { "KINAVARMER", dslT == 0 ? "ikke sjekket" : forkort(dslTxt, 50), dslT == 0 ? "?" : (dslGaar ? "G\u00c5R" : "AV") },
                    { "VARSLER", varsler.isEmpty() ? "ingen" : varsler.replace("!", "").replace("|", ", "), varsler.isEmpty() ? "OK" : "!" },
                    { "GPS", gpsT == 0 ? (gpsPaa ? "ingen posisjon enn\u00e5" : "GPS ikke startet (tillatelse?)") : (fersk(gpsT, 6000) ? "posisjon" + (gpsNoy >= 0 ? " \u00b1" + Math.round(gpsNoy) + " m" : "") + (gpsSat >= 0 ? " \u00b7 " + gpsSat + " satellitter" : "") + (ovAutoGrense > 0 ? " \u00b7 " + (ovVei.isEmpty() ? "vei" : ovVei) + " " + ovAutoGrense : "") : "sist posisjon for " + siden(gpsT)), fersk(gpsT, 6000) ? "OK" : "AV" },
                    { "SISTE KRASJ", pref.getString("krasj", "").isEmpty() ? "ingen" : forkort(pref.getString("krasj", "").replace("\n", " ").replace("\t", ""), 110), pref.getString("krasj", "").isEmpty() ? "OK" : "?" },   // 3.19
                    { "AUTOSTART", autostartOk() ? "starter av seg selv n\u00e5r radioen sl\u00e5s p\u00e5" : "trykk her og tillat \u00abvis over andre apper\u00bb", autostartOk() ? "OK" : "AV" },
                    { "APPEN", "Caravelle " + VERSJON + "  \u00b7  trykk her: SEND SIDER TIL PC" + (bildeTxt.isEmpty() ? "" : "  (" + bildeTxt + ")"), "OK" } };
            float h = (H - 20 * s) / rad.length;
            for (int i = 0; i < rad.length; i++) {
                RectF r = new RectF(10 * s, 10 * s + i * h, W - 10 * s, 10 * s + (i + 1) * h - 5 * s);
                kort(c, r, KANT);
                String st = rad[i][2];
                int farge = st.equals("OK") || st.equals("G\u00c5R") ? GRONN : (st.equals("?") ? GUL : (st.equals("IKKE I BRUK") ? BLAA : ROED));
                p.setStyle(Paint.Style.FILL); p.setColor(farge); c.drawCircle(r.left + 22 * s, r.centerY(), 9 * s, p);
                tekst(c, rad[i][0], r.left + 44 * s, r.centerY() + 7 * s, 18, TEKST, Paint.Align.LEFT, true);
                tekst(c, rad[i][1], r.left + W * 0.32f, r.centerY() + 7 * s, 16, DEMP, Paint.Align.LEFT, false);
                tekst(c, st, r.right - 16 * s, r.centerY() + 7 * s, 18, farge, Paint.Align.RIGHT, true);
            }
            knapper.add(new Knapp(new RectF(10 * s, 10 * s, W - 10 * s, 10 * s + h), "FINN"));
            knapper.add(new Knapp(new RectF(10 * s, 10 * s + (rad.length - 2) * h, W - 10 * s, 10 * s + (rad.length - 1) * h), "AUTOSTART"));
            knapper.add(new Knapp(new RectF(10 * s, 10 * s + (rad.length - 1) * h, W - 10 * s, 10 * s + rad.length * h), "BILDER"));   // 3.18
        }
    }

    // ---------- handlinger ----------
    void handling(String a) {
        if (a.startsWith("TUR:")) { turValg = a.substring(4); return; }
        if (a.equals("OVG:AUTO")) { ovAuto = true; ovManVei = -2; ovGrense = ovAutoGrense; skiltMeny = false; return; }   // 3.12: tilbake til grense fra kartet
        if (a.startsWith("OVG:")) { ovGrense = Integer.parseInt(a.substring(4)); ovAuto = false; ovManVei = ovVeiNr; skiltMeny = false; return; }
        if (a.equals("GIRKART")) { gkApen = true; return; }   // 3.14
        if (a.equals("BILDER")) { sendBilder(); return; }
        if (a.equals("OVSKILT")) { skiltMeny = !skiltMeny; return; }   // 3.18
        if (a.equals("OVSKAR")) { skarApen = true; skiltMeny = false; return; }
        if (a.equals("SKARLUKK")) { skarApen = false; qrApen = false; return; }
        if (a.equals("QR")) { qrApen = true; return; }
        if (a.equals("QRLUKK")) { qrApen = false; return; }
        if (a.equals("GKLUKK")) { gkApen = false; return; }
        if (a.equals("GKSEND")) { gkLagre(); gkSend(); settMelding(pcIp == null ? "Ingen kontakt med PC-en" : "Girkartet er sendt til PC-en"); return; }
        if (a.equals("GKNULL")) { for (int[] g : girK) java.util.Arrays.fill(g, 0); gkLagre(); settMelding("Girkartet er nullstilt (" + GK_MOD[gkMod].replace('_', ' ') + ")"); return; }
        if (a.startsWith("GKM:")) { gkMod = Integer.parseInt(a.substring(4)); gkMn++; gkLagre(); gkSend(); settMelding("Girforslag: " + GK_MOD[gkMod].replace('_', ' ')); return; }
        if (a.equals("OVNY")) { ovArkiver(); ovMyke = 0; ovStarter = 0; ovHard = 0; ovTurt = 0; ovFortSek = 0; ovOktSek = 0; ovRolig = 0; ovGirOk = 0; ovKvelt = 0; ovGronnSek = 0; ovOktKm = 0; ovGronnMinSist = 0; ovOverSist = 0; ovHend = ""; ovLagre(); settMelding("Ny \u00f8kt startet"); return; }
        if (a.startsWith("TV:")) { tVarmer = a.substring(3); pref.edit().putString("tVarmer", tVarmer).apply(); return; }
        if (a.startsWith("TK:")) { tStart = ((tStart + Integer.parseInt(a.substring(3))) % 1440 + 1440) % 1440; pref.edit().putInt("tStart", tStart).apply(); return; }
        if (a.equals("TNAA")) { Calendar k = naaKal(); tStart = ((k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE) + 15 + 4) / 5 * 5) % 1440; pref.edit().putInt("tStart", tStart).apply(); return; }
        if (a.startsWith("TM:")) { tKjor = Integer.parseInt(a.substring(3)); pref.edit().putInt("tKjor", tKjor).apply(); return; }
        if (a.equals("TSETT")) { timerSett(); return; }
        if (a.equals("VELKOMST_LUKK")) { velkomstT = 0; return; }
        if (a.equals("REKNULL")) { long n = System.currentTimeMillis(); if (n - rNullT < 3000) { rB100 = rB60 = rTopp = rBoost = rHp = 0; aSist100 = aSist60 = Double.NaN; rekLagre(); rNullT = 0; settMelding("Rekordene er nullstilt"); } else rNullT = n; return; }
        if (a.startsWith("SPILL:")) { spill = a.substring(6); snLever = false; treFase = 0; return; }
        if (a.equals("SN:START")) { if (!snLever) snStart(); return; }
        if (a.startsWith("SN:")) { char d = a.charAt(3); if (d == 'U') { snNyDx = 0; snNyDy = -1; } else if (d == 'D') { snNyDx = 0; snNyDy = 1; } else if (d == 'L') { snNyDx = -1; snNyDy = 0; } else if (d == 'R') { snNyDx = 1; snNyDy = 0; } return; }
        if (a.equals("TRE")) { treTrykk(); return; }
        if (a.equals("AUTOSTART")) { aapneOverlay(); return; }
        if (a.startsWith("TREROLL:")) { treRoll = Math.max(0, Math.min(700, treRoll + Integer.parseInt(a.substring(8)))); pref.edit().putInt("treRoll3", treRoll).apply(); return; }
        if (a.equals("CAMPING")) { send(campPaa ? "CAMPING:AV" : "CAMPING=7", true); ui.postDelayed(new Runnable() { public void run() { campSpurt = 0; campSjekk(); } }, 1800); return; }
        if (a.equals("TAVBRYT")) { timerSerie(":CANCEL", "Avbryter timer ..."); return; }
        if (a.equals("TSJEKK")) { tSpurt = 0; timerSjekk(); return; }
        if (a.equals("FINN")) { r4T = 0; send("WIFI", false); settMelding("Leter etter R4 ..."); return; }
        if (a.equals("DIESEL:START")) dslAutoStart = 0;
        send(a, true);
        if (a.startsWith("DIESEL:")) settMelding("Sendt til Kinavarmeren via R4 (Bluetooth tar 20\u2013100 s)");
    }

    int minTilStart() {
        Calendar k = naaKal();   // 3.20: PC-ens klokke (radioen kan tro det er 02:00)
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

    String klokkeOm(long fra, long min) {
        Calendar k = Calendar.getInstance(); k.setTimeInMillis(fra + tidKorr + min * 60000L);
        Calendar i = naaKal();
        String d = k.get(Calendar.DAY_OF_YEAR) != i.get(Calendar.DAY_OF_YEAR) ? "i morgen " : "";
        return d + "kl. " + String.format(Locale.US, "%02d:%02d", k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE));
    }

    static final Pattern P_TSTART = Pattern.compile("(?i)start(?:er)? om (\\d+) min, kjoretid (\\d+)");
    static final Pattern P_TSTOPP = Pattern.compile("(?i)stopper(?: automatisk)? om (\\d+) min");

    // gjoer R4-teksten om til klokkeslett
    String timerTolk(String x, long t) {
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
        if (erNett(side) && web.canGoBack()) web.goBack();
        else visSide(0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        synlig = true;
        ui.postDelayed(new Runnable() { public void run() { gpsTjenesteStart(); } }, 2500);   // 3.19: bare naar appen synes
        ui.postDelayed(new Runnable() { public void run() { wifiSjekk(); } }, 1500);   // 3.9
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
