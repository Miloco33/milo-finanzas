package ar.milo.finanzas;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Bundle;

/** Synthetic sender in the test APK. Uses platform classes because it runs outside instrumentation. */
public final class NotificationFixtureActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String scenario = getIntent().getStringExtra("scenario");
        String title = "Pago realizado";
        String body;
        if ("payment".equals(scenario)) {
            body = "ARS 4.321,09\nReferencia: prueba-432109";
        } else if ("review".equals(scenario)) {
            body = "ARS 8,25";
        } else if ("audit".equals(scenario)) {
            body = "ARS 9,87";
        } else if ("secret".equals(scenario)) {
            body = "ARS 10,00\nTu código de seguridad es 123456";
        } else {
            finish();
            return;
        }

        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(
                "fixtures", "Ejemplos sintéticos", NotificationManager.IMPORTANCE_DEFAULT));
        Notification notification = new Notification.Builder(this, "fixtures")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .build();
        manager.notify(getIntent().getIntExtra("sequence", 1), notification);
        finish();
    }
}
