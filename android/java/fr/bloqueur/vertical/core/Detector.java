package fr.bloqueur.vertical.core;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Reconnaît les vidéos verticales dans l'écran lu par le service d'accessibilité.
 *
 * Les identifiants des applications changent : chaque format a plusieurs signaux, un seul suffit.
 */
public final class Detector {
    /** Zone à couvrir : la fenêtre de l'application, éventuellement réduite pour laisser ses onglets. */
    public static final class Cover {
        public final int left, top, right, bottom;
        public final String why;

        Cover(Node window, int top, int bottom, String why) {
            this.left = window.left();
            this.right = window.right();
            this.top = top;
            this.bottom = bottom;
            this.why = why;
        }
    }

    /** Ce qu'on retient d'un navigateur quand sa barre d'adresse disparaît (défilement). */
    private static final class Seen {
        boolean blocked;
        /** Titre de la dernière page vue avec sa barre d'adresse ; null avant. */
        String title;
        /** Nom du site de cette page, ou null. */
        String site;
    }

    private static final int MAX_NODES = 1500;

    /** Mémoire par fenêtre de navigateur, et dernière vue de chaque navigateur. */
    private final java.util.Map<String, Seen> browsers = new java.util.HashMap<>(), latest = new java.util.HashMap<>();

    public Cover detect(String pkg, Node window) {
        return detect(pkg, 0, window);
    }

    /**
     * Renvoie la zone à couvrir, ou null si la fenêtre ne montre pas de format vertical.
     *
     * @param id numéro de la fenêtre : deux fenêtres d'un navigateur ne doivent pas mélanger leurs pages
     */
    public Cover detect(String pkg, int id, Node window) {
        if (window == null || pkg == null) return null;
        if (Apps.TIKTOK.contains(pkg)) return whole(window, "tiktok");
        if (Apps.LITE.contains(pkg)) return whole(window, "version Lite");
        if (Apps.YOUTUBE.contains(pkg)) return youtube(pkg, window);
        if (Apps.INSTAGRAM.contains(pkg)) return instagram(pkg, window);
        if (Apps.FACEBOOK.contains(pkg)) return facebook(pkg, window);
        if (Apps.SNAPCHAT.contains(pkg)) return snapchat(pkg, window);
        if (Apps.BROWSERS.contains(pkg)) return browser(pkg, id, window);
        return null;
    }

    // ------------------------------------------------------------------ YouTube

    private static final String[] YT_PLAYER = {"reel_recycler", "reel_player_page_container",
            "reel_watch_fragment_root", "reel_watch_player", "reel_player_underlay", "reel_watch_pager",
            "shorts_container", "shorts_player"};

    private Cover youtube(String pkg, Node w) {
        String why = null;
        for (String id : YT_PLAYER) {
            if (shown(w, pkg + ":id/" + id, 0.7, 0.45) != null) {
                why = id;
                break;
            }
        }
        Node bar = shown(w, pkg + ":id/pivot_bar", 0.7, 0);
        if (why == null && bar != null && selectedTab(bar, "shorts")
                && shown(w, pkg + ":id/watch_player", 0.5, 0.15) == null
                && shown(w, pkg + ":id/watch_while_layout_player", 0.5, 0.15) == null) {
            why = "onglet Shorts";
        }
        if (why == null) {
            // Identifiants renommés : une liste plein écran dont le nom parle de « reel » ou « shorts ».
            Node list = first(w, n -> {
                String id = shortId(n);
                return (id.contains("reel") || id.contains("shorts"))
                        && (n.className().endsWith("RecyclerView") || n.className().endsWith("ViewPager"))
                        && n.visible() && large(n, w, 0.9, 0.7);
            });
            if (list != null) why = shortId(list);
        }
        return why == null ? null : new Cover(w, w.top(), above(w, bar), why);
    }

    // ------------------------------------------------------------------ Instagram

    private static final String[] IG_PLAYER = {"clips_viewer_root", "clips_video_container", "clips_media_component",
            "clips_single_media_component", "clips_item_container", "clips_viewer_media_info_layout",
            "clips_ufi_container", "clips_swipe_refresh_layout"};

