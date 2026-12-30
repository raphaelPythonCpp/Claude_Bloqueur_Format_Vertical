package fr.bloqueur.vertical.core;

import java.util.ArrayList;
import java.util.List;

/** Les calculs du graphique cumulé : graduations, positions, dates affichées. */
public final class ChartScale {
    /** Nombre de jours montrés au minimum, pour que la première semaine reste lisible. */
    private static final int MIN_DAYS = 7;
    /** Au-delà, les points ronds se toucheraient : seule la courbe reste. */
    private static final int MAX_DOTS = 31;

    private ChartScale() {
    }

    public static long[] cumulate(long[] counts) {
        long[] sums = new long[counts.length];
        long sum = 0;
        for (int i = 0; i < counts.length; i++) sums[i] = sum += counts[i];
        return sums;
    }

    /**
     * Graduations de 0 à {@code top}, comme dans Digital Education : au plus cinq intervalles « ronds », la
     * dernière étant le maximum lui-même.
     */
    public static List<Long> ticks(long top) {
        long step = step(top);
        List<Long> ticks = new ArrayList<>();
        for (long v = 0; v < top; v += step) {
            if (v == 0 || top - v > step * 0.35) ticks.add(v);
        }
        ticks.add(top);
        return ticks;
    }

    private static long step(long top) {
        for (long unit = 1; ; unit *= 10) {
            for (long s : new long[]{unit, 2 * unit, 5 * unit}) {
                if (top <= 5 * s) return s;
            }
        }
    }

    private static int span(int days) {
        return Math.max(days, MIN_DAYS) - 1;
    }

    /** Place d'un jour sur l'axe, de 0 à 1, avec une marge de 4 % de chaque côté. */
    public static float position(int day, int days) {
        float pad = span(days) * 0.04f;
        return (day + pad) / (span(days) + 2 * pad);
    }

    /** Les jours dont la date est écrite sous le graphique (au plus quatre). */
    public static int[] labelDays(int days) {
        int[] labels = new int[4];
        for (int k = 0; k < 4; k++) labels[k] = Math.round(k * span(days) / 3f);
        return labels;
    }

    public static boolean showDots(int days) {
        return days <= MAX_DOTS;
    }
}
