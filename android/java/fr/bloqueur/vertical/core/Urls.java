package fr.bloqueur.vertical.core;

import java.util.Locale;

/** Lecture du texte d'une barre d'adresse. */
public final class Urls {
    private Urls() {
    }

    /** « https://WWW.YouTube.com/Shorts/x » devient {"youtube.com", "/shorts/x"} ; null si ce n'est pas une adresse. */
    static String[] split(String bar) {
        if (bar == null) return null;
        String s = bar.replace("\u200e", "").replace("\u200f", "").trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.indexOf(' ') >= 0) return null;
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        int end = 0;
        while (end < s.length() && "/?#".indexOf(s.charAt(end)) < 0) end++;
        String host = s.substring(0, end);
        String rest = s.substring(end);
        int at = host.lastIndexOf('@');
        if (at >= 0) host = host.substring(at + 1);
        int port = host.indexOf(':');
        if (port >= 0) host = host.substring(0, port);
        while (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.indexOf('.') < 0) return null;
        int q = rest.indexOf('?');
        if (q >= 0) rest = rest.substring(0, q);
        int h = rest.indexOf('#');
        if (h >= 0) rest = rest.substring(0, h);
        return new String[]{host, rest.replaceAll("/{2,}", "/")};
    }

    /** Le nom du site affiché dans la barre, ou null si ce n'est pas une adresse. */
    public static String host(String bar) {
        String[] u = split(bar);
        return u == null ? null : u[0];
    }

    /**
     * Titre d'une page de Reels d'Instagram ou de Facebook, quand on n'a pas son adresse : le nom du site doit
     * le terminer, pour ne pas couvrir une recherche ou un article qui en parle.
     */
    public static boolean reelsTitle(String title) {
        if (title == null) return false;
        String t = title.trim().toLowerCase(Locale.ROOT);
        return t.matches("(?s).*\\breels?\\b.*[\u2022|]\\s*(instagram|facebook)");
    }

    private static boolean on(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    /** Vrai si le premier morceau du chemin est exactement {@code name}. */
    private static boolean section(String path, String name) {
        return path.equals("/" + name) || path.startsWith("/" + name + "/");
    }

    /** Vrai si l'adresse mène à une vidéo verticale. */
    public static boolean blocked(String bar) {
        String[] u = split(bar);
        if (u == null) return false;
        String host = u[0], path = u[1];
        if (on(host, "tiktok.com")) return true;
        if (on(host, "youtube.com")) return section(path, "shorts");
        if (on(host, "instagram.com")) {
            // /reels, /reel/ID, /compte/reel/ID, /compte/reels
            return path.matches("(/[^/]+)?/reels?(/.*)?");
        }
        if (on(host, "facebook.com") || on(host, "fb.com")) {
            return section(path, "reel") || section(path, "reels") || path.startsWith("/share/r/")
                    || path.matches("/[^/]+/reels(/.*)?");
        }
        if (on(host, "snapchat.com")) return path.contains("/spotlight");
        return false;
    }

    /** Vrai si la barre ne montre que le nom d'un site YouTube (certains navigateurs cachent le chemin). */
    public static boolean youtubeWithoutPath(String bar) {
        String[] u = split(bar);
        return u != null && on(u[0], "youtube.com") && domainOnly(bar, u);
    }

    /** Barre réduite au nom du site : c'est le titre de la page qui dit si c'est un format vertical. */
    public static boolean blockedByTitle(String bar, String title) {
        String[] u = split(bar);
        if (u == null || title == null || !domainOnly(bar, u)) return false;
        String t = title.toLowerCase(Locale.ROOT);
        if (on(u[0], "instagram.com") || on(u[0], "facebook.com")) return t.matches("(?s).*\\breels?\\b.*");
        return on(u[0], "snapchat.com") && t.contains("spotlight");
    }

    private static boolean domainOnly(String bar, String[] u) {
        int scheme = bar.indexOf("://");
        return u[1].isEmpty() && bar.indexOf('/', scheme < 0 ? 0 : scheme + 3) < 0;
    }
}
