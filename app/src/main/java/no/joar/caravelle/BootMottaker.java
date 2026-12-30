package no.joar.caravelle;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

/** 3.8: starter appen av seg selv naar radioen slaar seg paa, og legger den i bakgrunnen. */
public class BootMottaker extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(ctx)) return;   // Android 10+: trenger "vis over andre apper"
            Intent a = new Intent(ctx, MainActivity.class);
            a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.putExtra("fraOppstart", true);
            ctx.startActivity(a);
        } catch (Exception ignored) { }
    }
}
