package fr.bloqueur.vertical.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reconnaît les seules pages qui permettraient de désactiver ou désinstaller CETTE appli. Toute page qui ne
 * parle pas d'elle est laissée tranquille.
 *
 * La page est lue élément par élément : la recherche de texte d'Android ne voit rien dans les écrans
 * récents des réglages (vérifié sur Android 16).
 */
public final class SettingsGuard {
    /** Boutons qui arrêtent, désinstallent ou vident une application (texte exact). */
    private static final String[] ACTIONS = {
            "désinstaller", "desinstaller", "forcer l'arrêt", "forcer arrêt", "forcer à arrêter", "désactiver",
            "arrêter", "désactiver et désinstaller", "vider le stockage", "effacer les données", "vider les données",
            "uninstall", "force stop", "deactivate", "disable", "stop", "turn off", "clear storage", "clear data"};

    /** Rappels de confidentialité d'Android : « retirer l'accès » coupe le service d'accessibilité. */
    private static final String[] REMOVE_ACCESS = {"supprimer l'accès", "supprimer l'autorisation",
            "retirer l'accès", "révoquer l'accès", "remove access"};

    /** Actions qui n'ont rien à faire sur l'écran d'activation de l'administrateur (la désinstallation à part). */
    private static final String[] STOPPING = {"désactiver", "forcer l'arrêt", "forcer arrêt", "forcer à arrêter",
            "arrêter", "désactiver et désinstaller", "vider le stockage", "effacer les données", "vider les données",
            "deactivate", "disable", "force stop", "stop", "turn off", "clear storage", "clear data"};

    private static final String[] UNINSTALL_WORDS = {"désinstall", "desinstall", "uninstall",
            "supprimer cette application"};

    /** Mots qui, à côté de notre nom, annoncent qu'une page propose de couper l'appli. */
    private static final String[] DISABLE_WORDS = {"désactiver", "arrêter", "turn off", "stop", "deactivate"};

    private static final int MAX_NODES = 3000;

    /** Un texte visible de la page, et le genre d'élément qui le porte. */
    private static final class Label {
        final String text, className;
        final Node node;

        Label(String text, Node node) {
            this.text = text;
            this.className = node.className();
            this.node = node;
        }
    }

    private static final class Page {
        final List<Label> labels = new ArrayList<>();
        int switches;
        /** Page d'un administrateur d'appareil (nom de l'élément, le même dans toutes les langues). */
        boolean checkBox, adminPage;

        boolean contains(String wanted) {
            for (Label l : labels) {
                if (l.text.contains(wanted)) return true;
            }
            return false;
        }

        /** Page de réglage des notifications (la « notification flash » de l'accessibilité n'en est pas une). */
        boolean aboutNotifications() {
            for (Label l : labels) {
                if (l.text.contains("notification") && !l.text.contains("flash")) return true;
            }
            return false;
        }

        boolean has(String... exact) {
            for (Label l : labels) {
                for (String wanted : exact) {
                    if (l.text.equals(wanted)) return true;
                }
            }
            return false;
        }

        boolean button(String... prefixes) {
            for (Label l : labels) {
                if (!l.className.contains("Button")) continue;
                for (String prefix : prefixes) {
                    if (l.text.startsWith(prefix)) return true;
                }
            }
            return false;
        }
    }

    private final String appName;
    private final String marker;

    /**
     * @param appName nom de l'appli tel qu'affiché par le téléphone
     * @param marker  phrase présente uniquement dans les textes de son service et de son administrateur
     */
    public SettingsGuard(String appName, String marker) {
        this.appName = normal(appName);
        this.marker = normal(marker);
    }

    /** @param adminActive faux : l'écran qui propose d'activer l'administrateur doit rester ouvert */
    public boolean dangerous(String pkg, Node window, boolean adminActive) {
        if (window == null || !Apps.guarded(pkg)) return false;
        Page page = read(window);
        boolean named = page.contains(appName);
        // Fenêtres du système (choix du raccourci d'accessibilité) : seulement si l'appli y est proposée.
        if (Apps.SYSTEM.contains(pkg)) return page.has(appName);
        if (Apps.INSTALLERS.contains(pkg)) {
            // Une mise à jour de l'appli reste possible : seules les désinstallations sont fermées.
            if (!named) return false;
            for (String word : UNINSTALL_WORDS) {
                if (page.contains(word)) return true;
            }
            return false;
        }
        if (Apps.PERMISSIONS.contains(pkg)) return named && page.has(REMOVE_ACCESS);

        // L'écran qui propose d'activer l'administrateur doit rester ouvert (son bouton de désinstallation, s'il
        // en a un, est couvert à part : voir hazards).
        if (activation(page, adminActive)) return false;
        // Page du service d'accessibilité ou avertissement de désactivation.
        if (page.contains(marker)) return true;
        if (!named) return false;
        // Notre page d'administrateur (désactiver, désinstaller) : reconnue même dans une autre langue.
        // Pas l'écran d'activation qu'on vient d'accepter : il reste affiché un instant.
        if (adminActive && page.adminPage && !page.button("activer", "activate")) return true;
        if (page.has(ACTIONS) || page.button("désactiver", "deactivate")) return true;
        // Page d'accessibilité réduite à un seul interrupteur, à notre nom.
        if (pkg.contains("accessibility") && page.switches == 1 && page.has(appName)) return true;
        // Choix d'un raccourci d'accessibilité qui pourrait couper le service.
        return (page.contains("raccourci") || page.contains("shortcut"))
                && (page.checkBox || !ownRows(window).isEmpty());
    }

