package no.joar.caravelle;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Caravelle-appen, versjon 1.
 * - Finner R4-kortet av seg selv: lytter paa UDP 5020 (det R4 sender ut) og spor R4 med kommandoen WIFI paa UDP 5021.
 * - Finner mikro-PC-en paa hjerteslaget PC:HB som Node-RED sender til UDP 5021.
 * - Fanen R4 viser R4-ens egen nettside (alle knappene). Fanen PC viser Node-RED-dashbordet naar PC-en er paa.
 * Trenger ikke PC-en for R4-delen.
 */
public class MainActivity extends Activity {

    private static final int R4_UT_PORT = 5020;     // R4 sender meldinger hit
    private static final int R4_INN_PORT = 5021;    // R4 tar imot kommandoer her (PC:HB kommer ogsaa hit)
    private static final String PC_SIDE = ":1880/dashboard/phone-ultimate-v3";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WebView web;
    private TextView status;
    private Button knR4, knPc;
    private SharedPreferences pref;
    private WifiManager.MulticastLock lock;

    private volatile String r4Ip = null, pcIp = null;
    private volatile long r4Sist = 0, pcSist = 0;
    private volatile boolean kjorer = true;
    private int fane = 0;            // 0 = R4, 1 = PC
    private String lastetUrl = "";
    private DatagramSocket sok5020, sok5021;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pref = getSharedPreferences("caravelle", MODE_PRIVATE);
        r4Ip = pref.getString("r4", null);
        pcIp = pref.getString("pc", null);

        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) { lock = wm.createMulticastLock("caravelle"); lock.setReferenceCounted(false); lock.acquire(); }
        } catch (Exception e) { lock = null; }

        bygg();
        startLyttere();
        startLeter();
        ui.postDelayed(oppdaterStatus, 500);
        visFane(0);
    }

    // ---------- skjermoppsett ----------
    private void bygg() {
        LinearLayout rot = new LinearLayout(this);
        rot.setOrientation(LinearLayout.VERTICAL);
        rot.setBackgroundColor(Color.rgb(8, 16, 24));

        LinearLayout topp = new LinearLayout(this);
        topp.setOrientation(LinearLayout.HORIZONTAL);
        topp.setGravity(Gravity.CENTER_VERTICAL);
        topp.setPadding(8, 6, 8, 6);
        topp.setBackgroundColor(Color.rgb(14, 30, 44));

        knR4 = knapp("R4");
        knPc = knapp("PC");
        Button knFinn = knapp("Finn");
        Button knLast = knapp("\u21BB");

        status = new TextView(this);
        status.setTextColor(Color.rgb(200, 210, 220));
        status.setTextSize(13);
        status.setPadding(16, 0, 8, 0);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        topp.addView(knR4);
        topp.addView(knPc);
        topp.addView(status, sp);
        topp.addView(knLast);
        topp.addView(knFinn);

        web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView v, int kode, String beskr, String url) {
                v.loadData(melding("Fikk ikke kontakt", "Adresse: " + url + "<br>" + beskr
                        + "<br><br>Trykk <b>Finn</b> for aa lete etter kortet paa nytt."), "text/html", "utf-8");
            }
        });
        web.setWebChromeClient(new WebChromeClient());   // trengs for at Ja/Nei-sporsmaal paa R4-siden skal vises

        rot.addView(topp, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        rot.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(rot);

        knR4.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { visFane(0); } });
        knPc.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { visFane(1); } });
        knLast.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { lastetUrl = ""; visFane(fane); } });
        knFinn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r4Sist = 0; lastetUrl = ""; sendLeting(); visFane(fane); } });
        knFinn.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { skrivIp(); return true; } });
    }

    private Button knapp(String t) {
        Button k = new Button(this);
        k.setText(t);
        k.setAllCaps(false);
        k.setTextSize(16);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        return k;
    }

    private String melding(String tittel, String tekst) {
        return "<html><body style='background:#081018;color:#dde;font-family:sans-serif;padding:24px'>"
                + "<h2 style='color:#4cf'>" + tittel + "</h2><p style='font-size:18px'>" + tekst + "</p></body></html>";
    }

    private void visFane(int f) {
        fane = f;
        knR4.setBackgroundColor(f == 0 ? Color.rgb(40, 120, 200) : Color.rgb(50, 60, 70));
        knPc.setBackgroundColor(f == 1 ? Color.rgb(40, 120, 200) : Color.rgb(50, 60, 70));
        knR4.setTextColor(Color.WHITE);
        knPc.setTextColor(Color.WHITE);
        String url;
        if (f == 0) {
            if (r4Ip == null) { lastetUrl = ""; web.loadData(melding("Leter etter R4 ...", "Radioen og R4-kortet maa vaere paa samme wifi-nett. "
                    + "Dette tar vanligvis noen sekunder.<br><br>Hold inne <b>Finn</b> for aa skrive adressen selv."), "text/html", "utf-8"); return; }
            url = "http://" + r4Ip + "/";
        } else {
            if (pcIp == null) { lastetUrl = ""; web.loadData(melding("Fant ikke PC-en", "PC-en sender hjerteslag naar Node-RED kjorer. "
                    + "Er PC-en av, virker bare R4-fanen."), "text/html", "utf-8"); return; }
            url = "http://" + pcIp + PC_SIDE;
        }
        if (!url.equals(lastetUrl)) { lastetUrl = url; web.loadUrl(url); }
    }

    private void skrivIp() {
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_PHONE);
        e.setText(r4Ip == null ? "" : r4Ip);
        new AlertDialog.Builder(this).setTitle("R4-kortets adresse").setView(e)
                .setPositiveButton("OK", (d, w) -> {
                    String ip = e.getText().toString().trim();
                    if (ip.length() > 6) { settR4(ip); lastetUrl = ""; visFane(0); }
                })
                .setNegativeButton("Avbryt", null).show();
    }

    // ---------- status i toppen ----------
    private final Runnable oppdaterStatus = new Runnable() {
        public void run() {
            long n = System.currentTimeMillis();
            String r4 = r4Ip == null ? "R4: leter" : ("R4: " + r4Ip + (r4Sist > 0 && n - r4Sist < 60000 ? "" : " (?)"));
            String pc = pcIp == null ? "PC: av" : ("PC: " + (pcSist > 0 && n - pcSist < 20000 ? "paa" : "av"));
            status.setText(r4 + "    " + pc);
            ui.postDelayed(this, 2000);
        }
    };

    private void settR4(String ip) {
        boolean ny = !ip.equals(r4Ip);
        r4Ip = ip;
        r4Sist = System.currentTimeMillis();
        if (ny) {
            pref.edit().putString("r4", ip).apply();
            ui.post(new Runnable() { public void run() { if (fane == 0) { lastetUrl = ""; visFane(0); } } });
        }
    }

    private void settPc(String ip) {
        boolean ny = !ip.equals(pcIp);
        pcIp = ip;
        pcSist = System.currentTimeMillis();
        if (ny) pref.edit().putString("pc", ip).apply();
    }

    // ---------- nettverk ----------
    private List<String> mineIp() {
        List<String> l = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces()))
                for (InterfaceAddress a : ni.getInterfaceAddresses())
                    if (a.getAddress() != null) l.add(a.getAddress().getHostAddress());
        } catch (Exception ignored) { }
        return l;
    }

    private List<InetAddress> kringkastinger() {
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

    private DatagramSocket lagSokkel(int port) throws Exception {
        DatagramSocket s = new DatagramSocket(null);
        s.setReuseAddress(true);
        s.setBroadcast(true);
        s.bind(new InetSocketAddress(port));
        return s;
    }

    private void startLyttere() {
        new Thread(new Runnable() { public void run() { lytt5020(); } }, "lytt5020").start();
        new Thread(new Runnable() { public void run() { lytt5021(); } }, "lytt5021").start();
    }

    // Alt R4-kortet sender ut (status, temperatur, svar paa kommandoer) kommer hit
    private void lytt5020() {
        byte[] buf = new byte[512];
        while (kjorer) {
            try {
                if (sok5020 == null) sok5020 = lagSokkel(R4_UT_PORT);
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                sok5020.receive(p);
                String fra = p.getAddress().getHostAddress();
                String t = new String(p.getData(), 0, p.getLength(), Charset.forName("US-ASCII"));
                if (mineIp().contains(fra)) continue;
                if (t.contains(">>>") || t.startsWith("KUPETEMP") || t.contains("ID:")) settR4(fra);
            } catch (Exception e) {
                try { if (sok5020 != null) sok5020.close(); } catch (Exception ignored) { }
                sok5020 = null;
                sov(2000);
            }
        }
    }

    // PC-ens hjerteslag (PC:HB) fra Node-RED kommer hit
    private void lytt5021() {
        byte[] buf = new byte[256];
        while (kjorer) {
            try {
                if (sok5021 == null) sok5021 = lagSokkel(R4_INN_PORT);
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                sok5021.receive(p);
                String fra = p.getAddress().getHostAddress();
                String t = new String(p.getData(), 0, p.getLength(), Charset.forName("US-ASCII")).trim();
                if (mineIp().contains(fra)) continue;
                if (t.startsWith("PC:HB")) settPc(fra);
            } catch (Exception e) {
                try { if (sok5021 != null) sok5021.close(); } catch (Exception ignored) { }
                sok5021 = null;
                sov(2000);
            }
        }
    }

    // Spor R4 hvor den er: sender WIFI, R4 svarer med en melding paa 5020
    private void sendLeting() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    DatagramSocket s = new DatagramSocket();
                    s.setBroadcast(true);
                    byte[] b = "WIFI".getBytes("US-ASCII");
                    for (InetAddress a : kringkastinger()) {
                        try { s.send(new DatagramPacket(b, b.length, a, R4_INN_PORT)); } catch (Exception ignored) { }
                    }
                    s.close();
                } catch (Exception ignored) { }
            }
        }).start();
    }

    private void startLeter() {
        new Thread(new Runnable() {
            public void run() {
                while (kjorer) {
                    long n = System.currentTimeMillis();
                    boolean trenger = r4Sist == 0 || n - r4Sist > 90000;
                    if (trenger) sendLeting();
                    sov(trenger ? 5000 : 30000);
                }
            }
        }, "leter").start();
    }

    private void sov(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        kjorer = false;
        try { if (sok5020 != null) sok5020.close(); } catch (Exception ignored) { }
        try { if (sok5021 != null) sok5021.close(); } catch (Exception ignored) { }
        try { if (lock != null) lock.release(); } catch (Exception ignored) { }
        super.onDestroy();
    }
}