    private Cover instagram(String pkg, Node w) {
        String p = pkg + ":id/";
        String why = null;
        // « reel_viewer » désigne les stories d'Instagram : surtout ne pas s'en servir.
        if (shown(w, p + "clips_viewer_view_pager", 0.7, 0.45) != null) why = "clips_viewer_view_pager";
        Node bar = shown(w, p + "tab_bar", 0.7, 0);
        Node tab = shown(w, p + "clips_tab", 0, 0);
        boolean reelsTab = (tab != null && isSelected(tab)) || (bar != null && selectedTab(bar, "reels"));
        if (why == null) {
            for (String id : IG_PLAYER) {
                // Sans l'onglet Reels, exiger un lecteur presque plein écran (pas une vidéo du fil).
                if (shown(w, p + id, reelsTab ? 0.5 : 0.9, reelsTab ? 0.3 : 0.75) != null) {
                    why = id;
                    break;
                }
            }
        }
        if (why == null && reelsTab && shown(w, p + "main_feed_action_bar", 0, 0) == null
                && shown(w, p + "row_feed_profile_header", 0, 0) == null
                && shown(w, p + "action_bar_search_edit_text", 0, 0) == null) {
            why = "onglet Reels";
        }
        return why == null ? null : new Cover(w, w.top(), above(w, bar), why);
    }

    // ------------------------------------------------------------------ Facebook

    private Cover facebook(String pkg, Node w) {
        // Onglet « Reels, onglet 2 sur 5 » sélectionné.
        for (Node n : withText(w, "reels")) {
            String d = n.desc().trim().toLowerCase(java.util.Locale.ROOT);
            String t = n.text().trim().toLowerCase(java.util.Locale.ROOT);
            if (n.visible() && n.selected() && (d.equals("reels") || d.startsWith("reels,") || t.equals("reels"))) {
                int top = w.top(), bottom = w.bottom();
                int mid = (n.top() + n.bottom()) / 2;
                int height = w.bottom() - w.top();
                if (mid > w.bottom() - height / 6) bottom = n.top();
                else if (mid < w.top() + height / 4) top = n.bottom();
                return new Cover(w, top, bottom, "onglet Reels");
            }
        }
        // Lecteur plein écran : un grand bouton nommé « Reel ».
        for (Node n : withText(w, "reel")) {
            if (n.visible() && n.desc().trim().equalsIgnoreCase("Reel") && large(n, w, 0.8, 0.6)) {
                return whole(w, "lecteur Reel");
            }
        }
        // Nom d'un composant du lecteur (« FbShortsComposer… »), décrit sans espace ni « # » : un mot-dièse ou une
        // phrase d'une publication ne doit pas couvrir tout Facebook.
        for (Node n : withText(w, "fbshorts")) {
            if (n.visible() && n.desc().matches("FbShorts[A-Za-z0-9_]{4,}")) return whole(w, "FbShorts");
        }
        for (String id : new String[]{"fb_shorts_container", "fb_shorts_viewer_fragment", "fb_shorts_viewer_page",
                "fb_shorts_video_container"}) {
            if (shown(w, pkg + ":id/" + id, 0.7, 0.5) != null) return whole(w, id);
        }
        if (pkg.equals("com.facebook.lite")) return null;
        // Sans nom ni identifiant : liste plein écran > bouton plein écran à appui long > surface vidéo.
        Node pager = first(w, n -> n.className().endsWith("RecyclerView") && n.scrollable() && n.visible()
                && large(n, w, 0.9, 0.75)
                && first(n, b -> b != n && b.className().endsWith("Button") && b.longClickable()
                && large(b, w, 0.9, 0.75)
                && first(b, s -> s.className().endsWith("SurfaceView") && large(s, w, 0.9, 0.75)) != null) != null);
        return pager == null ? null : whole(w, "lecteur vertical");
    }

    // ------------------------------------------------------------------ Snapchat

    private static final String[] SNAP_PLAYER = {"spotlight_container", "spotlight_fragment", "spotlight_fullscreen",
            "spotlight_player", "spotlight_story_player", "spotlight_swipe_layer", "spotlight_carousel",
            "spotlight_unified_carousel", "spotlight_video"};

    private Cover snapchat(String pkg, Node w) {
        // L'appareil photo doit toujours rester utilisable.
        if (first(w, n -> shortId(n).contains("camera_capture") && n.visible() && inside(n, w)) != null) return null;
        for (String id : SNAP_PLAYER) {
            if (shown(w, pkg + ":id/" + id, 0.8, 0.5) != null) return whole(w, id);
        }
        // Une discussion, une histoire ou un résultat nommé « Spotlight » est une ligne de liste : ne pas compter.
        List<Node> spots = new java.util.ArrayList<>();
        outsideLists(w, w, false, "spotlight", spots, new int[]{MAX_NODES});
        int height = w.bottom() - w.top();
        boolean title = false, tabLabel = false;
        for (Node n : spots) {
            if (!n.visible() || !inside(n, w)) continue;
            String d = n.desc().trim().toLowerCase(java.util.Locale.ROOT);
            String t = n.text().trim().toLowerCase(java.util.Locale.ROOT);
            boolean named = d.equals("spotlight") || d.startsWith("spotlight,") || t.equals("spotlight");
            if (!named) continue;
            int middle = (n.top() + n.bottom()) / 2;
            boolean atBottom = middle > w.bottom() - height / 6;
            if (isSelected(n)) return new Cover(w, w.top(), atBottom ? n.top() : w.bottom(), "onglet Spotlight");
            title |= middle < w.top() + height / 4;
            tabLabel |= atBottom;
        }
        // Le titre de la page en haut et l'onglet en bas : on est sur Spotlight.
        return title && tabLabel ? whole(w, "Spotlight") : null;
    }

