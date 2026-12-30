package fr.bloqueur.vertical.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * Décide si le 1er janvier (début du verrou) et le 1er juin (fin) sont passés, sans jamais faire confiance à
 * l'heure réglée sur le téléphone.
 *
 * Heure réseau + compteur depuis le démarrage (non modifiable). Après un redémarrage sans réseau : borne
 * basse = dernière heure fiable connue + temps allumé.
 *
 * Mémorisé : « started » (début confirmé par une heure sûre, définitif), « guessed » (début supposé hors ligne,
 * tenu jusqu'à la prochaine heure sûre), « expired » (fin, définitive).
 */
public final class TimeKeeper {
    /** 1er janvier 2027 à 00:00, heure de Paris (31 décembre 2026 23:00 UTC). Non modifiable. */
    public static final long START = 1_798_758_000_000L;

    /** 1er juin 2027 à 00:00, heure de Paris (31 mai 2027 22:00 UTC). Non modifiable. */
    public static final long END = 1_811_800_800_000L;

    /**
     * Sans aucune heure fiable depuis le démarrage, l'heure du téléphone n'est crue que si la borne basse
     * est déjà à moins de ce délai de la date attendue : tricher sur l'heure ne peut donc pas faire gagner
     * plus.
     */
    public static final long OFFLINE_TOLERANCE = 48L * 3600_000L;

    private final Store store;

    /** Nombre de jours du calendrier (heure de Paris) avant le 1er juin 2027 : 1 le 31 mai, 0 à la fin. */
    public static long daysLeft(long now) {
        if (now >= END) return 0;
        LocalDate today = Instant.ofEpochMilli(now).atZone(ZoneId.of("Europe/Paris")).toLocalDate();
        return ChronoUnit.DAYS.between(today, LocalDate.of(2027, 6, 1));
    }

    public TimeKeeper(Store store) {
        this.store = store;
    }

    /** Heure lue sur un serveur par connexion chiffrée : elle fait référence. */
    public void webSample(long time, long elapsed, long boot) {
        if (time <= 0) return;
        store.put("webTime", time);
        store.put("webElapsed", elapsed);
        store.put("webBoot", boot);
        trustedSample(time, elapsed, boot);
    }

    /**
     * Heure réseau tenue par Android. Elle n'est pas authentifiée (un faux serveur sur son propre Wi-Fi suffit) :
     * elle ne peut donc pas faire bondir le temps loin après la dernière heure venue d'une connexion chiffrée.
     */
    public void networkSample(long time, long elapsed, long boot) {
        long web = store.get("webTime", 0);
        if (web > 0) {
            // Depuis ce démarrage, l'heure chiffrée et le compteur interne suffisent.
            if (store.get("webBoot", -1) == boot) return;
            // Après un redémarrage, le temps passé éteint est inconnu : un grand bond attend la confirmation.
            if (time > web + elapsed + OFFLINE_TOLERANCE) return;
        }
        trustedSample(time, elapsed, boot);
    }

    /** Point de repère : une heure obtenue à l'instant {@code elapsed} du démarrage {@code boot}. */
    private void trustedSample(long trusted, long elapsed, long boot) {
        if (trusted <= 0) return;
        store.put("anchorTime", trusted);
        store.put("anchorElapsed", elapsed);
        store.put("anchorBoot", boot);
        raise(trusted);
    }

    public boolean hasTrusted(long boot) {
        return store.get("anchorBoot", -1) == boot;
    }

    /** Meilleure estimation de l'heure réelle ; 0 si rien de fiable n'a jamais été reçu. */
    public long now(long elapsed, long boot) {
        if (hasTrusted(boot)) {
            long n = store.get("anchorTime", 0) + (elapsed - store.get("anchorElapsed", 0));
            raise(n);
            return n;
        }
        if (store.get("baseBoot", -1) != boot) {
            store.put("baseBoot", boot);
            store.put("baseTime", store.get("highWater", 0));
        }
        long base = store.get("baseTime", 0);
        if (base == 0) return 0;
        long n = base + elapsed;
        raise(n);
        return n;
    }

    /**
     * Le 1er janvier est passé d'après une heure sûre : c'est définitif. Un {@link #started} vrai sans cela n'est
     * qu'une supposition hors ligne : rien de durable ne doit en découler.
     */
    public boolean startConfirmed() {
        return store.get("started", 0) == 1;
    }

    /**
     * Vrai à partir du 1er janvier. Confirmé par une heure sûre, le reste pour toujours. Sinon (hors ligne après
     * un redémarrage), c'est une supposition d'après l'horloge du téléphone : la prochaine heure sûre tranche, et
     * d'ici là reculer l'horloge ne la lève pas.
     */
    public boolean started(long elapsed, long boot, long wall) {
        boolean over = reached("started", START, elapsed, boot, wall);
        if (hasTrusted(boot)) {
            if (store.get("guessed", 0) == 1) store.put("guessed", 0);
            return over;
        }
        if (over) {
            if (!startConfirmed() && store.get("guessed", 0) == 0) store.put("guessed", 1);
            return true;
        }
        if (store.get("guessed", 0) == 1) return true;
        // Heure du téléphone antérieure à une heure déjà atteinte, sans réseau, à l'approche du début : elle a
        // été reculée. Verrouillé tant que le réseau n'a pas tranché.
        long known = store.get("highWater", 0);
        return known >= START - OFFLINE_TOLERANCE && wall < known - 3600_000L;
    }

    /** Vrai à partir de la fin. Une fois vrai, le reste pour toujours. */
    public boolean expired(long elapsed, long boot, long wall) {
        return reached("expired", END, elapsed, boot, wall);
    }

    private boolean reached(String key, long date, long elapsed, long boot, long wall) {
        if (store.get(key, 0) == 1) return true;
        long n = now(elapsed, boot);
        boolean sure = n >= date;
        boolean guess = !hasTrusted(boot) && n > 0 && n >= date - OFFLINE_TOLERANCE && wall >= date;
        // Avant le 1er janvier tout doit rester libre : le début n'est jamais mémorisé d'après la seule horloge du
        // téléphone. La fin, si : hors ligne après le 1er juin, plus rien ne doit retenir la désinstallation.
        if (sure || (guess && key.equals("expired"))) store.put(key, 1);
        return sure || guess;
    }

    /** Écrit au plus une fois par minute d'avancée, pour ne pas user la mémoire ni la batterie. */
    private void raise(long t) {
        long known = store.get("highWater", 0);
        if (known == 0 || t - known >= 60_000L) store.put("highWater", t);
    }
}
