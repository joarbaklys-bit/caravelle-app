package no.joar.ovelse;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

// 3.18: holder appen i forgrunnen med et lite varsel, saa GPS-en virker ogsaa naar CarPlay ligger oeverst
public class GpsTjeneste extends Service {
    static final String KANAL = "caravelle_gps";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Notification.Builder b;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null && nm.getNotificationChannel(KANAL) == null)
                    nm.createNotificationChannel(new NotificationChannel(KANAL, "GPS for fartsgrense", NotificationManager.IMPORTANCE_LOW));
                b = new Notification.Builder(this, KANAL);
            } else {
                b = new Notification.Builder(this);
            }
            Intent aapne = new Intent(this, MainActivity.class);
            aapne.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 0, aapne, Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            b.setContentTitle("\u00d8velseskj\u00f8ring \u2013 GPS aktiv").setContentText("M\u00e5ler farten og poengene").setSmallIcon(android.R.drawable.ic_menu_compass).setOngoing(true).setContentIntent(pi);
            Notification n = b.build();
            if (Build.VERSION.SDK_INT >= 29) startForeground(31, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(31, n);
        } catch (Exception e) {
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
