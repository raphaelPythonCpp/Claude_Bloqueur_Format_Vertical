package fr.bloqueur.vertical.core;

/**
 * Compte une apparition de l'écran noir une seule fois : tant qu'il reste affiché, et même s'il s'efface un
 * court instant (changement de vidéo, animation), c'est la même.
 */
public final class Appearance {
    public static final long GAP_MS = 3000;

    private boolean shown;
    private long hiddenAt = -GAP_MS;

    /** @return vrai si une nouvelle apparition commence */
    public boolean update(boolean covered, long elapsed) {
        boolean fresh = covered && !shown && elapsed - hiddenAt >= GAP_MS;
        if (!covered && shown) hiddenAt = elapsed;
        shown = covered;
        return fresh;
    }
}
