import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import fr.bloqueur.vertical.core.Appearance;
import fr.bloqueur.vertical.core.Apps;
import fr.bloqueur.vertical.core.ChartScale;
import fr.bloqueur.vertical.core.Detector;
import fr.bloqueur.vertical.core.Regions;
import fr.bloqueur.vertical.core.SettingsGuard;
import fr.bloqueur.vertical.core.State;
import fr.bloqueur.vertical.core.State.Mode;
import fr.bloqueur.vertical.core.State.Step;
import fr.bloqueur.vertical.core.Stats;
import fr.bloqueur.vertical.core.Store;
import fr.bloqueur.vertical.core.TimeKeeper;
import fr.bloqueur.vertical.core.Urls;

/** Tests de la logique de l'appli Android (sans téléphone). Lancer : python3 tester.py */
public final class Tests {
    private static final long HOUR = 3600_000L, DAY = 24 * HOUR;
    private static final ZoneId PARIS = ZoneId.of("Europe/Paris");
    private static int checks, failures;

    public static void main(String[] args) {
        dates();
        clock();
        periods();
        counters();
        chart();
        urls();
        apps();
        detection();
        browsers();
        domainOnly();
        guard();
        regions();
        System.out.println(checks + " vérifications, " + failures + " échec(s)");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures++;
            System.out.println("ÉCHEC : " + what);
        }
    }

    private static long paris(int y, int m, int d, int h, int min) {
        return ZonedDateTime.of(y, m, d, h, min, 0, 0, PARIS).toInstant().toEpochMilli();
    }

    private static final class Memory implements Store {
        final Map<String, Long> map = new HashMap<>();

        @Override
        public long get(String key, long def) {
            return map.getOrDefault(key, def);
        }

        @Override
        public void put(String key, long value) {
            map.put(key, value);
        }
    }

    // ------------------------------------------------------------------ dates et horloge

    private static void dates() {
        check(TimeKeeper.START == paris(2027, 1, 1, 0, 0), "début = 1er janvier 2027 00:00 à Paris");
        check(TimeKeeper.END == paris(2027, 6, 1, 0, 0), "fin = 1er juin 2027 00:00 à Paris");
        check(TimeKeeper.daysLeft(TimeKeeper.START) == 151, "151 jours au début");
        check(TimeKeeper.daysLeft(paris(2026, 12, 29, 12, 0)) == 154, "154 jours le 29 décembre");
        check(TimeKeeper.daysLeft(paris(2027, 5, 31, 23, 59)) == 1, "1 jour le 31 mai au soir");
        check(TimeKeeper.daysLeft(TimeKeeper.END) == 0, "0 à la fin");
    }

    private static void clock() {
        // Bascule du 31 décembre au 1er janvier : le compteur interne avance, pas l'heure du téléphone.
        Memory m = new Memory();
        TimeKeeper k = new TimeKeeper(m);
        long before = paris(2026, 12, 31, 23, 59);
        k.webSample(before, 1000, 5);
        check(!k.started(1000, 5, before), "31/12 23:59 : pas commencé");
        check(!k.started(2000, 5, paris(2027, 3, 1, 0, 0)), "horloge avancée à mars : toujours pas commencé");
        check(!k.expired(2000, 5, paris(2027, 7, 1, 0, 0)), "horloge avancée à juillet : pas terminé");
        check(k.started(1000 + 60_000, 5, before), "une minute plus tard : commencé");
        check(k.started(3000 + 60_000, 5, paris(2020, 1, 1, 0, 0)), "horloge reculée : reste commencé");
        check(new TimeKeeper(m).started(10, 6, paris(2020, 1, 1, 0, 0)), "après redémarrage, horloge fausse : reste commencé");

        // Bascule du 31 mai au 1er juin.
        m = new Memory();
        k = new TimeKeeper(m);
        long last = paris(2027, 5, 31, 23, 59);
        k.webSample(last, 0, 1);
        check(k.started(0, 1, last) && !k.expired(0, 1, last), "31/05 23:59 : verrouillé");
        check(!k.expired(30_000, 1, paris(2030, 1, 1, 0, 0)), "horloge avancée : toujours verrouillé");
        check(k.expired(61_000, 1, last), "1er juin : terminé");
        check(k.expired(62_000, 1, paris(2026, 1, 1, 0, 0)), "une fois terminé, le reste");

        // Redémarrage sans réseau, loin de la date : tricher sur l'heure ne change rien.
        m = new Memory();
        k = new TimeKeeper(m);
        long dec20 = paris(2026, 12, 20, 12, 0);
        k.webSample(dec20, 0, 1);
        check(!k.started(HOUR, 2, paris(2027, 2, 1, 0, 0)), "hors ligne, horloge avancée loin du début : pas commencé");
        check(!k.expired(HOUR, 2, paris(2027, 7, 1, 0, 0)), "hors ligne, horloge avancée : pas terminé");

        // Redémarrage sans réseau, téléphone resté éteint pendant le passage : l'heure du téléphone est crue
        // parce que la dernière heure sûre est à moins de 48 h de la date.
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(paris(2026, 12, 31, 12, 0), 0, 1);
        check(k.started(60_000, 2, paris(2027, 1, 1, 8, 0)), "éteint pendant la nuit du 31 : commencé au rallumage");
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(paris(2027, 5, 30, 12, 0), 0, 1);
        check(k.expired(60_000, 2, paris(2027, 6, 1, 8, 0)), "éteint au 1er juin : terminé sans réseau");

        // Éteint le 31 décembre, rallumé sans réseau avec l'horloge reculée : verrouillé jusqu'à preuve du contraire.
        m = new Memory();
        k = new TimeKeeper(m);
        long dec31 = paris(2026, 12, 31, 12, 0);
        k.webSample(dec31, 0, 1);
        check(k.started(60_000, 2, paris(2026, 12, 1, 0, 0)), "horloge reculée hors ligne à la veille : verrouillé");
        k.webSample(dec31 + HOUR, 120_000, 2);
        check(!k.started(120_000, 2, dec31 + HOUR), "le réseau revient avant janvier : de nouveau libre");
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(dec31, 0, 1);
        check(!k.started(60_000, 2, dec31 + 2 * HOUR), "rallumage normal hors ligne le 31 : libre");
        check(!new TimeKeeper(new Memory()).started(0, 1, 0), "premier lancement sans heure : libre");

        // Le 30 décembre, heure avancée à la main, redémarrage, pas encore d'heure réseau : supposition seulement.
        m = new Memory();
        k = new TimeKeeper(m);
        long dec30 = paris(2026, 12, 30, 12, 0);
        k.webSample(dec30, 0, 1);
        check(k.started(60_000, 2, paris(2027, 1, 2, 12, 0)) && !k.startConfirmed(),
                "horloge au 2 janvier hors ligne : supposé commencé, non confirmé");
        k.webSample(dec30 + HOUR, 120_000, 2);
        check(!k.started(120_000, 2, dec30 + HOUR) && !k.startConfirmed(), "le réseau revient : de nouveau libre");
        check(!k.started(200_000, 3, dec30 + 2 * HOUR), "redémarrage suivant : toujours libre");
        k.webSample(TimeKeeper.START, 300_000, 3);
        check(k.started(300_000, 3, TimeKeeper.START) && k.startConfirmed(), "heure sûre au 1er janvier : confirmé");
        // Éteint à minuit, rallumé sans réseau le 1er : reculer l'horloge ensuite ne lève pas le verrou.
        long eve = paris(2026, 12, 31, 23, 0), morning = paris(2027, 1, 1, 8, 0);
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(eve, 0, 1);
        check(k.started(30_000, 2, morning), "rallumé le 1er sans réseau : verrouillé");
        check(k.started(90_000, 2, eve + HOUR / 2), "horloge remise au 31 à 23 h 30 : reste verrouillé");
        check(k.started(120_000, 2, paris(2026, 12, 31, 8, 0)), "reculée au 31 au matin : reste verrouillé");
        check(k.started(30_000, 3, eve + HOUR / 2), "redémarrage avec l'horloge au 31 : reste verrouillé");
        check(!k.expired(30_000, 3, eve + HOUR / 2), "et rien n'est terminé");
        k.webSample(morning + 600_000, 60_000, 3);
        check(k.started(60_000, 3, eve) && k.startConfirmed(), "réseau revenu le 1er : confirmé");
        // La supposition n'est jamais définitive : la première heure sûre d'avant le 1er janvier la lève.
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(dec30, 0, 1);
        k.started(60_000, 2, paris(2027, 1, 2, 12, 0));
        check(k.started(90_000, 2, dec30), "horloge remise, toujours hors ligne : la supposition tient");
        check(k.started(30_000, 3, dec30), "même après un redémarrage");
        k.webSample(dec30 + HOUR, 60_000, 3);
        check(!k.started(60_000, 3, dec30 + HOUR) && !k.startConfirmed(), "heure sûre du 30 : de nouveau libre");
        check(!k.started(30_000, 4, dec30 + 2 * HOUR), "et le reste au redémarrage hors ligne");
        k.started(30_000, 5, paris(2027, 1, 2, 12, 0));
        k.networkSample(dec30 + 5 * HOUR, 40_000, 5);
        check(!k.started(40_000, 5, dec30 + 5 * HOUR), "l'heure réseau d'Android la lève aussi");
        // La supposition n'empêche jamais la fin, avec ou sans réseau.
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(eve, 0, 1);
        k.started(30_000, 2, morning);
        k.webSample(TimeKeeper.END, 60_000, 2);
        check(k.expired(60_000, 2, morning), "heure sûre au 1er juin : terminé malgré la supposition");
        check(State.mode(k.started(60_000, 2, morning), k.expired(60_000, 2, morning)) == Mode.EXPIRED, "mode terminé");
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(eve, 0, 1);
        k.started(30_000, 2, morning);
        check(k.expired(TimeKeeper.END - eve, 2, morning), "sans réseau, le temps allumé suffit à terminer");

        // La fin, elle, est définitive même hors ligne.
        m = new Memory();
        k = new TimeKeeper(m);
        k.webSample(paris(2027, 5, 31, 12, 0), 0, 1);
        check(k.expired(60_000, 2, paris(2027, 6, 1, 8, 0)), "éteint au 1er juin : terminé");
        check(k.expired(90_000, 2, paris(2027, 5, 31, 13, 0)), "horloge reculée ensuite : reste terminé");

        // Faux serveur d'heure (sur son propre Wi-Fi) : l'heure réseau d'Android ne fait pas bondir le temps.
        m = new Memory();
        k = new TimeKeeper(m);
        long jan = paris(2027, 1, 10, 12, 0), june = paris(2027, 6, 2, 0, 0);
        k.webSample(jan, 0, 1);
        k.networkSample(june, HOUR, 1);
        check(!k.expired(HOUR, 1, jan), "fausse heure réseau après l'heure chiffrée : ignorée");
        k.networkSample(june, 60_000, 2);
        check(!k.expired(60_000, 2, jan) && !k.hasTrusted(2), "fausse heure réseau après redémarrage : ignorée");
        k.networkSample(jan + DAY, 70_000, 2);
        check(k.hasTrusted(2) && k.now(70_000, 2) == jan + DAY, "heure réseau plausible après redémarrage : acceptée");
        k.webSample(june, 80_000, 2);
        check(k.expired(80_000, 2, jan), "l'heure chiffrée, elle, termine");
        k = new TimeKeeper(new Memory());
        k.networkSample(jan, 0, 1);
        check(k.started(0, 1, jan), "pas encore d'heure chiffrée : l'heure réseau sert");

        // Jamais d'heure sûre : rien ne commence sur la seule heure du téléphone.
        k = new TimeKeeper(new Memory());
        check(!k.started(HOUR, 1, paris(2027, 3, 1, 0, 0)) && k.now(HOUR, 1) == 0, "sans heure sûre : rien");
    }

    // ------------------------------------------------------------------ périodes

    private static void periods() {
        check(State.mode(false, false) == Mode.BEFORE, "avant");
        check(State.mode(true, false) == Mode.LOCKED, "verrouillé");
        check(State.mode(true, true) == Mode.EXPIRED, "terminé");

        State s = new State(new Memory());
        check(s.trialOn() && s.blocking(Mode.BEFORE), "essai actif par défaut");
        s.setTrial(false);
        check(!s.blocking(Mode.BEFORE), "essai désactivé : plus de blocage avant janvier");
        check(s.blocking(Mode.LOCKED), "le verrou bloque même si l'essai était désactivé");
        check(!s.blocking(Mode.EXPIRED), "plus rien après juin");

        check(s.step(true, true, true, true, true) == Step.INTRO, "l'explication d'abord");
        s.acceptIntro();
        check(s.step(false, false, false, false, false) == Step.NOTIFICATIONS, "puis notifications");
        check(s.step(true, false, false, false, true) == Step.BATTERY, "puis batterie");
        check(s.step(true, true, false, false, true) == Step.SERVICE, "puis accessibilité");
        check(s.step(true, true, true, false, true) == Step.ADMIN, "administrateur en dernier");
        check(s.step(true, true, true, true, false) == Step.TIME, "puis l'heure");
        check(!s.finishSetup(Step.ADMIN) && !s.setupDone(), "pas fini tant qu'il manque quelque chose");
        check(s.finishSetup(Step.DONE) && s.setupDone() && !s.finishSetup(Step.DONE), "fini une seule fois");

        check(!s.promptAtLock(Mode.BEFORE, false), "pas d'ouverture forcée avant janvier");
        check(!s.promptAtLock(Mode.LOCKED, true), "rien ne manque : pas d'ouverture");
        check(s.promptAtLock(Mode.LOCKED, false), "au verrou, s'il manque quelque chose : ouverture");
        check(!s.promptAtLock(Mode.LOCKED, false), "une seule fois");
        check(!new State(new Memory()).promptAtLock(Mode.LOCKED, false), "pas sans avoir lu l'explication");

        check(State.progress(TimeKeeper.START - DAY) == 0f, "barre vide avant janvier");
        check(State.progress(TimeKeeper.START) == 0f && State.progress(TimeKeeper.END) == 1f, "de 0 à 100 %");
        check(Math.abs(State.progress((TimeKeeper.START + TimeKeeper.END) / 2) - .5f) < .001f, "moitié");
    }

    // ------------------------------------------------------------------ compteurs et graphique

    private static void counters() {
        Stats s = new Stats(new Memory());
        check(s.total() == 0 && s.series(100).length == 1, "vide");
        s.start(100);
        s.record(100);
        s.record(100);
        s.record(103);
        check(s.total() == 3 && s.count(100) == 2 && s.count(101) == 0 && s.count(103) == 1, "par jour");
        long[] series = s.series(104);
        check(series.length == 5 && series[0] == 2 && series[3] == 1 && series[4] == 0, "série depuis le premier jour");
        check(s.series(50).length == 1, "horloge revenue avant le premier jour : pas d'erreur");

        Appearance a = new Appearance();
        check(a.update(true, 0), "première apparition comptée");
        check(!a.update(true, 350) && !a.update(true, 700), "tant qu'il reste : pas recompté");
        check(!a.update(false, 1000) && !a.update(true, 1500), "disparition brève : la même");
        a.update(false, 2000);
        check(a.update(true, 2000 + Appearance.GAP_MS), "après une vraie pause : une nouvelle");
    }

    private static void chart() {
        long[] c = ChartScale.cumulate(new long[]{2, 0, 3});
        check(c.length == 3 && c[0] == 2 && c[1] == 2 && c[2] == 5, "cumul");
        check(ChartScale.ticks(4).equals(List.of(0L, 1L, 2L, 3L, 4L)), "petites valeurs : " + ChartScale.ticks(4));
        check(ChartScale.ticks(159).equals(List.of(0L, 50L, 100L, 159L)), "159 : " + ChartScale.ticks(159));
        check(ChartScale.ticks(158).equals(List.of(0L, 50L, 100L, 158L)), "comme la maquette F1");
        check(ChartScale.ticks(1_000_000).size() <= 7, "grandes valeurs");
        check(ChartScale.showDots(1) && ChartScale.showDots(31) && !ChartScale.showDots(32),
                "points masqués au-delà d'un mois");
        for (int days : new int[]{1, 3, 7, 46, 160}) {
            check(ChartScale.position(0, days) > 0 && ChartScale.position(days - 1, days) < 1, "dans le cadre " + days);
            int[] labels = ChartScale.labelDays(days);
            check(labels[0] == 0 && labels[1] > 0 && labels[2] > labels[1] && labels[3] > labels[2], "dates " + days);
        }
    }

    // ------------------------------------------------------------------ adresses et applications

    private static void urls() {
        String[] blocked = {"youtube.com/shorts/abc", "https://www.youtube.com/shorts/abc?x=1",
                "m.youtube.com/shorts", "tiktok.com", "www.tiktok.com/@a/video/1", "vm.tiktok.com/x",
                "instagram.com/reels/abc", "www.instagram.com/reel/abc/", "instagram.com/quelquun/reel/abc",
                "instagram.com/quelquun/reels/", "facebook.com/reel/123", "m.facebook.com/reels",
                "fb.com/reel/1", "snapchat.com/spotlight/x", "www.snapchat.com/@a/spotlight/y"};
        for (String u : blocked) check(Urls.blocked(u), "doit bloquer " + u);
        String[] free = {"youtube.com/watch?v=abc", "m.youtube.com", "youtube.com/results?search_query=shorts",
                "youtube.com/@chaine/videos", "instagram.com", "instagram.com/quelquun/", "instagram.com/p/abc",
                "instagram.com/stories/x/1", "facebook.com/watch", "facebook.com/groups/1", "snapchat.com",
                "web.snapchat.com", "google.com/search?q=youtube.com/shorts", "en.wikipedia.org/wiki/YouTube_Shorts",
                "nottiktok.com", "youtube shorts", ""};
        for (String u : free) check(!Urls.blocked(u), "ne doit pas bloquer " + u);
        check(Urls.youtubeWithoutPath("youtube.com") && Urls.youtubeWithoutPath("m.youtube.com"), "domaine seul");
        check(!Urls.youtubeWithoutPath("youtube.com/watch?v=a"), "adresse complète");
    }

    private static void apps() {
        for (String p : new String[]{"com.android.dialer", "com.samsung.android.dialer", "com.google.android.dialer",
                "com.samsung.android.messaging", "com.google.android.apps.messaging", "com.android.phone",
                "com.sec.android.app.safetyassurance", "com.whatsapp", "fr.pronote.mobile"}) {
            check(!Apps.blockable(p) && !Apps.watched().contains(p), "jamais surveillée : " + p);
        }
        for (String p : Apps.SETTINGS) check(!Apps.blockable(p), "les réglages ne sont jamais couverts : " + p);
        check(Apps.guarded("android") && !Apps.blockable("android") && Apps.watched().contains("android"),
                "fenêtres du système : gardées, jamais couvertes comme une vidéo");
    }

    // ------------------------------------------------------------------ détection

    private static final String YT = "com.google.android.youtube", IG = "com.instagram.android",
            FB = "com.facebook.katana", SC = "com.snapchat.android", CH = "com.android.chrome";

    private static FakeNode view(String id) {
        return FakeNode.node("android.view.ViewGroup").id(id);
    }

    private static Detector.Cover detect(String pkg, FakeNode window) {
        return new Detector().detect(pkg, window);
    }

    private static FakeNode tab(String name, boolean selected) {
        FakeNode t = FakeNode.node("android.widget.Button",
                FakeNode.node("android.widget.TextView").text(name)).desc(name);
        return selected ? t.select() : t;
    }

    private static void detection() {
        FakeNode pivot = FakeNode.node("android.widget.FrameLayout", tab("Home", false), tab("Shorts", true))
                .id(YT + ":id/pivot_bar").at(0, 2200, 1080, 2340);
        Detector.Cover c = detect(YT, FakeNode.window(view(YT + ":id/reel_recycler"), pivot));
        check(c != null && c.bottom == 2200, "Shorts bloqué, onglets laissés libres");
        check(detect(YT, FakeNode.window(view(YT + ":id/reel_player_page_container"))) != null, "autre identifiant");
        check(detect(YT, FakeNode.window(pivot)) != null, "onglet Shorts sans identifiant du lecteur");
        check(detect(YT, FakeNode.window(FakeNode.node("androidx.recyclerview.widget.RecyclerView")
                .id(YT + ":id/nouveau_reel_list"))) != null, "identifiant renommé");
        FakeNode home = FakeNode.node("android.widget.FrameLayout", tab("Home", true), tab("Shorts", false))
                .id(YT + ":id/pivot_bar").at(0, 2200, 1080, 2340);
        check(detect(YT, FakeNode.window(home, view(YT + ":id/results"))) == null, "accueil libre");
        check(detect(YT, FakeNode.window(view(YT + ":id/watch_player").at(0, 80, 1080, 700), home)) == null,
                "vidéo longue libre");
        check(detect(YT, FakeNode.window(view(YT + ":id/watch_player").at(0, 80, 1080, 700), pivot)) == null,
                "vidéo longue ouverte depuis l'onglet Shorts : libre");
        check(detect(YT, FakeNode.window(view(YT + ":id/reel_recycler").at(0, 1500, 500, 2000))) == null,
                "petite étagère de Shorts dans l'accueil : libre");
        check(detect(YT, FakeNode.window(view(YT + ":id/reel_recycler").hidden())) == null, "élément caché");

        c = detect(IG, FakeNode.window(view(IG + ":id/clips_viewer_view_pager")));
        check(c != null, "Reels Instagram");
        check(detect(IG, FakeNode.window(view(IG + ":id/reel_viewer_root"), view(IG + ":id/reel_viewer_media_container"))) == null,
                "stories Instagram libres");
        check(detect(IG, FakeNode.window(view(IG + ":id/main_feed_action_bar").at(0, 80, 1080, 220),
                view(IG + ":id/clips_video_container").at(0, 500, 1080, 1600))) == null, "vidéo du fil libre");
        FakeNode igBar = FakeNode.node("android.widget.LinearLayout", tab("Home", false), tab("Reels", true))
                .id(IG + ":id/tab_bar").at(0, 2200, 1080, 2340);
        c = detect(IG, FakeNode.window(igBar));
        check(c != null && c.bottom == 2200, "onglet Reels, barre laissée");

        check(detect(FB, FakeNode.window(FakeNode.node("android.view.View").desc("Reels, onglet 2 sur 5")
                .select().at(216, 2200, 432, 2340))) != null, "onglet Reels Facebook");
        check(detect(FB, FakeNode.window(FakeNode.node("android.view.View").desc("Reels, onglet 2 sur 5")
                .at(216, 2200, 432, 2340), view(FB + ":id/feed"))) == null, "fil Facebook libre");
        check(detect(FB, FakeNode.window(FakeNode.node("android.widget.Button").desc("Reel"))) != null,
                "lecteur Reel");
        check(detect(FB, FakeNode.window(FakeNode.node("android.widget.Button").desc("Reel")
                .at(0, 500, 300, 900))) == null, "vignette Reel dans le fil : libre");
        check(detect("com.facebook.lite", FakeNode.window(view("x"))) != null, "Facebook Lite : couvert en entier");
        for (String post : new String[]{"#FbShorts", "Regarde mes #fbshorts", "FbShorts vidéo du jour", "fbshorts"}) {
            check(detect(FB, FakeNode.window(FakeNode.node("android.view.View").desc(post),
                    FakeNode.node("android.widget.TextView").text(post))) == null, "publication Facebook : " + post);
        }
        check(detect(FB, FakeNode.window(FakeNode.node("android.view.View")
                .desc("FbShortsComposerAttachmentComponentSpec_STICKER"))) != null, "composant du lecteur Reels");
        check(detect("com.instagram.lite", FakeNode.window()) != null, "Instagram Lite : couvert en entier");
        check(Apps.watched().contains("com.instagram.lite") && Apps.blockable("com.instagram.lite"), "Lite surveillée");

        check(detect("com.zhiliaoapp.musically", FakeNode.window()) != null, "TikTok en entier");
        check(detect(SC, FakeNode.window(view(SC + ":id/camera_capture_button").at(400, 1900, 700, 2200),
                FakeNode.node("android.view.View").desc("Spotlight").at(850, 2200, 1080, 2340))) == null,
                "appareil photo Snapchat libre");
        check(detect(SC, FakeNode.window(view(SC + ":id/spotlight_container"))) != null, "Spotlight");
        c = detect(SC, FakeNode.window(FakeNode.node("android.view.View").desc("Spotlight").select()
                .at(850, 2200, 1080, 2340)));
        check(c != null && c.bottom == 2200, "onglet Spotlight");
        check(detect(SC, FakeNode.window(FakeNode.node("android.widget.TextView").text("Chat"))) == null,
                "messages Snapchat libres");
        FakeNode spotTab = FakeNode.node("android.view.View").desc("Spotlight").at(850, 2200, 1080, 2340);
        FakeNode spotTitle = FakeNode.node("android.widget.TextView").text("Spotlight").at(420, 120, 660, 200);
        for (int top : new int[]{300, 1100}) {
            FakeNode chat = FakeNode.node("android.widget.LinearLayout",
                    FakeNode.node("android.widget.TextView").text("Spotlight").at(200, top + 20, 500, top + 80))
                    .desc("Spotlight, nouveau Snap").at(0, top, 1080, top + 180);
            check(detect(SC, FakeNode.window(FakeNode.node("androidx.recyclerview.widget.RecyclerView", chat)
                    .at(0, 260, 1080, 2200), spotTab)) == null, "discussion nommée Spotlight : libre (" + top + ")");
        }
        check(detect(SC, FakeNode.window(spotTitle, spotTab)) != null, "page Spotlight : titre et onglet");
        check(detect(SC, FakeNode.window(FakeNode.node("androidx.recyclerview.widget.RecyclerView",
                FakeNode.node("android.widget.FrameLayout", spotTitle)).scroll(), spotTab)) != null,
                "page Spotlight dans des pages qui défilent de côté");
        check(detect(SC, FakeNode.window(FakeNode.node("android.widget.TextView").text("Spotlight")
                .at(200, 900, 500, 960), spotTab)) == null, "mot Spotlight au milieu de l'écran : libre");
        check(detect("com.whatsapp", FakeNode.window(view("x"))) == null, "autre appli");
    }

    private static FakeNode urlBar(String address, int top, int bottom) {
        return FakeNode.node("android.widget.EditText").id(CH + ":id/url_bar").text(address).at(200, top, 700, bottom);
    }

    private static FakeNode web(String title, int top, int bottom) {
        return FakeNode.node("android.webkit.WebView").text(title).at(0, top, 1080, bottom);
    }

    private static void domainOnly() {
        check(Urls.blockedByTitle("instagram.com", "Reels • Instagram"), "Instagram, domaine seul, titre Reels");
        check(Urls.blockedByTitle("www.facebook.com", "Reel | Facebook"), "Facebook, domaine seul");
        check(Urls.blockedByTitle("snapchat.com", "Spotlight - Snapchat"), "Spotlight, domaine seul");
        check(!Urls.blockedByTitle("instagram.com", "Instagram") && !Urls.blockedByTitle("facebook.com", "Facebook"),
                "accueils libres");
        check(!Urls.blockedByTitle("facebook.com/groups/1", "Reels"), "adresse complète : le titre ne compte pas");
        check(!Urls.blockedByTitle("fr.wikipedia.org", "Reel — Wikipédia"), "autre site");
        check(!Urls.blockedByTitle("facebook.com", "Freelance"), "mot entier seulement");

        Detector d = new Detector();
        check(d.detect(CH, FakeNode.window(web("TikTok - Make Your Day", 0, 2340))) != null, "TikTok sans barre");
        check(new Detector().detect(CH, FakeNode.window(FakeNode.node("android.webkit.WebView",
                view("player-shorts-container")).at(0, 0, 1080, 2340))) != null, "raccourci Shorts sans barre");
        check(new Detector().detect(CH, FakeNode.window(web("Accueil", 0, 2340))) == null, "page sans barre : libre");
        d = new Detector();
        d.detect(CH, FakeNode.window(urlBar("tiktok.com", 63, 210), web("T", 210, 2337)));
        check(d.detect(CH, FakeNode.window(view("menu"))) == null, "menu : rien à couvrir");
        check(d.detect(CH, FakeNode.window(web("T", 63, 2337))) != null, "après le menu : toujours bloqué");

        // Reels sans barre d'adresse : d'après le titre, et le dernier site vu.
        check(new Detector().detect(CH, FakeNode.window(web("Reels • Instagram", 0, 2340))) != null,
                "Reels en raccourci d'écran d'accueil");
        check(new Detector().detect(CH, FakeNode.window(web("Instagram", 0, 2340))) == null, "accueil Instagram libre");
        check(new Detector().detect(CH, FakeNode.window(web("Funny reel | Facebook", 0, 2340))) != null, "Reel Facebook");
        // Appli Google (pas de barre d'adresse) : les recherches et articles restent libres.
        String google = "com.google.android.googlequicksearchbox";
        for (String title : new String[]{"tiktok - Recherche Google", "instagram reels - Google Search",
                "TikTok - Wikipedia", "Comment télécharger des Reels Instagram - Blog"}) {
            check(new Detector().detect(google, FakeNode.window(web(title, 0, 2340))) == null, "libre : " + title);
        }
        check(new Detector().detect(google, FakeNode.window(web("danse (@x) | TikTok", 0, 2340))) != null,
                "vidéo TikTok dans l'appli Google");
        d = new Detector();
        check(d.detect(CH, FakeNode.window(urlBar("instagram.com", 63, 210), web("Instagram", 210, 2337))) == null,
                "accueil avec barre");
        check(d.detect(CH, FakeNode.window(web("Reels", 63, 2337))) != null, "onglet Reels, barre cachée");
        check(d.detect(CH, FakeNode.window(web("Reels", 63, 2337))) != null, "et il reste couvert");
        check(d.detect(CH, FakeNode.window(web("Instagram", 63, 2337))) == null, "retour à l'accueil : libre");
        d = new Detector();
        d.detect(CH, FakeNode.window(urlBar("fr.wikipedia.org/wiki/Reel", 63, 210), web("Reel", 210, 2337)));
        check(d.detect(CH, FakeNode.window(web("Reel", 63, 2337))) == null, "article « Reel » : libre");
        d.detect(CH, FakeNode.window(urlBar("fr.wikipedia.org/wiki/x", 63, 210), web("Instagram Reels", 210, 2337)));
        check(d.detect(CH, FakeNode.window(web("Instagram Reels", 63, 2337))) == null,
                "article sur les Reels, barre cachée ensuite : libre");

        // Deux fenêtres d'un même navigateur.
        d = new Detector();
        check(d.detect(CH, 1, FakeNode.window(urlBar("tiktok.com", 63, 210), web("T", 210, 2337))) != null, "fenêtre 1");
        check(d.detect(CH, 2, FakeNode.window(urlBar("example.com", 63, 210), web("E", 210, 2337))) == null, "fenêtre 2");
        check(d.detect(CH, 1, FakeNode.window(web("T", 63, 2337))) != null, "fenêtre 1, barre cachée : toujours couverte");
        check(d.detect(CH, 7, FakeNode.window(web("E", 63, 2337))) == null, "fenêtre nouvelle : reprend la dernière");
        check(Apps.BROWSERS.contains("com.google.android.googlequicksearchbox"), "navigateur de l'appli Google");
    }

    private static void regions() {
        int[] base = {0, 0, 100, 100};
        // Seules les petites fenêtres laissent passer les appuis (elles peuvent cacher les boutons d'un appel).
        check(Regions.floating(true, 336, 597, 1080, 2400), "image dans l'image : appuis transmis");
        check(Regions.floating(false, 700, 1400, 1080, 2400), "vue flottante : appuis transmis");
        check(!Regions.floating(false, 1080, 2400, 1080, 2400), "plein écran : appuis retenus");
        check(!Regions.floating(false, 1080, 1180, 1080, 2400), "écran partagé en portrait : appuis retenus");
        check(!Regions.floating(false, 1180, 1080, 2400, 1080), "écran partagé en paysage : appuis retenus");
        // Ce qui est posé sur une fenêtre à couvrir : reste visible (trou) ou non.
        int[] full = {0, 0, 1080, 2400}, pip = {702, 1234, 1038, 1831}, volume = {912, 702, 1059, 1634};
        check(!Regions.keepsHole(false, true, pip, pip, true, 1080, 2400),
                "menu ouvert par un appui sur l'image dans l'image : pas de trou");
        check(!Regions.keepsHole(false, false, pip, pip, true, 1080, 2400), "menu non signalé comme tel : pas de trou");
        check(!Regions.keepsHole(false, false, new int[]{702, 1234, 1038, 1600}, pip, true, 1080, 2400),
                "fenêtre du système sur plus de la moitié : pas de trou");
        check(Regions.keepsHole(false, false, volume, new int[]{702, 521, 1038, 1118}, true, 1080, 2400),
                "volume sur un bord de la petite fenêtre : reste visible");
        check(Regions.keepsHole(false, false, new int[]{702, 1234, 850, 1380}, pip, true, 1080, 2400),
                "petite bulle (appel) : reste visible");
        check(Regions.keepsHole(true, true, pip, pip, true, 1080, 2400), "appli (appel vidéo) : toujours visible");
        check(Regions.keepsHole(true, false, full, full, false, 1080, 2400), "clavier : toujours visible");
        check(Regions.keepsHole(false, false, volume, full, false, 1080, 2400), "plein écran : volume visible");
        check(!Regions.keepsHole(false, false, full, full, false, 1080, 2400), "voile sur tout l'écran : pas de trou");
        check(Regions.subtract(base, List.of()).size() == 1, "rien au-dessus");
        check(Regions.subtract(base, List.of(new int[]{0, 0, 100, 100})).isEmpty(), "tout recouvert");
        List<int[]> parts = Regions.subtract(base, List.of(new int[]{20, 30, 60, 70}));
        int area = 0;
        boolean overlap = false;
        for (int[] r : parts) {
            area += (r[2] - r[0]) * (r[3] - r[1]);
            overlap |= r[0] < 60 && r[2] > 20 && r[1] < 70 && r[3] > 30;
        }
        check(parts.size() == 4 && area == 10_000 - 1600 && !overlap, "fenêtre flottante laissée libre");
        check(Regions.subtract(base, List.of(new int[]{200, 200, 300, 300})).size() == 1, "trou ailleurs");
    }

    private static void browsers() {
        Detector d = new Detector();
        Detector.Cover c = d.detect(CH, FakeNode.window(urlBar("m.youtube.com/shorts/x", 63, 210), web("S", 210, 2337)));
        check(c != null && c.top == 210 && c.bottom == 2340, "Shorts Chrome : page couverte, barre libre");
        c = d.detect(CH, FakeNode.window(web("S", 63, 2337)));
        check(c != null, "barre cachée par le défilement : reste couvert");
        check(d.detect(CH, FakeNode.window(web("Autre page", 63, 2337))) == null, "autre page : libre");
        c = d.detect(CH, FakeNode.window(web("S", 0, 2150), urlBar("tiktok.com", 2180, 2320)));
        check(c != null && c.bottom == 2150 && c.top == 0, "barre en bas");
        check(d.detect(CH, FakeNode.window(urlBar("m.youtube.com/watch?v=x", 63, 210), web("W", 210, 2337))) == null,
                "vidéo longue libre");
        check(d.detect(CH, FakeNode.window(web("W", 63, 2337))) == null, "barre cachée après une page libre");
        check(d.detect(CH, FakeNode.window(urlBar("youtube.com/shorts/x", 63, 210).focus(), web("W", 210, 2337))) == null,
                "adresse en cours de saisie : libre");
        check(new Detector().detect(CH, FakeNode.window(urlBar("youtube.com", 63, 210),
                FakeNode.node("android.webkit.WebView", view("player-shorts-container")).at(0, 210, 1080, 2337))) != null,
                "domaine seul mais lecteur Shorts dans la page");
        check(new Detector().detect(CH, FakeNode.window(urlBar("youtube.com", 63, 210), web("Accueil", 210, 2337))) == null,
                "accueil YouTube libre");
        check(new Detector().detect("com.sec.android.app.sbrowser", FakeNode.window(FakeNode.node("android.widget.EditText")
                .id("com.sec.android.app.sbrowser:id/location_bar_edit_text").text("instagram.com/reels/a")
                .at(100, 100, 900, 200))) != null, "Samsung Internet");
    }

    // ------------------------------------------------------------------ pages des réglages

    private static final String NAME = "Bloqueur vertical",
            MARKER = "couvre les vidéos verticales jusqu'au 1er juin 2027",
            SETTINGS = "com.android.settings", INSTALLER = "com.google.android.packageinstaller";

    private static FakeNode label(String text) {
        return FakeNode.node("android.widget.TextView").text(text);
    }

    private static FakeNode button(String text) {
        return FakeNode.node("android.widget.Button").text(text);
    }

    private static boolean dangerous(String pkg, boolean admin, FakeNode... content) {
        return new SettingsGuard(NAME, MARKER).dangerous(pkg, FakeNode.window(content), admin);
    }

    private static void guard() {
        check(dangerous(SETTINGS, true, label(NAME), button("Désinstaller"), button("Forcer l\u2019arrêt")),
                "infos de l'appli");
        check(dangerous(SETTINGS, true, label(NAME), button("Forcer l'arrêt")), "arrêt forcé");
        check(dangerous(SETTINGS, true, label(NAME), button("Effacer les données")), "stockage");
        check(!dangerous(SETTINGS, true, label("Instagram"), button("Désinstaller")), "infos d'une autre appli");
        check(!dangerous(SETTINGS, true, label("Wi-Fi"), label("Bluetooth"), label("Affichage")), "réglages généraux");
        check(!dangerous(SETTINGS, true, label(NAME), label("YouTube"), label("Chrome")), "liste des applis");
        check(!dangerous(SETTINGS, true, label(NAME), label("Désactivé")), "liste d'accessibilité");
        check(dangerous(SETTINGS, true, label(NAME), label(NAME + " " + MARKER + ".")), "page du service");
        check(dangerous("com.samsung.accessibility", true, label(NAME),
                FakeNode.node("android.widget.Switch").checkbox()), "interrupteur du service");
        check(dangerous(SETTINGS, true, label(NAME), label(MARKER), button("Désactiver cette appli")),
                "page administrateur");
        check(!dangerous(SETTINGS, false, label(NAME), label(MARKER),
                button("Activer cette application d'administration")), "écran d'activation de l'administrateur");
        check(dangerous(SETTINGS, false, label(NAME), label(MARKER), button("Désactiver")),
                "désactivation même sans administrateur");
        check(dangerous(INSTALLER, true, label(NAME), label("Voulez-vous désinstaller cette application ?")),
                "désinstallation");
        check(!dangerous(INSTALLER, true, label(NAME), label("Voulez-vous mettre à jour cette application ?"),
                button("Mettre à jour"), button("Annuler")), "mise à jour toujours possible");
        check(!dangerous(INSTALLER, true, label("Autre appli"), label("Désinstaller ?")), "autre désinstallation");
        check(!dangerous(SETTINGS, true, label(NAME), button("Autoriser"), button("Refuser")),
                "demande de batterie");
        check(!dangerous(SETTINGS, true, label(NAME), label("Toutes les notifications de " + NAME),
                FakeNode.node("android.widget.Switch").checkbox()), "réglage des notifications");
        check(!dangerous("com.sec.android.app.myfiles", true, label(NAME), button("Désinstaller")),
                "autre appli que les réglages");
        check(!new SettingsGuard(NAME, MARKER).dangerous(SETTINGS, null, true), "fenêtre absente");

        // Écrans récents (Compose) : les textes sont dans des éléments profonds, sans identifiant.
        check(dangerous(SETTINGS, true, FakeNode.node("android.view.View", FakeNode.node("android.view.View",
                label(NAME)), FakeNode.node("android.view.View", label("Uninstall")),
                FakeNode.node("android.view.View", label("Force stop")))), "infos de l'appli (Compose)");
        check(dangerous(SETTINGS, true, label(NAME), label(MARKER).hidden(), button("Désactiver cette appli d'administration")),
                "page administrateur à description cachée");
        check(dangerous(SETTINGS, true, label(NAME), button("Deactivate this device admin app")),
                "page administrateur en anglais");
        check(dangerous(SETTINGS, true, label(NAME).id("com.android.settings:id/admin_name"),
                button("Desactivar y desinstalar")), "page administrateur dans une autre langue");
        check(!dangerous(SETTINGS, false, label(NAME).id("com.android.settings:id/admin_name"),
                button("Activar")), "autre langue : l'écran d'activation reste ouvert");
        check(!dangerous(SETTINGS, true, label("Find Hub").id("com.android.settings:id/admin_name"),
                button("Desactivar")), "autre langue : administrateur d'une autre appli");
        check(!dangerous(SETTINGS, true, label(NAME).id("com.android.settings:id/admin_name"),
                button("Activate this device admin app"), button("Uninstall app")), "juste après l'activation (anglais)");
        check(!dangerous(SETTINGS, true, label(NAME).id("com.android.settings:id/admin_name"),
                button("Activer cette application d'administration"), button("Désinstaller l'application")),
                "juste après l'activation (français)");
        check(!dangerous(SETTINGS, true, label(NAME), label("Désactiver les notifications")),
                "simple texte commençant par désactiver");
        check(dangerous(SETTINGS, true, label(NAME + " " + MARKER + ". Désactiver maintenant serait tricher."),
                button("OK"), button("Annuler")), "avertissement de désactivation");
        FakeNode remove = button("Désinstaller").at(0, 1600, 1080, 1700);
        FakeNode activationScreen = FakeNode.window(label(NAME), label("Sert uniquement à empêcher"),
                button("Activer"), button("Annuler"), remove);
        SettingsGuard g = new SettingsGuard(NAME, MARKER);
        check(!g.dangerous(SETTINGS, activationScreen, false), "activation façon Samsung : reste ouverte");
        check(g.hazards(SETTINGS, activationScreen, false).equals(List.of(remove)), "son bouton Désinstaller est couvert");
        check(g.hazards(SETTINGS, FakeNode.window(label(NAME), button("Uninstall app"), button("Activate this device admin app")),
                false).size() == 1, "bouton « Uninstall app »");
        check(g.hazards(SETTINGS, activationScreen, true).isEmpty(), "administrateur actif : autre règle");
        check(g.dangerous(SETTINGS, activationScreen, true), "administrateur actif : la page se ferme");
        check(g.hazards(SETTINGS, FakeNode.window(label("Autre"), button("Activer"), button("Désinstaller")), false)
                .isEmpty(), "activation d'une autre appli : rien");
        check(dangerous(SETTINGS, false, label(NAME), button("Activer"), button("Forcer l'arrêt")),
                "page avec arrêt forcé : jamais prise pour une activation");

        check(g.alarming(INSTALLER, List.of("Bloqueur vertical", "Do you want to uninstall this app?", "OK")),
                "annonce d'une désinstallation");
        check(!g.alarming(INSTALLER, List.of("Bloqueur vertical", "Do you want to update this app?", "Update")),
                "annonce d'une mise à jour : libre");
        check(!g.alarming(INSTALLER, List.of("Autre appli", "Désinstaller ?")), "autre désinstallation");
        check(g.alarming(SETTINGS, List.of("Bloqueur vertical")), "page à notre nom");
        check(!g.alarming(SETTINGS, List.of("Accessibility")) && !g.alarming(SETTINGS, List.of()), "autre page");
        check(!g.alarming("com.whatsapp", List.of("Bloqueur vertical")), "autre appli");

        // Choix du raccourci d'accessibilité : fenêtre du système « android ».
        check(dangerous("android", true, label("Accessibility features"), label(NAME),
                FakeNode.node("android.widget.Switch").checkbox()), "liste du raccourci d'accessibilité");
        check(!dangerous("android", true, label(NAME + " keeps stopping"), button("Close app")),
                "message d'erreur du système");
        check(!dangerous("android", true, label("Autre appli"), button("Disable")), "autre fenêtre du système");
        check(g.alarming("android", List.of("Bloqueur vertical")), "annonce du choix du raccourci");

        FakeNode ours = FakeNode.node("android.view.ViewGroup", label(NAME),
                FakeNode.node("android.widget.Switch").checkbox()).at(0, 500, 1080, 700);
        FakeNode other = FakeNode.node("android.view.ViewGroup", label("Grossissement"),
                FakeNode.node("android.widget.Switch").checkbox()).at(0, 800, 1080, 1000);
        FakeNode plain = FakeNode.node("android.view.ViewGroup", label(NAME)).at(0, 500, 1080, 700);
        check(dangerous(SETTINGS, true, label("Raccourci d'accessibilité"), ours), "choix du raccourci");
        check(!dangerous(SETTINGS, true, label("Raccourci d'accessibilité"), plain, other),
                "liste d'accessibilité avec d'autres interrupteurs");

        // Liste où notre ligne porte un interrupteur : la ligne seule est couverte.
        FakeNode list = FakeNode.window(label("Device admin apps"), ours, other);
        check(!g.dangerous(SETTINGS, list, true), "la liste reste ouverte");
        check(g.hazards(SETTINGS, list, true).equals(List.of(ours)), "seule notre ligne est couverte");
        check(g.hazards(SETTINGS, FakeNode.window(plain, other), true).isEmpty(), "pas d'interrupteur à notre nom");
        check(g.hazards(SETTINGS, FakeNode.window(label("App notifications"), ours), true).isEmpty(),
                "liste des notifications");
        check(g.hazards(SETTINGS, FakeNode.window(label("Flash notification"), ours), true).size() == 1,
                "la notification flash de l'accessibilité ne découvre pas notre ligne");
        check(g.hazards(SETTINGS, FakeNode.window(FakeNode.node("android.view.View").at(0, 500, 1080, 700)
                .text(NAME).checkbox()), true).size() == 1, "ligne d'un seul bloc (Compose)");

        check(!dangerous("com.samsung.accessibility", true, label("Voir aussi " + NAME),
                FakeNode.node("android.widget.Switch").checkbox()), "page qui nous cite seulement");
        check(g.alarming(SETTINGS, List.of("Stop Bloqueur vertical?", "Cancel", "Stop")), "confirmation d'arrêt");
        check(!g.alarming(SETTINGS, List.of("Stop Instagram?", "Stop")), "arrêt d'une autre appli");

        String permissions = "com.google.android.permissioncontroller";
        check(dangerous(permissions, true, label(NAME), button("Remove access")), "rappel de confidentialité");
        check(!dangerous(permissions, true, label(NAME), button("Autoriser"), button("Ne pas autoriser")),
                "demande de notifications");
        check(!dangerous(permissions, true, label("Autre appli"), button("Supprimer l'accès")), "autre appli");
    }
}
