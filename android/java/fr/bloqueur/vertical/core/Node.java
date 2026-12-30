package fr.bloqueur.vertical.core;

import java.util.List;

/** Un élément d'écran vu par le service d'accessibilité (simulé dans les tests). */
public interface Node {
    /** Identifiant complet, par exemple « com.google.android.youtube:id/reel_recycler », ou "". */
    String id();

    String className();

    String text();

    String desc();

    boolean visible();

    boolean selected();

    boolean checkable();

    boolean scrollable();

    boolean longClickable();

    boolean focused();

    int left();

    int top();

    int right();

    int bottom();

    int childCount();

    /** Peut renvoyer null si l'élément a disparu. */
    Node child(int i);

    List<Node> findById(String fullId);
}
