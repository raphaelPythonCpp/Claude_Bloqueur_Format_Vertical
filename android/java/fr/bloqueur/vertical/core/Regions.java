package fr.bloqueur.vertical.core;

import java.util.ArrayList;
import java.util.List;

/** Découpe une zone à couvrir pour laisser libres les fenêtres posées au-dessus (appel, fenêtre flottante). */
public final class Regions {
    private Regions() {
    }

    /**
     * Image dans l'image, ou fenêtre plus petite que l'écran dans les deux sens (vue flottante). Son écran noir
     * laisse passer les appuis : elle doit rester déplaçable, sinon elle pourrait retenir les boutons d'un appel.
     */
    public static boolean floating(boolean pictureInPicture, int width, int height, int screenWidth,
                                   int screenHeight) {
        return pictureInPicture || (width < screenWidth && height < screenHeight);
    }

    /**
     * Une fenêtre posée par-dessus une fenêtre à couvrir doit-elle rester visible (un trou dans l'écran noir) ?
     * Une appli (appel) ou le clavier : toujours. Le reste (système, bulles) : pas un voile ou un panneau de plus
     * d'un demi-écran ; et sur une petite fenêtre, ni ce qui en fait partie ni ce qui en cache la moitié : le menu
     * qu'Android ouvre au premier appui sur une image dans l'image montrerait la vidéo.
     *
     * @param window  la fenêtre posée par-dessus, {gauche, haut, droite, bas}
     * @param blocked la fenêtre à couvrir
     */
    public static boolean keepsHole(boolean appOrKeyboard, boolean pictureInPicture, int[] window, int[] blocked,
                                    boolean floating, int screenWidth, int screenHeight) {
        if (appOrKeyboard) return true;
        if (area(window[0], window[1], window[2], window[3]) * 2 > (long) screenWidth * screenHeight) return false;
        if (!floating) return true;
        long hidden = area(Math.max(window[0], blocked[0]), Math.max(window[1], blocked[1]),
                Math.min(window[2], blocked[2]), Math.min(window[3], blocked[3]));
        return !pictureInPicture && hidden * 2 < area(blocked[0], blocked[1], blocked[2], blocked[3]);
    }

    private static long area(int left, int top, int right, int bottom) {
        return (long) Math.max(0, right - left) * Math.max(0, bottom - top);
    }

    /** Rectangles {gauche, haut, droite, bas}. Renvoie ce qui reste de {@code base} une fois les trous retirés. */
    public static List<int[]> subtract(int[] base, List<int[]> holes) {
        List<int[]> parts = new ArrayList<>();
        parts.add(base);
        for (int[] h : holes) {
            List<int[]> next = new ArrayList<>();
            for (int[] r : parts) {
                int left = Math.max(r[0], h[0]), top = Math.max(r[1], h[1]);
                int right = Math.min(r[2], h[2]), bottom = Math.min(r[3], h[3]);
                if (left >= right || top >= bottom) {
                    next.add(r);
                    continue;
                }
                if (top > r[1]) next.add(new int[]{r[0], r[1], r[2], top});
                if (bottom < r[3]) next.add(new int[]{r[0], bottom, r[2], r[3]});
                if (left > r[0]) next.add(new int[]{r[0], top, left, bottom});
                if (right < r[2]) next.add(new int[]{right, top, r[2], bottom});
            }
            parts = next;
        }
        return parts;
    }
}