    /**
     * Éléments dont le texte ou la description contient {@code word}, sauf ceux des lignes d'une liste (élément
     * d'une liste moins haut que la moitié de la fenêtre ; une page qui défile de côté n'en est pas une).
     */
    private static void outsideLists(Node n, Node w, boolean inRow, String word, List<Node> found, int[] budget) {
        if (budget[0]-- <= 0) return;
        if (!inRow && contains(n, word)) found.add(n);
        boolean list = n.scrollable() || n.className().endsWith("RecyclerView") || n.className().endsWith("ListView");
        for (int i = 0, c = n.childCount(); i < c; i++) {
            Node child = n.child(i);
            if (child == null) continue;
            boolean row = list && child.bottom() - child.top() < (w.bottom() - w.top()) / 2;
            outsideLists(child, w, inRow || row, word, found, budget);
        }
    }

    // ------------------------------------------------------------------ Navigateurs

    private static final String[] URL_BARS = {"url_bar", "location_bar_edit_text", "url_field",
            "mozac_browser_toolbar_url_view", "omnibarTextInput", "url_bar_title"};

    private Seen memory(String pkg, int id) {
        String key = pkg + "#" + id;
        Seen seen = browsers.get(key);
        if (seen == null) {
            if (browsers.size() > 40) browsers.clear();
            browsers.put(key, seen = new Seen());
            // Fenêtre nouvelle (ou renumérotée) : repartir de ce que ce navigateur montrait en dernier.
            Seen last = latest.get(pkg);
            if (last != null) {
                seen.blocked = last.blocked;
                seen.title = last.title;
                seen.site = last.site;
            }
        }
        latest.put(pkg, seen);
        return seen;
    }

    private Cover browser(String pkg, int windowId, Node w) {
        Seen seen = memory(pkg, windowId);
        Node bar = null;
        for (String id : URL_BARS) {
            for (Node n : w.findById(pkg + ":id/" + id)) {
                if (n.visible()) {
                    bar = n;
                    break;
                }
            }
            if (bar != null) break;
        }
        Node web = first(w, n -> n.className().endsWith("WebView") && n.visible() && large(n, w, 0.8, 0.4));
        String title = web == null ? "" : web.text();

        if (bar == null) {
            // Barre cachée par le défilement : garder le verdict tant que la même page est à l'écran.
            // Pas de page visible (menu, boîte de dialogue) : ne rien oublier.
            if (web == null) return null;
            if (seen.blocked && (title.isEmpty() || title.equals(seen.title))) {
                return whole(w, "page déjà bloquée");
            }
            seen.blocked = false;
            // Page jamais vue avec sa barre (site ajouté à l'écran d'accueil, onglet sans barre) ou site qui
            // change de page sans faire revenir la barre : juger d'après la page et son titre.
            if (!title.equals(seen.title) && (webShorts(web) || tiktokTitle(title) || Urls.reelsTitle(title)
                    || Urls.blockedByTitle(seen.site, title))) {
                seen.blocked = true;
                seen.title = title;
                return whole(w, "page sans barre d'adresse");
            }
            return null;
        }
        String address = bar.text().isEmpty() ? bar.desc() : bar.text();
        boolean blocked = !bar.focused()
                && (Urls.blocked(address) || (Urls.youtubeWithoutPath(address) && web != null && webShorts(web))
                || Urls.blockedByTitle(address, title));
        seen.blocked = blocked;
        seen.title = title;
        if (!bar.focused()) seen.site = Urls.host(address);
        if (!blocked) return null;
        // Laisser la barre d'adresse (en haut ou en bas) pour pouvoir aller ailleurs. Si la page commence
        // juste après elle, couvrir exactement la page ; sinon, laisser une petite marge autour du champ.
        int height = bar.bottom() - bar.top(), margin = height / 6;
        boolean atTop = (bar.top() + bar.bottom()) / 2 < (w.top() + w.bottom()) / 2;
        if (atTop) {
            boolean adjacent = web != null && web.top() >= bar.bottom() && web.top() - bar.bottom() < height;
            int top = adjacent ? web.top() : bar.bottom() + margin;
            return new Cover(w, Math.max(w.top(), top), w.bottom(), "adresse");
        }
        boolean adjacent = web != null && web.bottom() <= bar.top() && bar.top() - web.bottom() < height;
        int bottom = adjacent ? web.bottom() : bar.top() - margin;
        return new Cover(w, w.top(), Math.min(w.bottom(), bottom), "adresse");
    }

