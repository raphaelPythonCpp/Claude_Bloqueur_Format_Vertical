package fr.bloqueur.vertical;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.atomic.AtomicBoolean;

/** Au démarrage, après une mise à jour, chaque nuit, au début et à la fin du verrou : vérifier la date. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            Engine engine = Engine.get(context);
            engine.releaseAdminIfNeeded();
            PendingResult pending = goAsync();
            // Android n'attend pas indéfiniment : rendre la main même si les serveurs d'heure tardent.
            AtomicBoolean finished = new AtomicBoolean();
            Runnable finish = () -> {
                if (!finished.getAndSet(true)) pending.finish();
            };
            new Handler(Looper.getMainLooper()).postDelayed(finish, 8000);
            engine.refreshTime(60_000L, () -> {
                try {
                    engine.releaseAdminIfNeeded();
                    engine.finishSetupIfReady();
                    engine.scheduleCheck();
                    Notifier.update(context);
                    BlockerService.check();
                } finally {
                    finish.run();
                }
            });
        } catch (RuntimeException e) {
            Log.e(Engine.TAG, "démarrage", e);
        }
    }
}
