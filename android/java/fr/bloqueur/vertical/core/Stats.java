package fr.bloqueur.vertical.core;

/** Nombre d'apparitions de l'écran noir, par jour (numéro du jour depuis 1970) et au total. */
public final class Stats {
    private final Store store;

    public Stats(Store store) {
        this.store = store;
    }

    /** Note le premier jour d'utilisation, début du graphique. */
    public void start(long day) {
        if (store.get("first", 0) == 0) store.put("first", day);
    }

    public void record(long day) {
        start(day);
        store.put("d" + day, count(day) + 1);
        store.put("total", total() + 1);
    }

    public long count(long day) {
        return store.get("d" + day, 0);
    }

    public long total() {
        return store.get("total", 0);
    }

    /** Un nombre par jour, du premier jour d'utilisation à {@code today} inclus. */
    public long[] series(long today) {
        long first = store.get("first", today);
        if (first > today || today - first > 3660) first = today;
        long[] counts = new long[(int) (today - first) + 1];
        for (int i = 0; i < counts.length; i++) counts[i] = count(first + i);
        return counts;
    }
}
