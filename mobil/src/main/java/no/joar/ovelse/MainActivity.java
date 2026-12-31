package no.joar.ovelse;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/*
 * OVELSESKJORING - mobilappen til Selma (Samsung / Android).
 *  - Virker i alle biler: fart og bremsing fra GPS, fartsgrenser fra OpenStreetMap (samme kart som Caravelle-appen).
 *  - I Caravellen (telefonen paa Caravelle-nett eller radioens hotspot): turtall, gir og girforslag fra PC-en (UDP 5023),
 *    og da telles ogsaa hoeyt turtall, riktig turtall og fulgte girforslag.
 *  - Samme poengregler som OVELSE-siden paa radioen.
 */
public class MainActivity extends Activity {
    static final int STROM = 5023;
    SharedPreferences pref;
    final Handler ui = new Handler(Looper.getMainLooper());
    Tavle tavle;
    float s = 1;

    // ---- maalinger ----
    double gpsFart = Double.NaN; long gpsT = 0; boolean gpsPaa = false; float gpsNoy = -1;
    double bilFart = Double.NaN, bilRpm = Double.NaN; String gear = "", ghost = ""; long bilT = 0;
    // ---- fartsgrense ----
    final Fartsgrenser fg = new Fartsgrenser();
    int grense = 0, autoGrense = 0, kandidat = 0, kandAnt = 0, veiNr = -1, manVei = -2; boolean auto = true; String vei = "";
    long fristT = 0; int forrigeGrense = 0;
    // ---- oekta ----
    int myke, starter, rolig, girOk, hard, turt; double gronnSek, overSek, oktSek, oktKm;
    boolean iStart = false; double maksAks = 0; long stoppT = 0, hardT = 0, turtT = 0, sistT = 0, lagretT = 0;
    double fartMaks = 0; boolean stoppTalt = true; String ghostMaal = ""; long ghostT = 0;
    double[] hist = new double[8]; long[] histT = new long[8]; int histPos = 0;
    String hend = ""; long hendT = 0; int gronnMinSist = 0, overSist = 0;
    boolean lyd = true; long pipT = 0; long overStartT = 0;
    ToneGenerator tone;
    boolean visOkter = false, skiltMeny = false, visHjelp = false;

    int poeng() {
        int pluss = myke * 3 + rolig * 2 + girOk * 2 + (int) (gronnSek / 60);
        int minus = hard * 10 + turt * 5 + (int) (overSek / 5);
        return pluss - minus;
    }
    void hend(String x) { hend = x; hendT = System.currentTimeMillis(); }