    /**
     * Éléments à couvrir sur une page qu'il faut laisser ouverte : « Désinstaller » sur l'écran d'activation de
     * l'administrateur (il arrêterait l'appli avant de la désinstaller) et, dans une liste, la ligne à notre
     * nom qui porte un interrupteur.
     */
    public List<Node> hazards(String pkg, Node window, boolean adminActive) {
        List<Node> found = new ArrayList<>();
        if (window == null || !Apps.SETTINGS.contains(pkg)) return found;
        Page page = read(window);
        if (!page.contains(appName)) return found;
        if (!activation(page, adminActive)) {
            // Les listes de notifications ont aussi des interrupteurs, sans danger pour le blocage.
            return page.aboutNotifications() ? found : ownRows(window);
        }
        for (Label l : page.labels) {
            if (!l.className.contains("Button")) continue;
            for (String word : UNINSTALL_WORDS) {
                if (l.text.startsWith(word)) {
                    found.add(l.node);
                    break;
                }
            }
        }
        return found;
    }

    /**
     * Le texte annoncé à l'ouverture d'une fenêtre suffit-il à s'alarmer ? Cela permet de réagir avant même
     * d'avoir lu la page (la lire peut prendre une seconde pendant qu'elle s'ouvre).
     */
    public boolean alarming(String pkg, List<? extends CharSequence> texts) {
        boolean named = false, exactName = false, uninstall = false, disable = false, marked = false;
        for (CharSequence c : texts) {
            if (c == null) continue;
            String t = normal(c.toString());
            named |= t.contains(appName);
            exactName |= t.equals(appName);
            marked |= t.contains(marker);
            for (String word : UNINSTALL_WORDS) uninstall |= t.contains(word);
            for (String word : DISABLE_WORDS) disable |= t.contains(word);
        }
        if (Apps.INSTALLERS.contains(pkg)) return named && uninstall;
        if (Apps.SYSTEM.contains(pkg)) return exactName;
        return Apps.SETTINGS.contains(pkg) && (exactName || marked || (named && disable));
    }

    /** Les lignes d'une liste qui portent à la fois notre nom et un interrupteur ou une case. */
    private List<Node> ownRows(Node window) {
        List<Node> rows = new ArrayList<>();
        // Au-delà d'un quart de la fenêtre, ce n'est plus une ligne.
        collectRows(window, (window.bottom() - window.top()) / 4, rows, new int[]{MAX_NODES});
        return rows;
    }

    private static final int NAMED = 1, TOGGLE = 2;

    /** Ce que contient l'élément (notre nom, un interrupteur), tant qu'aucune ligne n'a été retenue dessous. */
    private int collectRows(Node n, int maxHeight, List<Node> rows, int[] budget) {
        if (budget[0]-- <= 0) return 0;
        int found = 0;
        if (n.visible()) {
            if (normal(n.text()).equals(appName) || normal(n.desc()).equals(appName)) found |= NAMED;
            if (n.checkable() || n.className().contains("Switch")) found |= TOGGLE;
        }
        for (int i = 0, c = n.childCount(); i < c; i++) {
            Node child = n.child(i);
            if (child != null) found |= collectRows(child, maxHeight, rows, budget);
        }
        if (found == (NAMED | TOGGLE) && n.bottom() - n.top() < maxHeight) {
            rows.add(n);
            return 0;
        }
        return found;
    }

    private static boolean activation(Page page, boolean adminActive) {
        return !adminActive && page.button("activer", "activate") && !page.has(STOPPING);
    }

    private static Page read(Node window) {
        Page page = new Page();
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(window);
        for (int seen = 0; !queue.isEmpty() && seen < MAX_NODES; seen++) {
            Node n = queue.poll();
            if (n.visible()) {
                if (n.id().endsWith(":id/admin_name")) page.adminPage = true;
                String type = n.className();
                String text = normal(n.text()), desc = normal(n.desc());
                if (!text.isEmpty()) page.labels.add(new Label(text, n));
                if (!desc.isEmpty()) page.labels.add(new Label(desc, n));
                if (type.contains("Switch")) page.switches++;
                if (type.contains("CheckBox") && n.checkable()) page.checkBox = true;
            }
            for (int i = 0, c = n.childCount(); i < c; i++) {
                Node child = n.child(i);
                if (child != null) queue.add(child);
            }
        }
        return page;
    }

    private static String normal(String s) {
        return s.replace('\u2019', '\'').replace('\u00a0', ' ').trim().toLowerCase(Locale.ROOT);
    }
}
