package fr.bloqueur.vertical;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

import fr.bloqueur.vertical.core.State;

/**
 * Administrateur d'appareil sans pouvoir réel sur le téléphone (voir device_admin.xml) : tant qu'il est actif,
 * Android refuse la désinstallation. C'est la dernière autorisation demandée. Avant le 1er janvier, le bouton « Désinstaller »
 * de l'appli le retire ; à la date de fin, il se retire tout seul.
 */
public class AdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context context, Intent intent) {
        Engine engine = Engine.get(context);
        engine.finishSetupIfReady();
        engine.scheduleCheck();
        Notifier.update(context);
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Notifier.update(context);
    }

    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        Engine engine = Engine.get(context);
        if (engine.mode() != State.Mode.LOCKED) return null;
        // L'utilisateur vient de toucher « Désactiver » : quitter la page avant qu'il ne puisse confirmer.
        BlockerService.leave();
        return context.getString(R.string.admin_warning);
    }
}
