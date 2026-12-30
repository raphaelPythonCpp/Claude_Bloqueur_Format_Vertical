package fr.bloqueur.vertical.core;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/** Les applications surveillées. */
public final class Apps {
    public static final Set<String> YOUTUBE = set("com.google.android.youtube", "app.revanced.android.youtube",
            "app.rvx.android.youtube");
    public static final Set<String> INSTAGRAM = set("com.instagram.android");
    public static final Set<String> FACEBOOK = set("com.facebook.katana");
    public static final Set<String> TIKTOK = set("com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.zhiliaoapp.musically.go", "com.ss.android.ugc.aweme");
    public static final Set<String> SNAPCHAT = set("com.snapchat.android");
    /**
     * Versions « Lite » : leur écran ne permet pas de distinguer les Reels, et sur un téléphone récent elles ne
     * serviraient qu'à contourner le blocage : couvertes en entier.
     */
    public static final Set<String> LITE = set("com.instagram.lite", "com.facebook.lite");
    public static final Set<String> BROWSERS = set(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
            "com.opera.browser", "com.opera.browser.beta", "com.opera.gx", "com.opera.mini.native",
            "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta",
            "org.mozilla.firefox", "com.brave.browser", "com.microsoft.emmx",
            "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser",
            // Moins courants : au minimum les Shorts et TikTok y sont reconnus d'après la page.
            "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
            "org.torproject.torbrowser", "com.brave.browser_beta", "com.brave.browser_nightly",
            "com.microsoft.emmx.beta", "com.vivaldi.browser.snapshot", "com.opera.touch", "com.yandex.browser",
            "mark.via.gp", "com.UCMobile.intl", "com.ecosia.android", "com.qwant.liberty",
            // L'appli Google (préinstallée) a son propre navigateur.
            "com.google.android.googlequicksearchbox");

    /** Réglages et installateurs : surveillés uniquement pour les pages qui désactiveraient cette appli. */
    public static final Set<String> SETTINGS = set("com.android.settings", "com.samsung.accessibility",
            "com.samsung.android.accessibility", "com.google.android.settings.intelligence");
    public static final Set<String> INSTALLERS = set("com.google.android.packageinstaller",
            "com.android.packageinstaller", "com.samsung.android.packageinstaller");
    /** Gestion des autorisations : ses rappels de confidentialité proposent de retirer l'accès au service. */
    public static final Set<String> PERMISSIONS = set("com.google.android.permissioncontroller",
            "com.android.permissioncontroller", "com.samsung.android.permissioncontroller");
    /** Fenêtres du système Android lui-même : le choix du raccourci d'accessibilité y apparaît. */
    public static final Set<String> SYSTEM = set("android");

    private Apps() {
    }

    public static boolean blockable(String pkg) {
        return YOUTUBE.contains(pkg) || INSTAGRAM.contains(pkg) || FACEBOOK.contains(pkg)
                || TIKTOK.contains(pkg) || SNAPCHAT.contains(pkg) || LITE.contains(pkg) || BROWSERS.contains(pkg);
    }

    /** Applis où une page pourrait désactiver ou désinstaller le bloqueur. */
    public static boolean guarded(String pkg) {
        return SETTINGS.contains(pkg) || INSTALLERS.contains(pkg) || PERMISSIONS.contains(pkg)
                || SYSTEM.contains(pkg);
    }

    public static Set<String> watched() {
        Set<String> all = new LinkedHashSet<>();
        for (Set<String> s : Arrays.asList(YOUTUBE, INSTAGRAM, FACEBOOK, TIKTOK, SNAPCHAT, LITE, BROWSERS, SETTINGS,
                INSTALLERS, PERMISSIONS, SYSTEM)) {
            all.addAll(s);
        }
        return all;
    }

    private static Set<String> set(String... s) {
        return new LinkedHashSet<>(Arrays.asList(s));
    }
}