    double fart() { return bilFersk() && !Double.isNaN(bilFart) ? bilFart : (System.currentTimeMillis() - gpsT < 3000 ? gpsFart : Double.NaN); }
    boolean bilFersk() { return System.currentTimeMillis() - bilT < 3000; }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pref = getSharedPreferences("ovelse", MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        s = getResources().getDisplayMetrics().density;
        les();
        tavle = new Tavle(this);
        setContentView(tavle);
        try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90); } catch (Exception e) { tone = null; }
        new Thread(new Runnable() { public void run() { fg.last(MainActivity.this); } }).start();
        lytt();
        ui.post(tikk);
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) {
            String[] p = Build.VERSION.SDK_INT >= 33 ? new String[] { "android.permission.ACCESS_FINE_LOCATION", "android.permission.POST_NOTIFICATIONS" } : new String[] { "android.permission.ACCESS_FINE_LOCATION" };
            requestPermissions(p, 7);
        } else gpsStart();
    }

    @Override public void onRequestPermissionsResult(int k, String[] p, int[] r) { gpsStart(); }

    boolean synlig = false, tjeneste = false;
    @Override protected void onResume() { super.onResume(); synlig = true; ui.postDelayed(new Runnable() { public void run() { tjenesteStart(); } }, 2000); }
    @Override protected void onPause() { super.onPause(); synlig = false; lagre(); }

    void tjenesteStart() {
        if (tjeneste || !synlig || !hasWindowFocus() || !gpsPaa) return;
        try {
            Intent gi = new Intent(this, GpsTjeneste.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(gi); else startService(gi);
            tjeneste = true;
        } catch (Throwable e) { tjeneste = true; }
    }

    @SuppressWarnings("MissingPermission")
    void gpsStart() {
        try {
            if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") != PackageManager.PERMISSION_GRANTED) return;
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500, 0, gpsLytter, Looper.getMainLooper());
            gpsPaa = true;
            tjenesteStart();
        } catch (Exception e) { gpsPaa = false; }
    }

    final LocationListener gpsLytter = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            gpsT = System.currentTimeMillis();
            gpsFart = l.hasSpeed() ? l.getSpeed() * 3.6 : Double.NaN;
            gpsNoy = l.hasAccuracy() ? l.getAccuracy() : -1;
            if (!fg.klar) return;
            float br = (l.hasBearing() && l.hasSpeed() && l.getSpeed() > 3) ? l.getBearing() : -1;
            int w = fg.finn(l.getLatitude(), l.getLongitude(), br);
            if (w < 0) { autoGrense = 0; veiNr = -1; return; }
            int g = fg.fart[w];
            if (g == kandidat) kandAnt++; else { kandidat = g; kandAnt = 1; }
            if (kandAnt < 2 && autoGrense != 0) return;
            autoGrense = g; veiNr = w; vei = fg.navnFor(w);
            if (!auto && manVei != w && g != grense) auto = true;
            if (auto) grense = g;
        }
        @Override public void onStatusChanged(String p, int st, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    // ---- Caravellen: tall fra PC-en paa Caravelle-nett ----
    void lytt() {
        new Thread(new Runnable() { public void run() {
            WifiManager.MulticastLock ml = null;
            try { WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE); if (wm != null) { ml = wm.createMulticastLock("ovelse"); ml.acquire(); } } catch (Exception ignored) { }
            while (true) {
                try (DatagramSocket so = new DatagramSocket(null)) {
                    so.setReuseAddress(true); so.setBroadcast(true); so.bind(new InetSocketAddress(STROM));
                    byte[] buf = new byte[8192];
                    while (true) {
                        DatagramPacket pk = new DatagramPacket(buf, buf.length);
                        so.receive(pk);
                        try {
                            JSONObject o = new JSONObject(new String(pk.getData(), 0, pk.getLength(), "UTF-8"));
                            if (!"CV".equals(o.optString("k"))) continue;
                            if (!o.has("v") && !o.has("rpm")) continue;
                            bilFart = o.has("v") && !o.isNull("v") ? o.optDouble("v", Double.NaN) : Double.NaN;
                            bilRpm = o.has("rpm") && !o.isNull("rpm") ? o.optDouble("rpm", Double.NaN) : Double.NaN;
                            gear = o.optString("gear", ""); ghost = o.optString("ghost", "");
                            if ("null".equals(ghost)) ghost = "";
                            bilT = System.currentTimeMillis();
                        } catch (Exception ignored) { }
                    }
                } catch (Exception e) { try { Thread.sleep(3000); } catch (InterruptedException ie) { return; } }
            }
        } }).start();
    }

    final Runnable tikk = new Runnable() { public void run() { maal(); tavle.invalidate(); ui.postDelayed(this, 150); } };

    void maal() {
        long n = System.currentTimeMillis();
        double f = fart();
        if (sistT == 0) { sistT = n; return; }
        double dt = (n - sistT) / 1000.0; sistT = n;
        if (dt <= 0 || dt > 2 || Double.isNaN(f)) return;
        if (f > 3) { oktSek += dt; oktKm += f * dt / 3600.0; }
        if (grense > 0 && forrigeGrense > 0 && grense < forrigeGrense) fristT = n + 10000;
        forrigeGrense = grense;
        boolean over = grense > 0 && f > grense + 5 && n > fristT;
        if (over) { overSek += dt; if (overStartT == 0) overStartT = n; } else overStartT = 0;
        if (lyd && over && n - overStartT > 3000 && n - pipT > 4000 && tone != null) { pipT = n; try { tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 250); } catch (Exception ignored) { } }
        double rp = bilFersk() ? bilRpm : Double.NaN;
        if (f > 3 && !Double.isNaN(rp) && rp >= 1500 && rp <= 2500 && (grense <= 0 || f <= grense)) gronnSek += dt;
        if (f > 3 && Double.isNaN(rp) && (grense <= 0 || f <= grense)) gronnSek += dt;   // uten bil: riktig fart teller
        if (f > fartMaks) fartMaks = f;
        if (f > 8) stoppTalt = false;
        if (f < 1.5 && !stoppTalt) { stoppTalt = true; if (fartMaks > 15 && n - hardT > 8000) { rolig++; hend("+2 ROLIG STOPP"); } fartMaks = 0; }
        if (bilFersk()) {
            String gh = ghost == null ? "" : ghost.trim();
            if (!gh.isEmpty() && !gh.equals(ghostMaal)) { ghostMaal = gh; ghostT = n; }
            if (!ghostMaal.isEmpty() && gear.trim().equals(ghostMaal) && n - ghostT < 6000) { girOk++; hend("+2 GIRFORSLAG FULGT"); ghostMaal = ""; }
            if (!ghostMaal.isEmpty() && n - ghostT >= 6000 && gh.isEmpty()) ghostMaal = "";
            if (!Double.isNaN(rp) && rp > 3000 && f > 3 && n - turtT > 5000) { turt++; turtT = n; hend("\u22125 H\u00d8YT TURTALL"); }
        }
        if (n - histT[(histPos + 7) % 8] >= 250) { hist[histPos] = f; histT[histPos] = n; histPos = (histPos + 1) % 8; }
        int j = (histPos + 4) % 8; double f1 = hist[j]; long t1 = histT[j];
        if (t1 != 0 && n - t1 > 700 && n - t1 < 1600) {
            double aks = (f - f1) / ((n - t1) / 1000.0);
            if (aks < -12 && f1 > 15 && n - hardT > 4000) { hard++; hardT = n; hend("\u221210 HARD BREMS"); if (tone != null) try { tone.startTone(ToneGenerator.TONE_PROP_NACK, 300); } catch (Exception ignored) { } }
            if (iStart && aks > maksAks) maksAks = aks;
        }
        if (f < 2) { if (stoppT == 0) stoppT = n; if (n - stoppT > 2000) { iStart = true; maksAks = 0; } } else stoppT = 0;
        if (iStart && f > 20) { iStart = false; starter++; if (maksAks < 8) { myke++; hend("+3 MYK START"); } }
        if ((int) (gronnSek / 60) > gronnMinSist) { gronnMinSist = (int) (gronnSek / 60); hend(bilFersk() ? "+1 RIKTIG TURTALL" : "+1 FIN FART"); }
        if ((int) (overSek / 5) > overSist) { overSist = (int) (overSek / 5); hend("\u22121 OVER FARTSGRENSA"); }
        if (n - lagretT > 20000) { lagretT = n; lagre(); }
    }

    void les() {
        myke = pref.getInt("myke", 0); starter = pref.getInt("starter", 0); rolig = pref.getInt("rolig", 0); girOk = pref.getInt("girOk", 0);
        hard = pref.getInt("hard", 0); turt = pref.getInt("turt", 0);
        gronnSek = pref.getFloat("gronn", 0); overSek = pref.getFloat("over", 0); oktSek = pref.getFloat("oktSek", 0); oktKm = pref.getFloat("oktKm", 0);
        gronnMinSist = (int) (gronnSek / 60); overSist = (int) (overSek / 5); lyd = pref.getBoolean("lyd", true);
    }
    void lagre() {
        pref.edit().putInt("myke", myke).putInt("starter", starter).putInt("rolig", rolig).putInt("girOk", girOk).putInt("hard", hard).putInt("turt", turt)
            .putFloat("gronn", (float) gronnSek).putFloat("over", (float) overSek).putFloat("oktSek", (float) oktSek).putFloat("oktKm", (float) oktKm).putBoolean("lyd", lyd).apply();
    }
    void nyOkt() {
        if (oktSek >= 60) {
            Calendar k = Calendar.getInstance();
            String d = String.format(Locale.US, "%02d.%02d %02d:%02d", k.get(Calendar.DAY_OF_MONTH), k.get(Calendar.MONTH) + 1, k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE));
            String ny = d + "|" + String.format(Locale.US, "%.1f", oktKm) + "|" + (int) (oktSek / 60) + "|" + poeng();
            String gml = pref.getString("arkiv", "");
            String[] dl = gml.isEmpty() ? new String[0] : gml.split(";");
            StringBuilder sb = new StringBuilder(ny);
            for (int i = 0; i < dl.length && i < 19; i++) sb.append(';').append(dl[i]);
            int best = Math.max(pref.getInt("best", Integer.MIN_VALUE), poeng());
            pref.edit().putString("arkiv", sb.toString()).putInt("best", best).apply();
        }
        myke = starter = rolig = girOk = hard = turt = 0; gronnSek = overSek = oktSek = oktKm = 0; gronnMinSist = overSist = 0; hend = "";
        lagre();
    }

    void handling(String a) {
        if (a.equals("SKILT")) { skiltMeny = !skiltMeny; return; }
        if (a.equals("G:AUTO")) { auto = true; manVei = -2; grense = autoGrense; skiltMeny = false; return; }
        if (a.startsWith("G:")) { grense = Integer.parseInt(a.substring(2)); auto = false; manVei = veiNr; skiltMeny = false; return; }
        if (a.equals("NY")) {
            new AlertDialog.Builder(this).setTitle("Start ny \u00f8kt?").setMessage("\u00d8kta du har n\u00e5 (" + poeng() + " poeng) lagres i listen.")
                .setPositiveButton("JA", (d, w) -> nyOkt()).setNegativeButton("NEI", null).show();
            return;
        }
        if (a.equals("OKTER")) { visOkter = true; return; }
        if (a.equals("LUKK")) { visOkter = false; visHjelp = false; return; }
        if (a.equals("LYD")) { lyd = !lyd; lagre(); return; }
        if (a.equals("HJELP")) { visHjelp = true; return; }
    }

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

    // ================= TEGNING =================
    static final int SVART = Color.rgb(0, 0, 0), KORT = Color.rgb(18, 18, 18), KANT = Color.rgb(48, 48, 48), TEKST = Color.rgb(242, 242, 242), DEMP = Color.rgb(150, 150, 150);
    static final int GRONN = Color.rgb(61, 214, 120), ROED = Color.rgb(255, 82, 82), GUL = Color.rgb(255, 196, 60), ORANSJE = Color.rgb(255, 140, 40), BLAA = Color.rgb(90, 170, 255);

    class Knapp { RectF r; String a; Knapp(RectF r, String a) { this.r = r; this.a = a; } }

    class Tavle extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Knapp> knapper = new ArrayList<>();
        RectF lys = null; long lysT = 0;
        float W, H;
        Tavle(Context c) { super(c); p.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL)); }

        void tekst(Canvas c, String t, float x, float y, float sz, int farge, Paint.Align al, boolean fet) {
            p.setStyle(Paint.Style.FILL); p.setColor(farge); p.setTextSize(sz * s); p.setTextAlign(al);
            p.setTypeface(Typeface.create("sans-serif-condensed", fet ? Typeface.BOLD : Typeface.NORMAL));
            c.drawText(t, x, y, p);
        }
        void kort(Canvas c, RectF r, int kant) {
            p.setStyle(Paint.Style.FILL); p.setColor(KORT); c.drawRoundRect(r, 16 * s, 16 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f * s); p.setColor(kant); c.drawRoundRect(r, 16 * s, 16 * s, p);
        }
        void knapp(Canvas c, RectF r, String t, int farge, String a) {
            p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(40, Color.red(farge), Color.green(farge), Color.blue(farge))); c.drawRoundRect(r, 14 * s, 14 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(farge); c.drawRoundRect(r, 14 * s, 14 * s, p);
            tekst(c, t, r.centerX(), r.centerY() + 7 * s, 18, TEKST, Paint.Align.CENTER, true);
            knapper.add(new Knapp(r, a));
        }
        void skilt(Canvas c, float x, float y, float d, int g, boolean blink) {
            if (g > 0) {
                p.setStyle(Paint.Style.FILL); p.setColor(blink ? Color.rgb(255, 230, 120) : Color.WHITE); c.drawCircle(x, y, d / 2, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(d * 0.09f); p.setColor(Color.rgb(232, 52, 44)); c.drawCircle(x, y, d / 2 - d * 0.045f, p);
                tekst(c, "" + g, x, y + d * 0.17f, d * (g >= 100 ? 0.4f : 0.48f) / s, Color.rgb(17, 17, 17), Paint.Align.CENTER, true);
            } else {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * s); p.setColor(KANT); c.drawCircle(x, y, d / 2, p);
                tekst(c, "?", x, y + d * 0.17f, d * 0.48f / s, DEMP, Paint.Align.CENTER, true);
            }
        }

        @Override protected void onDraw(Canvas c) {
            W = getWidth(); H = getHeight(); knapper.clear();
            c.drawColor(SVART);
            if (visOkter) { okter(c); lysTegn(c); return; }
            if (visHjelp) { hjelp(c); lysTegn(c); return; }
            long n = System.currentTimeMillis();
            float m = 14 * s, y = 34 * s + m;
            // statuslinje
            boolean bil = bilFersk();
            String st = bil ? "\u25cf CARAVELLE \u00b7 turtall og gir" : (n - gpsT < 3000 ? "\u25cf GPS" + (gpsNoy > 0 ? " \u00b1" + Math.round(gpsNoy) + " m" : "") : (gpsPaa ? "\u25cb venter p\u00e5 GPS" : "\u25cb GPS av \u2013 gi tillatelse"));
            tekst(c, st, m, y - 8 * s, 14, bil ? GRONN : (n - gpsT < 3000 ? BLAA : GUL), Paint.Align.LEFT, true);
            RectF lr = new RectF(W - m - 150 * s, y - 34 * s, W - m - 80 * s, y);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f * s); p.setColor(KANT); c.drawRoundRect(lr, 10 * s, 10 * s, p);
            tekst(c, lyd ? "LYD P\u00c5" : "LYD AV", lr.centerX(), lr.centerY() + 5 * s, 13, lyd ? TEKST : DEMP, Paint.Align.CENTER, true); knapper.add(new Knapp(lr, "LYD"));
            RectF hr = new RectF(W - m - 70 * s, y - 34 * s, W - m, y);
            p.setColor(KANT); p.setStyle(Paint.Style.STROKE); c.drawRoundRect(hr, 10 * s, 10 * s, p);
            tekst(c, "REGLER", hr.centerX(), hr.centerY() + 5 * s, 13, TEKST, Paint.Align.CENTER, true); knapper.add(new Knapp(hr, "HJELP"));
            y += 14 * s;
            // skilt og fart
            float d = Math.min(W * 0.38f, 150 * s), sx = m + d / 2, sy = y + d / 2;
            boolean frist = n < fristT;
            skilt(c, sx, sy, d, grense, frist && (n / 300) % 2 == 0);
            knapper.add(new Knapp(new RectF(sx - d / 2, sy - d / 2, sx + d / 2, sy + d / 2), "SKILT"));
            boolean autoOk = auto && autoGrense > 0;
            tekst(c, frist ? "NY GRENSE \u2013 10 S" : (auto ? (autoOk ? "\u25cf AUTO" : "AUTO \u00b7 venter") : "VALGT SELV"), sx, sy + d / 2 + 20 * s, 13, frist ? GUL : (autoOk ? GRONN : GUL), Paint.Align.CENTER, true);
            double f = fart();
            int over = (grense > 0 && !Double.isNaN(f)) ? (int) Math.round(f - grense) : -99;
            int farge = grense <= 0 || Double.isNaN(f) ? TEKST : (over <= 0 ? GRONN : (over <= 5 ? ORANSJE : ROED));
            float fx = (sx + d / 2 + W - m) / 2;
            tekst(c, Double.isNaN(f) ? "\u2013" : "" + Math.round(f), fx, sy + d * 0.3f, d * 0.75f / s, farge, Paint.Align.CENTER, true);
            tekst(c, "km/t", fx, sy + d * 0.3f + 22 * s, 14, DEMP, Paint.Align.CENTER, false);
            y = sy + d / 2 + 34 * s;
            String vt = grense <= 0 ? "trykk p\u00e5 skiltet for \u00e5 velge grense" : (over <= 0 || Double.isNaN(f) ? "under grensa \u2013 bra" : (over <= 5 ? "litt over \u2013 slakk av" : "FOR FORT"));
            tekst(c, vt, W / 2, y, 17, farge, Paint.Align.CENTER, true);
            tekst(c, auto ? (autoGrense > 0 ? vei : (fg.klar ? (n - gpsT < 3000 ? "fant ikke veien i kartet" : "") : (fg.feil.isEmpty() ? "laster kart ..." : fg.feil))) : "", W / 2, y + 20 * s, 13, DEMP, Paint.Align.CENTER, false);
            y += 34 * s;
            if (skiltMeny) {
                RectF mr = new RectF(m, y, W - m, y + 3 * 58 * s + 16 * s);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.rgb(12, 12, 12)); c.drawRoundRect(mr, 16 * s, 16 * s, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(GUL); c.drawRoundRect(mr, 16 * s, 16 * s, p);
                String[] v = { "30", "40", "50", "60", "70", "80", "90", "110", "AUTO" };
                float bw = (mr.width() - 16 * s - 2 * 8 * s) / 3, bh = 50 * s;
                for (int i = 0; i < 9; i++) {
                    RectF r = new RectF(mr.left + 8 * s + (i % 3) * (bw + 8 * s), mr.top + 8 * s + (i / 3) * (bh + 8 * s), mr.left + 8 * s + (i % 3) * (bw + 8 * s) + bw, mr.top + 8 * s + (i / 3) * (bh + 8 * s) + bh);
                    boolean valgt = i == 8 ? auto : (!auto && grense == Integer.parseInt(v[i]));
                    p.setStyle(Paint.Style.FILL); p.setColor(valgt ? Color.rgb(50, 36, 10) : KORT); c.drawRoundRect(r, 12 * s, 12 * s, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(valgt ? GUL : KANT); c.drawRoundRect(r, 12 * s, 12 * s, p);
                    tekst(c, v[i], r.centerX(), r.centerY() + 8 * s, 22, TEKST, Paint.Align.CENTER, true);
                    knapper.add(new Knapp(r, "G:" + v[i]));
                }
                y = mr.bottom + 12 * s;
            }
            // skaar
            int pg = poeng();
            float bunnKnapp = H - m - 58 * s;
            float rest = bunnKnapp - 12 * s - y;
            float skH = Math.min(150 * s, rest * 0.42f);
            RectF sr = new RectF(m, y, bil ? W * 0.64f : W - m, y + skH);
            kort(c, sr, pg >= 0 ? GRONN : ROED);
            tekst(c, "POENG", sr.left + 14 * s, sr.top + 24 * s, 14, DEMP, Paint.Align.LEFT, true);
            tekst(c, "" + pg, sr.centerX(), sr.top + skH * 0.78f, skH * 0.55f / s, pg >= 0 ? GRONN : ROED, Paint.Align.CENTER, true);
            if (bil) {   // gir fra bilen
                RectF gr = new RectF(sr.right + 10 * s, y, W - m, y + skH);
                kort(c, gr, ghost.isEmpty() ? KANT : ORANSJE);
                tekst(c, "GIR", gr.centerX(), gr.top + 22 * s, 13, GUL, Paint.Align.CENTER, true);
                tekst(c, gear.isEmpty() ? "\u2013" : gear, gr.centerX(), gr.top + skH * 0.72f, skH * 0.45f / s, TEKST, Paint.Align.CENTER, true);
                if (!ghost.isEmpty() && !ghost.equals(gear)) tekst(c, "\u2192 " + ghost, gr.centerX(), gr.bottom - 10 * s, 16, ORANSJE, Paint.Align.CENTER, true);
            }
            y = sr.bottom + 8 * s;
            if (!hend.isEmpty() && n - hendT < 6000) tekst(c, hend, W / 2, y + 26 * s, 24, hend.startsWith("+") ? GRONN : ROED, Paint.Align.CENTER, true);
            y += 40 * s;
            // tellere
            String[][] t = {
                { "MYKE STARTER", myke + " av " + starter, "+" + myke * 3 },
                { "ROLIGE STOPP", "" + rolig, "+" + rolig * 2 },
                { bil ? "RIKTIG TURTALL" : "FIN FART", (int) (gronnSek / 60) + " min", "+" + (int) (gronnSek / 60) },
                { "GIRFORSLAG FULGT", bil || girOk > 0 ? "" + girOk : "i Caravellen", "+" + girOk * 2 },
                { "HARDE BREMSINGER", "" + hard, hard > 0 ? "\u2212" + hard * 10 : "0" },
                { "OVER FARTSGRENSA", (int) overSek + " s", (int) (overSek / 5) > 0 ? "\u2212" + (int) (overSek / 5) : "0" },
                { "H\u00d8YT TURTALL", bil || turt > 0 ? "" + turt : "i Caravellen", turt > 0 ? "\u2212" + turt * 5 : "0" },
                { "DENNE \u00d8KTA", (int) (oktSek / 60) + " min", String.format(Locale.US, "%.1f km", oktKm) } };
            float rh = Math.max(30 * s, (bunnKnapp - 10 * s - y) / 8f);
            for (int i = 0; i < t.length && y + rh <= bunnKnapp; i++) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1 * s); p.setColor(Color.rgb(32, 32, 32)); c.drawLine(m, y + rh, W - m, y + rh, p);
                tekst(c, t[i][0], m, y + rh * 0.66f, 14, DEMP, Paint.Align.LEFT, true);
                tekst(c, t[i][1], W * 0.68f, y + rh * 0.66f, 16, TEKST, Paint.Align.RIGHT, true);
                int fa = t[i][2].startsWith("+") && !t[i][2].equals("+0") ? GRONN : (t[i][2].startsWith("\u2212") ? ROED : DEMP);
                tekst(c, t[i][2], W - m, y + rh * 0.66f, 16, i == 7 ? DEMP : fa, Paint.Align.RIGHT, true);
                y += rh;
            }
            float bw = (W - 2 * m - 10 * s) / 2;
            knapp(c, new RectF(m, H - m - 58 * s, m + bw, H - m), "START NY \u00d8KT", GRONN, "NY");
            knapp(c, new RectF(m + bw + 10 * s, H - m - 58 * s, W - m, H - m), "\u00d8KTER", BLAA, "OKTER");
            lysTegn(c);
        }

        void lysTegn(Canvas c) {
            long n = System.currentTimeMillis();
            if (lys != null && n - lysT < 450) {
                int a = (int) (110 * (1 - (n - lysT) / 450f));
                p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(a, 255, 255, 255)); c.drawRoundRect(lys, 14 * s, 14 * s, p);
            }
        }

        void okter(Canvas c) {
            float m = 14 * s, y = 46 * s;
            tekst(c, "\u00d8KTER", m, y, 24, GUL, Paint.Align.LEFT, true);
            int best = pref.getInt("best", Integer.MIN_VALUE);
            tekst(c, "beste: " + (best == Integer.MIN_VALUE ? "\u2013" : best + " poeng"), W - m, y, 16, GUL, Paint.Align.RIGHT, true);
            y += 30 * s;
            tekst(c, "n\u00e5: " + poeng() + " poeng \u00b7 " + (int) (oktSek / 60) + " min \u00b7 " + String.format(Locale.US, "%.1f", oktKm) + " km", m, y, 15, TEKST, Paint.Align.LEFT, false);
            y += 30 * s;
            String ark = pref.getString("arkiv", "");
            String[] dl = ark.isEmpty() ? new String[0] : ark.split(";");
            if (dl.length == 0) tekst(c, "ingen lagret enn\u00e5 \u2013 START NY \u00d8KT lagrer \u00f8kta", m, y, 14, DEMP, Paint.Align.LEFT, false);
            for (int i = 0; i < dl.length && y < H - 100 * s; i++, y += 36 * s) {
                String[] x = dl[i].split("\\|");
                if (x.length < 4) continue;
                tekst(c, x[0], m, y, 16, TEKST, Paint.Align.LEFT, false);
                tekst(c, x[1] + " km \u00b7 " + x[2] + " min", W * 0.66f, y, 14, DEMP, Paint.Align.RIGHT, false);
                int pv = 0; try { pv = Integer.parseInt(x[3]); } catch (Exception ignored) { }
                tekst(c, x[3], W - m, y, 18, pv >= 0 ? GRONN : ROED, Paint.Align.RIGHT, true);
            }
            knapp(c, new RectF(m, H - m - 58 * s, W - m, H - m), "LUKK", GUL, "LUKK");
        }

        void hjelp(Canvas c) {
            float m = 16 * s, y = 46 * s;
            tekst(c, "SLIK F\u00c5R DU POENG", m, y, 22, GUL, Paint.Align.LEFT, true); y += 36 * s;
            String[][] r = {
                { "+3", "myk start fra stillstand (rolig opp til 20 km/t)" },
                { "+2", "rolig stopp uten hard brems" },
                { "+1", "hvert minutt under grensa (i Caravellen: og turtall 1500\u20132500)" },
                { "+2", "girforslaget fulgt innen 6 s (i Caravellen)" },
                { "\u221210", "hard brems" },
                { "\u22125", "turtall over 3000 (i Caravellen)" },
                { "\u22121", "hvert 5. sekund over grensa (10 s frist n\u00e5r grensa g\u00e5r ned)" } };
            for (String[] x : r) {
                tekst(c, x[0], m, y, 20, x[0].startsWith("+") ? GRONN : ROED, Paint.Align.LEFT, true);
                tekst(c, x[1], m + 50 * s, y, 15, TEKST, Paint.Align.LEFT, false);
                y += 34 * s;
            }
            y += 10 * s;
            tekst(c, "Trykk p\u00e5 skiltet for \u00e5 velge grense selv, eller AUTO.", m, y, 14, DEMP, Paint.Align.LEFT, false); y += 24 * s;
            tekst(c, "I Caravellen: koble telefonen til Caravelle-nett,", m, y, 14, DEMP, Paint.Align.LEFT, false); y += 20 * s;
            tekst(c, "s\u00e5 kommer turtall og gir fra bilen av seg selv.", m, y, 14, DEMP, Paint.Align.LEFT, false); y += 24 * s;
            tekst(c, "Legg telefonen i holderen \u2013 ikke ta i den mens du kj\u00f8rer.", m, y, 14, GUL, Paint.Align.LEFT, true);
            knapp(c, new RectF(m, H - m - 58 * s, W - m, H - m), "LUKK", GUL, "LUKK");
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                for (int i = knapper.size() - 1; i >= 0; i--) if (knapper.get(i).r.contains(e.getX(), e.getY())) { lys = knapper.get(i).r; lysT = System.currentTimeMillis(); invalidate(); break; }
                return true;
            }
            if (e.getAction() == MotionEvent.ACTION_UP) {
                for (int i = knapper.size() - 1; i >= 0; i--) if (knapper.get(i).r.contains(e.getX(), e.getY())) { handling(knapper.get(i).a); invalidate(); return true; }
                if (skiltMeny) { skiltMeny = false; invalidate(); }
            }
            return true;
        }
    }

}
