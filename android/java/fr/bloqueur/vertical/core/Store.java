package fr.bloqueur.vertical.core;

/** Petit stockage clé / nombre (SharedPreferences sur le téléphone, mémoire dans les tests). */
public interface Store {
    long get(String key, long def);

    void put(String key, long value);
}
