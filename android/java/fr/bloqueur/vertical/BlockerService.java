package fr.bloqueur.vertical;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.SparseArray;
import android.util.SparseLongArray;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import fr.bloqueur.vertical.core.Appearance;
import fr.bloqueur.vertical.core.Apps;
import fr.bloqueur.vertical.core.Detector;
import fr.bloqueur.vertical.core.Node;
import fr.bloqueur.vertical.core.Regions;
import fr.bloqueur.vertical.core.SettingsGuard;
import fr.bloqueur.vertical.core.State;

/**
 * Lit l'écran des applications surveillées, pose l'écran noir et ferme les pages qui désactiveraient l'appli.
 * Toute erreur est attrapée et retire l'écran noir : le téléphone reste toujours utilisable.
 */
public class BlockerService extends AccessibilityService {
    private static final long HOUR = 3600_000L;
    private static final Rect WHOLE_SCREEN = new Rect(0, 0, 100_000, 100_000);

    private static BlockerService running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Detector detector = new Detector();
    private final Appearance appearance = new Appearance();
    private Engine engine;
    private SettingsGuard guard;
    /** Écrans noirs sur les vidéos, un par écran (téléphone, DeX ou écran externe). */
    private final SparseArray<Overlay> overlays = new SparseArray<>();
    /** Rideaux posés sur une page des réglages pendant qu'on la ferme : plus rien n'y est touchable. */
    private final SparseArray<Overlay> shields = new SparseArray<>();
    /** Jusqu'à quand le rideau de chaque écran doit rester. */
    private final SparseLongArray shieldUntil = new SparseLongArray();
    private int guardAttempts;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private boolean scanPosted, guardPosted, finishing;
    private long scanAt, followUntil, movingUntil, lastGuardSeen, lastGuardAction, lastGuardToast;
    private AudioManager.OnModeChangedListener callListener;
    private ConnectivityManager.NetworkCallback network;
    private Set<String> settingsPackages;
    /** Applis couvertes depuis l'allumage de l'écran : leur fenêtre peut n'être que cachée un moment. */
    private final Set<String> covered = new java.util.HashSet<>();

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                hide();
                hideShields();
                covered.clear();
            } else {
                followUntil = SystemClock.uptimeMillis() + 3000;
                schedule(600);
                // Une page des réglages a pu rester ouverte sous l'écran de verrouillage.
                checkSettings();
            }
        }
    };

    private final Runnable scanTask = () -> {
        scanPosted = false;
        scan();
    };

    private final Runnable guardTask = () -> {
        guardPosted = false;
        checkSettings();
    };

    /** Vérification régulière des dates, même sans rien à bloquer. */
    private final Runnable hourly = new Runnable() {
        @Override
        public void run() {
            try {
                engine.refreshTime(6 * HOUR, null);
                checkPhase();
                Notifier.update(BlockerService.this, true);
            } catch (Throwable t) {
                Log.e(Engine.TAG, "vérification", t);
            }
            handler.postDelayed(this, HOUR);
        }
    };

    /** Appelé aux réveils programmés (minuit du 1er janvier, du 1er juin, chaque heure). */
    static void check() {
        BlockerService service = running;
        if (service != null) service.checkPhase();
    }

    /**
     * Appelé quand Android demande confirmation pour désactiver l'administrateur, avant que la boîte de
     * dialogue ne s'affiche : rendre l'écran intouchable, puis « retour » deux fois (la boîte, puis la page, qui
     * resterait sinon ouverte en arrière-plan) et revenir à l'accueil.
     */
    static void leave() {
        BlockerService service = running;
        if (service == null) return;
        try {
            SparseArray<List<Rect>> everywhere = new SparseArray<>();
            for (Display d : service.getSystemService(DisplayManager.class).getDisplays()) {
                everywhere.put(d.getDisplayId(), Collections.singletonList(WHOLE_SCREEN));
            }
            service.cover(everywhere, 1300);
            service.handler.postDelayed(() -> service.performGlobalAction(GLOBAL_ACTION_BACK), 150);
            service.handler.postDelayed(() -> service.performGlobalAction(GLOBAL_ACTION_BACK), 550);
            service.handler.postDelayed(() -> service.performGlobalAction(GLOBAL_ACTION_HOME), 950);
        } catch (RuntimeException e) {
            Log.e(Engine.TAG, "retour à l'accueil", e);
        }
    }

    private boolean ringing() {
        return audio.getMode() == AudioManager.MODE_RINGTONE;
    }

    /** Les écrans noirs de cet écran, créés au premier besoin ; null s'il n'est pas utilisable. */
    private Overlay on(SparseArray<Overlay> map, int display) {
        Overlay o = map.get(display);
        if (o == null) {
            try {
                Display d = getSystemService(DisplayManager.class).getDisplay(display);
                if (d == null) return null;
                o = new Overlay(this, d);
                map.put(display, o);
            } catch (RuntimeException e) {
                Log.e(Engine.TAG, "écran " + display, e);
                return null;
            }
        }
        return o;
    }

    /** Rend ces zones des réglages intouchables pendant {@code duration} millisecondes au moins. */
    private void cover(SparseArray<List<Rect>> pages, long duration) {
        // Rien ne doit jamais gêner la réponse à un appel qui sonne.
        if (ringing()) {
            hideShields();
            return;
        }
        for (int i = 0; i < pages.size(); i++) {
            int display = pages.keyAt(i);
            shieldUntil.put(display, Math.max(shieldUntil.get(display), SystemClock.uptimeMillis() + duration));
            Overlay shield = on(shields, display);
            if (shield != null) shield.show(pages.valueAt(i));
        }
        handler.postDelayed(this::uncover, duration + 50);
    }

    private static SparseArray<List<Rect>> whole(int display) {
        SparseArray<List<Rect>> pages = new SparseArray<>();
        pages.put(display, Collections.singletonList(WHOLE_SCREEN));
        return pages;
    }

    /** Retire les rideaux dont le temps est passé. */
    private void uncover() {
        long now = SystemClock.uptimeMillis();
        for (int i = 0; i < shields.size(); i++) {
            if (now >= shieldUntil.get(shields.keyAt(i))) shields.valueAt(i).hide();
        }
    }

    private void hideShields() {
        for (int i = 0; i < shields.size(); i++) shields.valueAt(i).hide();
    }

    private void checkPhase() {
        try {
            State.Mode mode = engine.mode();
            if (mode == State.Mode.EXPIRED) {
                finishForever();
                return;
            }
            engine.finishSetupIfReady();
            Notifier.update(this);
            // Le verrou commence et il manque une autorisation : ouvrir l'écran d'activation, une fois. Une simple
            // supposition hors ligne ne doit pas consommer cette fois-là.
            if (engine.startConfirmed() && engine.state.promptAtLock(mode, engine.step() == State.Step.DONE)) {
                openApp();
            }
            if (mode == State.Mode.LOCKED) {
                // Une page restée ouverte ou une vidéo en cours au moment du verrou.
                checkSettings();
                scan();
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        try {
            engine = Engine.get(this);
            finishing = false;
            audio = getSystemService(AudioManager.class);
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setOnAudioFocusChangeListener(change -> {
                    })
                    .build();
            guard = new SettingsGuard(getString(R.string.app_name), getString(R.string.guard_marker));

            settingsPackages = findSettingsPackages();
            Set<String> watched = Apps.watched();
            watched.addAll(settingsPackages);
            AccessibilityServiceInfo info = getServiceInfo();
            info.packageNames = watched.toArray(new String[0]);
            setServiceInfo(info);

            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            registerReceiver(screen, filter);
            // Pendant la sonnerie d'un appel, rien ne doit cacher la proposition de décrocher.
            callListener = mode -> {
                if (mode == AudioManager.MODE_RINGTONE) {
                    hide();
                    hideShields();
                } else {
                    followUntil = SystemClock.uptimeMillis() + 3000;
                    schedule(300);
                }
            };
            audio.addOnModeChangedListener(getMainExecutor(), callListener);
            network = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network n) {
                    // Le réseau revient : revoir la date tout de suite (une supposition hors ligne peut tomber).
                    handler.postDelayed(() -> engine.refreshTime(HOUR, BlockerService::check), 2000);
                }
            };
            getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(network);
            running = this;
            engine.releaseAdminIfNeeded();
            engine.stats.start(engine.today());
            engine.finishSetupIfReady();
            engine.scheduleCheck();
            // Une fois le réglage enregistré : mettre la notification à jour.
            handler.postDelayed(() -> Notifier.update(this), 1500);
            resumeSetup();
            handler.post(hourly);
        } catch (Throwable t) {
            Log.e(Engine.TAG, "démarrage du service", t);
        }
    }

    /** Service activé pendant la mise en route : revenir à l'appli pour enchaîner sur la suite. */
    private void resumeSetup() {
        if (engine.mode() != State.Mode.EXPIRED && engine.state.introAccepted() && !engine.state.setupDone()) {
            openApp();
        }
    }

    private void openApp() {
        try {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (RuntimeException e) {
            Log.e(Engine.TAG, "ouverture de l'appli", e);
        }
    }

    /** Les fabricants répartissent les réglages entre plusieurs applis : demander au téléphone lesquelles. */
    private Set<String> findSettingsPackages() {
        Set<String> found = new java.util.HashSet<>(Apps.SETTINGS);
        Uri self = Uri.fromParts("package", getPackageName(), null);
        for (Intent i : new Intent[]{new Intent(Settings.ACTION_SETTINGS),
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, self)}) {
            ResolveInfo r = getPackageManager().resolveActivity(i, 0);
            if (r != null && r.activityInfo != null && !"android".equals(r.activityInfo.packageName)) {
                found.add(r.activityInfo.packageName);
            }
        }
        Apps.SETTINGS.addAll(found);
        return found;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (engine == null || event == null || event.getPackageName() == null) return;
            String pkg = event.getPackageName().toString();
            if (Apps.guarded(pkg)) {
                // Sans attendre à l'ouverture d'une page : il faut être plus rapide que le doigt.
                if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    reactAtOnce(pkg, event);
                    checkSettings();
                }
                if (!guardPosted) {
                    guardPosted = true;
                    handler.postDelayed(guardTask, 150);
                }
            }
            if (Apps.blockable(pkg) || videoShown()) {
                followUntil = SystemClock.uptimeMillis() + 3000;
                schedule(event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ? 50 : 250);
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Verrou en cours : rendre la page intouchable dès l'annonce de son ouverture. */
    private void reactAtOnce(String pkg, AccessibilityEvent event) {
        if (engine.mode() != State.Mode.LOCKED || !engine.state.introAccepted()
                || !guard.alarming(pkg, event.getText())) {
            return;
        }
        int display = Display.DEFAULT_DISPLAY;
        if (Build.VERSION.SDK_INT >= 33 && event.getDisplayId() >= 0) display = event.getDisplayId();
        if (Apps.INSTALLERS.contains(pkg)) {
            close(whole(display), true);
        } else {
            // Le temps de lire la page : elle sera fermée, ou découverte si elle est sans danger.
            cover(whole(display), 900);
        }
    }

    /** Prochain balayage dans ce délai au plus ; une demande plus pressée avance celui qui est prévu. */
    private void schedule(long delay) {
        long at = SystemClock.uptimeMillis() + delay;
        if (scanPosted && scanAt <= at) return;
        if (scanPosted) handler.removeCallbacks(scanTask);
        scanPosted = true;
        scanAt = at;
        handler.postDelayed(scanTask, delay);
    }

    private void scan() {
        try {
            State.Mode mode = engine.mode();
            if (mode == State.Mode.EXPIRED) {
                finishForever();
                return;
            }
            if (!engine.state.blocking(mode) || ringing()) {
                hide();
                return;
            }
            boolean wasShown = videoShown(), active = false;
            Set<String> listed = new java.util.HashSet<>(), hit = new java.util.HashSet<>();
            SparseArray<List<AccessibilityWindowInfo>> screens = getWindowsOnAllDisplays();
            for (int i = 0; i < screens.size(); i++) {
                int display = screens.keyAt(i);
                List<AccessibilityWindowInfo> windows = screens.valueAt(i);
                Overlay overlay = on(overlays, display);
                if (overlay == null) continue;
                List<Rect> covers = new ArrayList<>(), floating = new ArrayList<>();
                Rect screen = overlay.screen();
                if (lit(display)) {
                    for (AccessibilityWindowInfo w : windows) {
                        if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                        AccessibilityNodeInfo root = w.getRoot();
                        if (root == null || root.getPackageName() == null) continue;
                        String pkg = root.getPackageName().toString();
                        if (!Apps.blockable(pkg)) continue;
                        listed.add(pkg);
                        Rect bounds = new Rect();
                        w.getBoundsInScreen(bounds);
                        Detector.Cover c = detector.detect(pkg, w.getId(), new AndroidNode(root, bounds));
                        if (c == null || c.bottom <= c.top) continue;
                        Log.d(Engine.TAG, "bloqué : " + pkg + " (" + c.why + ")");
                        hit.add(pkg);
                        active |= w.isFocused();
                        boolean small = Regions.floating(w.isInPictureInPictureMode(), bounds.width(), bounds.height(),
                                screen.width(), screen.height());
                        (small ? floating : covers).addAll(remaining(new Rect(c.left, c.top, c.right, c.bottom),
                                above(windows, w, pkg, screen, false, small)));
                    }
                }
                if (overlay.show(covers, floating)) movingUntil = SystemClock.uptimeMillis() + 1500;
            }
            // Écran externe débranché : retirer ce qui lui était destiné.
            for (int i = overlays.size() - 1; i >= 0; i--) {
                if (screens.indexOfKey(overlays.keyAt(i)) < 0) {
                    overlays.valueAt(i).hide();
                    overlays.removeAt(i);
                }
            }
            silence(wasShown, active);
            if (appearance.update(videoShown(), SystemClock.elapsedRealtime())) {
                engine.stats.record(engine.today());
            }
            // Une fenêtre cachée par un panneau sort de la liste, puis revient sans forcément le signaler.
            covered.removeAll(listed);
            boolean missing = !covered.isEmpty();
            covered.addAll(hit);
            // Tant qu'un écran noir est posé, le retirer dès qu'on quitte le format, même sans événement.
            if (videoShown()) {
                followUntil = SystemClock.uptimeMillis() + 3000;
                // Petite fenêtre qu'on déplace : la suivre de près, sinon l'image dépasse du noir.
                schedule(SystemClock.uptimeMillis() < movingUntil ? 30 : 350);
            } else if (SystemClock.uptimeMillis() < followUntil) {
                schedule(700);
            } else if (missing || !hit.isEmpty()) {
                // Une appli couverte n'est plus visible, ou est entièrement cachée par ce qui est posé dessus.
                schedule(2000);
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    /** Cet écran est-il allumé ? (Un écran externe peut l'être quand celui du téléphone est éteint.) */
    private boolean lit(int display) {
        if (display == Display.DEFAULT_DISPLAY) return getSystemService(PowerManager.class).isInteractive();
        Display d = getSystemService(DisplayManager.class).getDisplay(display);
        return d != null && d.getState() != Display.STATE_OFF;
    }

    /**
     * Les fenêtres posées au-dessus d'une fenêtre à couvrir (appel, fenêtre flottante, clavier, bandeau du
     * système) : elles ne doivent pas l'être.
     *
     * @param settings vrai pour le rideau des réglages : une page des réglages ou d'installation encore
     *                 illisible ne doit pas y ouvrir de trou
     * @param floating vrai pour une image dans l'image ou une vue flottante
     */
    private List<int[]> above(List<AccessibilityWindowInfo> windows, AccessibilityWindowInfo blocked, String pkg,
                              Rect screen, boolean settings, boolean floating) {
        List<int[]> holes = new ArrayList<>();
        Rect under = new Rect();
        blocked.getBoundsInScreen(under);
        for (AccessibilityWindowInfo w : windows) {
            int type = w.getType();
            // La poignée de l'écran partagé reste visible sous la zone couverte : pas de trou pour elle.
            if (w.getLayer() <= blocked.getLayer() || type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    || type == AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER) {
                continue;
            }
            Rect r = new Rect();
            w.getBoundsInScreen(r);
            AccessibilityNodeInfo root = w.getRoot();
            String other = root == null || root.getPackageName() == null ? null : root.getPackageName().toString();
            if (pkg.equals(other)) continue;
            if (settings && type == AccessibilityWindowInfo.TYPE_APPLICATION
                    && (other == null || (Apps.guarded(other) && !Apps.SYSTEM.contains(other)))) {
                continue;
            }
            if (!Regions.keepsHole(type == AccessibilityWindowInfo.TYPE_APPLICATION
                            || type == AccessibilityWindowInfo.TYPE_INPUT_METHOD, w.isInPictureInPictureMode(),
                    new int[]{r.left, r.top, r.right, r.bottom},
                    new int[]{under.left, under.top, under.right, under.bottom}, floating, screen.width(),
                    screen.height())) {
                continue;
            }
            holes.add(new int[]{r.left, r.top, r.right, r.bottom});
        }
        return holes;
    }

    private static List<Rect> remaining(Rect base, List<int[]> holes) {
        List<Rect> parts = new ArrayList<>();
        for (int[] r : Regions.subtract(new int[]{base.left, base.top, base.right, base.bottom}, holes)) {
            parts.add(new Rect(r[0], r[1], r[2], r[3]));
        }
        return parts;
    }

    private static List<Rect> listFor(SparseArray<List<Rect>> map, int display) {
        List<Rect> list = map.get(display);
        if (list == null) map.put(display, list = new ArrayList<>());
        return list;
    }

    private void checkSettings() {
        try {
            State.Mode mode = engine.mode();
            if (mode == State.Mode.EXPIRED) {
                finishForever();
                return;
            }
            // Avant le 1er janvier, rien ne résiste ; pendant l'essai, on signale seulement ce qui sera fermé.
            boolean locked = mode == State.Mode.LOCKED;
            if (!engine.state.introAccepted() || (!locked && !engine.state.trialOn())) return;
            SparseArray<List<Rect>> dangerous = new SparseArray<>(), buttons = new SparseArray<>();
            boolean focused = false;
            SparseArray<List<AccessibilityWindowInfo>> screens = getWindowsOnAllDisplays();
            for (int i = 0; i < screens.size(); i++) {
                int display = screens.keyAt(i);
                List<AccessibilityWindowInfo> windows = screens.valueAt(i);
                Overlay shield = on(shields, display);
                if (shield == null) continue;
                for (AccessibilityWindowInfo w : windows) {
                    AccessibilityNodeInfo root = rootOf(w);
                    if (root == null || root.getPackageName() == null) continue;
                    String pkg = root.getPackageName().toString();
                    if (!Apps.guarded(pkg)) continue;
                    Rect bounds = new Rect();
                    w.getBoundsInScreen(bounds);
                    AndroidNode page = new AndroidNode(root, bounds);
                    boolean admin = engine.adminActive();
                    if (guard.dangerous(pkg, page, admin)) {
                        listFor(dangerous, display).addAll(
                                remaining(bounds, above(windows, w, pkg, shield.screen(), true, false)));
                        focused |= w.isFocused();
                    } else {
                        for (Node n : guard.hazards(pkg, page, admin)) {
                            listFor(buttons, display).add(new Rect(n.left(), n.top(), n.right(), n.bottom()));
                        }
                    }
                }
            }
            if (!locked) {
                // Essai : dire seulement ce que le verrou fermera ou couvrira.
                if (dangerous.size() > 0) {
                    warn(R.string.guard_preview);
                } else if (buttons.size() > 0 && engine.adminActive()) {
                    warn(R.string.guard_preview_part);
                }
                uncover();
            } else if (dangerous.size() > 0) {
                for (int i = 0; i < buttons.size(); i++) {
                    listFor(dangerous, buttons.keyAt(i)).addAll(buttons.valueAt(i));
                }
                close(dangerous, focused);
            } else if (buttons.size() > 0) {
                // La page reste, seuls ces éléments sont couverts : surveiller jusqu'à ce qu'elle parte.
                cover(buttons, 700);
                if (!guardPosted) {
                    guardPosted = true;
                    handler.postDelayed(guardTask, 500);
                }
            } else {
                uncover();
            }
        } catch (Throwable t) {
            Log.e(Engine.TAG, "réglages", t);
            hideShields();
        }
    }

    /** La page entière d'un coup quand Android le permet : il faut lire plus vite que le doigt. */
    private static AccessibilityNodeInfo rootOf(AccessibilityWindowInfo w) {
        return Build.VERSION.SDK_INT >= 33
                ? w.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_BREADTH_FIRST) : w.getRoot();
    }

    /**
     * Couvre la page, puis « retour » (écran d'accueil si c'est une autre fenêtre qu'on touche, pour ne pas
     * agir dans l'autre appli), puis accueil. Si elle est toujours là (fenêtre flottante), elle
     * reste couverte, elle seule ; « accueil » n'est redemandé que de temps en temps, et seulement si c'est
     * elle qu'on touche, pour ne gêner ni un appel ni une autre appli.
     */
    private void close(SparseArray<List<Rect>> pages, boolean focused) {
        long now = SystemClock.uptimeMillis();
        if (now - lastGuardSeen > 8000) guardAttempts = 0;
        lastGuardSeen = now;
        cover(pages, 900);
        boolean again = guardAttempts >= 2;
        if (now - lastGuardAction >= (again ? 3000 : 500) && (!again || focused)) {
            performGlobalAction(guardAttempts == 0 && focused ? GLOBAL_ACTION_BACK : GLOBAL_ACTION_HOME);
            guardAttempts++;
            lastGuardAction = now;
            warn(R.string.guard_closed);
        }
        handler.removeCallbacks(guardTask);
        guardPosted = true;
        handler.postDelayed(guardTask, 600);
    }

    private void warn(int message) {
        long now = SystemClock.uptimeMillis();
        if (now - lastGuardToast <= 4000) return;
        lastGuardToast = now;
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private boolean videoShown() {
        for (int i = 0; i < overlays.size(); i++) {
            if (overlays.valueAt(i).shown()) return true;
        }
        return false;
    }

    private void hide() {
        boolean wasShown = videoShown();
        for (int i = 0; i < overlays.size(); i++) overlays.valueAt(i).hide();
        if (wasShown) audio.abandonAudioFocusRequest(focus);
        appearance.update(false, SystemClock.elapsedRealtime());
    }

    /** Met en pause la vidéo cachée (le son ne doit pas continuer derrière l'écran noir). */
    private void silence(boolean wasShown, boolean active) {
        if (!videoShown()) {
            if (wasShown) audio.abandonAudioFocusRequest(focus);
        } else if (audio.getMode() == AudioManager.MODE_NORMAL
                && (!wasShown || (active && audio.isMusicActive()))) {
            // En écran partagé, ne pas couper sans cesse la vidéo de l'autre moitié.
            audio.abandonAudioFocusRequest(focus);
            audio.requestAudioFocus(focus);
        }
    }

    /** La date de fin est passée : tout s'arrête et plus rien ne retient la désinstallation. */
    private void finishForever() {
        hide();
        hideShields();
        // Une seule fois : les événements suivants ne doivent pas repousser l'extinction.
        if (finishing) return;
        finishing = true;
        handler.removeCallbacksAndMessages(null);
        engine.releaseAdminIfNeeded();
        Notifier.update(this);
        // Laisser au système le temps de retirer l'administrateur avant de s'éteindre.
        handler.postDelayed(this::disableSelf, 1500);
    }

    private void fail(Throwable t) {
        Log.e(Engine.TAG, "erreur", t);
        hide();
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        release();
        // Le service vient d'être coupé : le signaler une fois le réglage enregistré.
        Context app = getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(() -> Notifier.update(app), 1500);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        release();
        super.onDestroy();
    }

    private void release() {
        try {
            if (running == this) running = null;
            handler.removeCallbacksAndMessages(null);
            scanPosted = false;
            guardPosted = false;
            hide();
            hideShields();
            if (network != null) {
                getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
                network = null;
            }
            if (callListener != null) {
                audio.removeOnModeChangedListener(callListener);
                callListener = null;
                unregisterReceiver(screen);
            }
        } catch (Throwable t) {
            Log.e(Engine.TAG, "arrêt", t);
        }
    }
}