    /** Titres des pages de TikTok lui-même (pas d'un article ou d'une recherche qui en parle). */
    private static boolean tiktokTitle(String title) {
        String t = title.trim().toLowerCase(java.util.Locale.ROOT);
        return t.startsWith("tiktok - make your day") || t.endsWith("| tiktok");
    }

    /** Lecteur Shorts reconnu dans la page web (identifiants de la version mobile de YouTube). */
    private static boolean webShorts(Node web) {
        return first(web, n -> {
            String id = n.id();
            return n.visible() && (id.equals("player-shorts-container") || id.equals("shorts-container")
                    || id.equals("shorts-inner-container") || id.startsWith("shorts-player"));
        }) != null;
    }

    // ------------------------------------------------------------------ outils

    private static Cover whole(Node w, String why) {
        return new Cover(w, w.top(), w.bottom(), why);
    }

    /** Bas de la zone à couvrir : au-dessus de la barre d'onglets si elle est tout en bas. */
    private static int above(Node w, Node bar) {
        if (bar == null) return w.bottom();
        int height = w.bottom() - w.top();
        return bar.top() > w.bottom() - height / 5 ? bar.top() : w.bottom();
    }

    /** Éléments dont le texte ou la description contient {@code word} (en minuscules). */
    private static List<Node> withText(Node window, String word) {
        List<Node> found = new java.util.ArrayList<>();
        first(window, n -> {
            if (contains(n, word)) found.add(n);
            return false;
        });
        return found;
    }

    private static boolean contains(Node n, String word) {
        return n.text().toLowerCase(java.util.Locale.ROOT).contains(word)
                || n.desc().toLowerCase(java.util.Locale.ROOT).contains(word);
    }

    static String shortId(Node n) {
        String id = n.id();
        return id.substring(id.indexOf('/') + 1);
    }

    private static boolean inside(Node n, Node w) {
        return Math.min(n.right(), w.right()) > Math.max(n.left(), w.left())
                && Math.min(n.bottom(), w.bottom()) > Math.max(n.top(), w.top());
    }

    /** Vrai si la partie de {@code n} située dans la fenêtre atteint ces proportions. */
    static boolean large(Node n, Node w, double minWidth, double minHeight) {
        if (!inside(n, w)) return false;
        int width = Math.min(n.right(), w.right()) - Math.max(n.left(), w.left());
        int height = Math.min(n.bottom(), w.bottom()) - Math.max(n.top(), w.top());
        return width >= minWidth * (w.right() - w.left()) && height >= minHeight * (w.bottom() - w.top());
    }

    private static Node shown(Node w, String id, double minWidth, double minHeight) {
        for (Node n : w.findById(id)) {
            if (n.visible() && large(n, w, minWidth, minHeight)) return n;
        }
        return null;
    }

    private static boolean isSelected(Node n) {
        return n.selected() || first(n, Node::selected) != null;
    }

    /** Vrai si, dans la barre d'onglets, l'onglet sélectionné porte ce nom. */
    private static boolean selectedTab(Node bar, String name) {
        return first(bar, n -> n != bar && n.selected() && first(n, c -> named(c, name)) != null) != null;
    }

    private static boolean named(Node n, String name) {
        String d = n.desc().trim().toLowerCase(java.util.Locale.ROOT);
        String t = n.text().trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals(name) || d.equals(name) || d.startsWith(name + ",");
    }

    interface Test {
        boolean ok(Node n);
    }

    /** Premier élément (parcours en largeur, borné) qui vérifie le test. */
    static Node first(Node root, Test test) {
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(root);
        for (int seen = 0; !queue.isEmpty() && seen < MAX_NODES; seen++) {
            Node n = queue.poll();
            if (test.ok(n)) return n;
            for (int i = 0, c = n.childCount(); i < c; i++) {
                Node child = n.child(i);
                if (child != null) queue.add(child);
            }
        }
        return null;
    }
}
