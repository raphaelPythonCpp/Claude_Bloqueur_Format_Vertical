package fr.bloqueur.vertical.core;

/**
 * Les trois périodes et ce que l'utilisateur a fait.
 *
 * Avant le 1er janvier 2027 : libre (essai que l'on active ou désactive, désinstallation possible). Ensuite,
 * jusqu'au 1er juin : verrouillé, sans aucun moyen d'arrêter. Après : terminé.
 */
public final class State {
    public enum Mode { BEFORE, LOCKED, EXPIRED }

    /** Écran à montrer pendant la mise en route, dans l'ordre. */
    public enum Step { INTRO, NOTIFICATIONS, BATTERY, SERVICE, ADMIN, TIME, DONE }

    /** Avant le 1er janvier : le blocage d'essai est-il actif tant qu'on ne l'a pas désactivé ? */
    static final boolean TRIAL_ON_BY_DEFAULT = true;

    private final Store store;

    public State(Store store) {
        this.store = store;
    }

    public static Mode mode(boolean started, boolean expired) {
        if (expired) return Mode.EXPIRED;
        return started ? Mode.LOCKED : Mode.BEFORE;
    }

    /** Faut-il couvrir les vidéos ? Verrouillé : toujours, quoi qu'on ait choisi avant. */
    public boolean blocking(Mode mode) {
        return mode == Mode.LOCKED || (mode == Mode.BEFORE && trialOn());
    }

    public boolean trialOn() {
        return store.get("trial", TRIAL_ON_BY_DEFAULT ? 1 : 0) == 1;
    }

    /** Sans effet après le 1er janvier : {@link #blocking} ne consulte plus ce choix. */
    public void setTrial(boolean on) {
        store.put("trial", on ? 1 : 0);
    }

    /** L'écran d'explication a été lu. */
    public void acceptIntro() {
        store.put("intro", 1);
    }

    public boolean introAccepted() {
        return store.get("intro", 0) == 1;
    }

    /** Les quatre autorisations ont été accordées au moins une fois. */
    public boolean setupDone() {
        return store.get("setup", 0) == 1;
    }

    /**
     * Première chose qui manque. L'administrateur d'appareil est demandé en dernier : c'est lui qui empêche
     * la désinstallation. {@code trustedTime} : l'heure réelle est connue.
     */
    public Step step(boolean notifications, boolean battery, boolean service, boolean admin,
            boolean trustedTime) {
        if (!introAccepted()) return Step.INTRO;
        if (!notifications) return Step.NOTIFICATIONS;
        if (!battery) return Step.BATTERY;
        if (!service) return Step.SERVICE;
        if (!admin) return Step.ADMIN;
        if (!trustedTime) return Step.TIME;
        return Step.DONE;
    }

    /** Note la fin de la mise en route ; vrai la première fois seulement. */
    public boolean finishSetup(Step step) {
        if (setupDone() || step != Step.DONE) return false;
        store.put("setup", 1);
        return true;
    }

    /**
     * Vrai une seule fois, quand le verrou a commencé et qu'il manque quelque chose : l'appli doit alors
     * s'ouvrir d'elle-même.
     */
    public boolean promptAtLock(Mode mode, boolean complete) {
        if (mode != Mode.LOCKED || complete || !introAccepted() || store.get("prompted", 0) == 1) return false;
        store.put("prompted", 1);
        return true;
    }

    /** Part du temps verrouillé déjà écoulée, de 0 à 1. */
    public static float progress(long now) {
        double p = (double) (now - TimeKeeper.START) / (TimeKeeper.END - TimeKeeper.START);
        return (float) Math.max(0, Math.min(1, p));
    }
}
