package fr.bloqueur.vertical;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import fr.bloqueur.vertical.core.State;

/**
 * La notification : « Bloqueur actif » avec les jours restants, ou l'alerte « Protection incomplète » dès
 * qu'une autorisation manque.
 */
final class Notifier {
    private static final int STATUS_ID = 1, ALERT_ID = 2;
    private static final String NORMAL = "etat", ALERT = "alerte";

    private Notifier() {
    }

    static void update(Context context) {
        update(context, false);
    }

    /** @param again refaire sonner l'alerte si une autorisation manque toujours (vérification horaire) */
    static void update(Context context, boolean again) {
        try {
            Engine engine = Engine.get(context);
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            State.Mode mode = engine.mode();
            boolean service = engine.serviceEnabled();
            // Rien à signaler une fois terminé, ou tant que le blocage n'a jamais été mis en route.
            if (mode == State.Mode.EXPIRED || (!engine.state.introAccepted() && !service)) {
                manager.cancelAll();
                return;
            }
            int missing = 0;
            if (!service) {
                missing = R.string.notification_need_service;
            } else if (!engine.adminActive()) {
                missing = R.string.notification_need_admin;
            } else if (!engine.batteryUnrestricted()) {
                missing = R.string.notification_need_battery;
            } else if (mode == State.Mode.BEFORE && engine.shortcutAssigned()) {
                missing = R.string.notification_shortcut;
            }

            manager.createNotificationChannel(new NotificationChannel(NORMAL,
                    context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW));
            manager.createNotificationChannel(new NotificationChannel(ALERT,
                    context.getString(R.string.notification_incomplete), NotificationManager.IMPORTANCE_HIGH));
            PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                    PendingIntent.FLAG_IMMUTABLE);
            int days = (int) engine.daysLeft();
            // Deux notifications distinctes : verrou commencé, l'alerte sonne dès qu'une autorisation saute.
            // Avant, le rappel reste discret pour ne pas masquer les écrans.
            boolean alarm = missing != 0 && mode == State.Mode.LOCKED;
            boolean before = mode == State.Mode.BEFORE;
            int title = missing != 0 ? R.string.notification_incomplete
                    : before && !engine.state.trialOn() ? R.string.notification_off : R.string.notification_active;
            String text = missing != 0 ? context.getString(missing)
                    : before ? context.getString(R.string.notification_before)
                    : context.getResources().getQuantityString(R.plurals.notification_days, days, days);
            Notification.Builder n = new Notification.Builder(context, alarm ? ALERT : NORMAL)
                    .setSmallIcon(R.drawable.ic_status)
                    .setColor(context.getColor(R.color.brand))
                    .setContentTitle(context.getString(title))
                    .setContentText(text)
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setShowWhen(false);
            if (missing != 0) {
                n.addAction(new Notification.Action.Builder(null, context.getString(R.string.activate), open).build());
            }
            if (alarm && again) manager.cancel(ALERT_ID);
            manager.cancel(alarm ? STATUS_ID : ALERT_ID);
            manager.notify(alarm ? ALERT_ID : STATUS_ID, n.build());
        } catch (RuntimeException e) {
            Log.e(Engine.TAG, "notification", e);
        }
    }
}
