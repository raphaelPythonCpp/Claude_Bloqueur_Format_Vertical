package fr.bloqueur.vertical;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.net.HttpURLConnection;
import java.net.URL;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import fr.bloqueur.vertical.core.State;
import fr.bloqueur.vertical.core.Stats;
import fr.bloqueur.vertical.core.Store;
import fr.bloqueur.vertical.core.TimeKeeper;

/** État de l'appli, partagé par le service, l'écran principal et les récepteurs. */
final class Engine {
    static final String TAG = "Bloqueur";
    static final String ACTION_CHECK = "fr.bloqueur.vertical.CHECK";

    /** Réglages d'Android qui listent les services visés par un raccourci d'accessibilité. */
    private static final String[] SHORTCUT_SETTINGS = {"accessibility_shortcut_target_service",
            "accessibility_button_targets", "accessibility_gesture_targets"};
    /**
     * Serveurs dont l'en-tête « Date » (connexion chiffrée) donne l'heure réelle, essayés dans l'ordre jusqu'au
     * premier qui répond. Fournisseurs différents : après une longue extinction, seule une telle réponse permet de
     * voir que le 1er juin est passé (l'heure réseau d'Android, falsifiable, n'y suffit pas).
     */
    private static final String[] TIME_SERVERS = {"https://www.google.com/generate_204",
            "https://www.cloudflare.com/cdn-cgi/trace", "https://www.apple.com/library/test/success.html",
            "https://www.microsoft.com/", "https://github.com/"};

    private static Engine instance;

    private final Context context;
    static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    final State state;
    final Stats stats;
    private final TimeKeeper keeper;
    private long lastClockSample = -3_600_000L;
    private long lastWebSample = -3_600_000L;
    private boolean fetching;

    static synchronized Engine get(Context context) {
        if (instance == null) instance = new Engine(context.getApplicationContext());
        return instance;
    }

    private Engine(Context context) {
        this.context = context;
        Store store = store("etat");
        state = new State(store);
        keeper = new TimeKeeper(store);
        stats = new Stats(store("compteur"));
    }

    private Store store(String name) {
        SharedPreferences prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE);
        return new Store() {
            @Override
            public long get(String key, long def) {
                return prefs.getLong(key, def);
            }

            @Override
            public void put(String key, long value) {
                prefs.edit().putLong(key, value).apply();
            }
        };
    }

    long elapsed() {
        return SystemClock.elapsedRealtime();
    }

    long boot() {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
    }

    synchronized boolean expired() {
        sampleSystemClocks();
        return keeper.expired(elapsed(), boot(), System.currentTimeMillis());
    }

    private synchronized boolean started() {
        sampleSystemClocks();
        return keeper.started(elapsed(), boot(), System.currentTimeMillis());
    }

    /** Le verrou a commencé d'après une heure sûre (et non d'après la seule horloge du téléphone). */
    boolean startConfirmed() {
        return keeper.startConfirmed();
    }

    State.Mode mode() {
        return State.mode(started(), expired());
    }

    /** L'heure fiable si on en a une, sinon celle du téléphone (affichage et compteur seulement). */
    synchronized long now() {
        sampleSystemClocks();
        long now = keeper.now(elapsed(), boot());
        return now > 0 ? now : System.currentTimeMillis();
    }

    /** Jours restants jusqu'au 1er juin ; le compte ne commence qu'au 1er janvier. */
    long daysLeft() {
        return expired() ? 0 : Math.max(1, TimeKeeper.daysLeft(Math.max(now(), TimeKeeper.START)));
    }

    /** Le jour en cours à Paris, pour le compteur. */
    long today() {
        return Instant.ofEpochMilli(now()).atZone(PARIS).toLocalDate().toEpochDay();
    }

    /** Heure fiable disponible depuis le dernier démarrage (nécessaire pour verrouiller). */
    synchronized boolean hasTrustedTime() {
        sampleSystemClocks();
        return keeper.hasTrusted(boot());
    }

    /**
     * Heure réseau tenue par Android, insensible au réglage manuel de l'heure. (L'heure des satellites est
     * écartée : une application de fausse position peut la falsifier.)
     */
    private synchronized void sampleSystemClocks() {
        long e = elapsed();
        if (e - lastClockSample < 15 * 60_000L && keeper.hasTrusted(boot())) return;
        lastClockSample = e;
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                keeper.networkSample(SystemClock.currentNetworkTimeClock().millis(), elapsed(), boot());
            } catch (RuntimeException unavailable) {
                // Pas encore d'heure réseau depuis le démarrage.
            }
        }
    }

    /**
     * Demande l'heure à un serveur, au plus toutes les {@code maxAge} millisecondes. {@code done} (facultatif)
     * est toujours appelé sur le fil principal.
     */
    void refreshTime(long maxAge, Runnable done) {
        Handler main = new Handler(Looper.getMainLooper());
        synchronized (this) {
            boolean fresh = keeper.hasTrusted(boot()) && elapsed() - lastWebSample < maxAge;
            if (fresh || fetching) {
                if (done != null) main.postDelayed(done, fetching ? 6000 : 0);
                return;
            }
            fetching = true;
        }
        new Thread(() -> {
            try {
                fetchWebTime();
            } finally {
                synchronized (Engine.this) {
                    fetching = false;
                }
                if (done != null) main.post(done);
            }
        }, "heure").start();
    }

    private void fetchWebTime() {
        for (String server : TIME_SERVERS) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(server).openConnection();
                c.setRequestMethod("HEAD");
                c.setConnectTimeout(4000);
                c.setReadTimeout(4000);
                c.setUseCaches(false);
                c.setInstanceFollowRedirects(false);
                c.getResponseCode();
                long date = c.getDate();
                // Une réponse sortie d'un cache porte une heure périmée.
                if (date > 0 && c.getHeaderFieldLong("Age", 0) <= 60) {
                    synchronized (this) {
                        lastWebSample = elapsed();
                        keeper.webSample(date, elapsed(), boot());
                    }
                    return;
                }
            } catch (Exception offline) {
                Log.i(TAG, "heure indisponible via " + server);
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------ administrateur d'appareil

    ComponentName admin() {
        return new ComponentName(context, AdminReceiver.class);
    }

    boolean adminActive() {
        return context.getSystemService(DevicePolicyManager.class).isAdminActive(admin());
    }

    /** À la date de fin, retire l'administrateur : plus rien ne doit retenir la désinstallation. */
    void releaseAdminIfNeeded() {
        if (expired()) removeAdmin();
    }

    /** Avant le 1er janvier (et après le 1er juin) : l'utilisateur demande à désinstaller. */
    void releaseAdminForUninstall() {
        if (mode() != State.Mode.LOCKED) removeAdmin();
    }

    private void removeAdmin() {
        try {
            if (adminActive()) context.getSystemService(DevicePolicyManager.class).removeActiveAdmin(admin());
        } catch (RuntimeException e) {
            Log.e(TAG, "retrait de l'administrateur", e);
        }
    }

    boolean serviceEnabled() {
        return listsService(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
    }

    /**
     * Vrai si un raccourci d'accessibilité (touches de volume, bouton, geste, tuile) vise le service : il
     * suffirait à le couper. Réglage illisible sur certains téléphones : alors faux.
     */
    boolean shortcutAssigned() {
        for (String key : SHORTCUT_SETTINGS) {
            if (listsService(key)) return true;
        }
        return false;
    }

    private boolean listsService(String secureSetting) {
        try {
            String value = Settings.Secure.getString(context.getContentResolver(), secureSetting);
            if (value == null) return false;
            ComponentName mine = new ComponentName(context, BlockerService.class);
            for (String s : value.split(":")) {
                if (mine.equals(ComponentName.unflattenFromString(s))) return true;
            }
        } catch (SecurityException hidden) {
            Log.i(TAG, "réglage illisible : " + secureSetting);
        }
        return false;
    }

    boolean batteryUnrestricted() {
        return context.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(context.getPackageName());
    }

    boolean notificationsAllowed() {
        return context.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    /** Ce qui manque encore pour que tout soit en place. */
    State.Step step() {
        return state.step(notificationsAllowed(), batteryUnrestricted(), serviceEnabled(), adminActive(),
                hasTrustedTime());
    }

    /** Note que la mise en route est terminée dès que tout est accordé. */
    synchronized void finishSetupIfReady() {
        try {
            if (state.setupDone() || expired()) return;
            if (state.finishSetup(step())) {
                stats.start(today());
                scheduleCheck();
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "mise en route", e);
        }
    }

    /**
     * Prochains réveils : à minuit (Paris) pour le compte des jours, à l'instant exact du début et de la fin
     * du verrou, et toutes les heures pour vérifier qu'aucune autorisation n'a sauté.
     */
    void scheduleCheck() {
        try {
            if (expired()) return;
            long now = now();
            ZonedDateTime midnight = Instant.ofEpochMilli(now).atZone(PARIS).toLocalDate().plusDays(1)
                    .atStartOfDay(PARIS);
            long wait = midnight.toInstant().toEpochMilli() - now;
            PendingIntent check = PendingIntent.getBroadcast(context, 0,
                    new Intent(context, BootReceiver.class).setAction(ACTION_CHECK),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            alarms.set(AlarmManager.ELAPSED_REALTIME, elapsed() + Math.max(60_000L, wait + 30_000L), check);
            PendingIntent hourly = PendingIntent.getBroadcast(context, 1,
                    new Intent(context, BootReceiver.class).setAction(ACTION_CHECK),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            // Ne réveille pas le téléphone : passe au prochain réveil.
            alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, elapsed() + AlarmManager.INTERVAL_HOUR,
                    AlarmManager.INTERVAL_HOUR, hourly);
            long next = now < TimeKeeper.START ? TimeKeeper.START : TimeKeeper.END;
            // Date déjà passée d'après le téléphone mais pas encore confirmée : ne pas insister chaque seconde.
            exactAlarm(alarms, elapsed() + (next > now ? next - now + 1000L : AlarmManager.INTERVAL_HOUR));
        } catch (RuntimeException e) {
            Log.e(TAG, "prochain réveil", e);
        }
    }

    /** Réveille le téléphone au basculement ; permis sans demande aux applis sans restriction de batterie. */
    private void exactAlarm(AlarmManager alarms, long at) {
        PendingIntent check = PendingIntent.getBroadcast(context, 2,
                new Intent(context, BootReceiver.class).setAction(ACTION_CHECK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        if (alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, check);
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, check);
        }
    }
}
