package fr.bloqueur.vertical;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import fr.bloqueur.vertical.core.State;
import fr.bloqueur.vertical.core.TimeKeeper;

/**
 * L'unique écran : la mise en route (explication puis une autorisation après l'autre), le suivi (avec, avant
 * le 1er janvier, un bandeau pour essayer, arrêter ou désinstaller), et « Terminé » à partir du 1er juin.
 */
public class MainActivity extends Activity {
    private static final int REQUEST_ADMIN = 1, REQUEST_NOTIFICATIONS = 2;
    private static final int[] THEME_VIEWS = {R.id.theme_auto, R.id.theme_light, R.id.theme_dark};
    private static final int[] THEME_MODES = {UiModeManager.MODE_NIGHT_AUTO, UiModeManager.MODE_NIGHT_NO,
            UiModeManager.MODE_NIGHT_YES};
    /** Les autorisations, dans l'ordre d'affichage : ligne, état, nom. */
    private static final int[][] ROWS = {
            {R.id.row_service, R.id.state_service, R.string.service_name},
            {R.id.row_admin, R.id.state_admin, R.string.admin_name},
            {R.id.row_battery, R.id.state_battery, R.string.battery_name},
            {R.id.row_notifications, R.id.state_notifications, R.string.notifications_name}};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Engine engine;
    private int layout;
    private boolean resumed;
    /** Étapes dont la demande du système a déjà été ouverte d'elle-même (un bit par étape). */
    private int asked;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        engine = Engine.get(this);
        if (saved != null) asked = saved.getInt("asked");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("asked", asked);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        engine.releaseAdminIfNeeded();
        engine.finishSetupIfReady();
        engine.scheduleCheck();
        engine.refreshTime(60_000L, this::refresh);
        Notifier.update(this);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        super.onPause();
    }

    private void refresh() {
        if (isDestroyed() || isFinishing()) return;
        State.Mode mode = engine.mode();
        if (mode == State.Mode.EXPIRED) {
            engine.releaseAdminIfNeeded();
            if (show(R.layout.done)) {
                findViewById(R.id.uninstall_button).setOnClickListener(v -> uninstall());
                bindTheme();
                Notifier.update(this);
            }
            return;
        }
        boolean done = engine.state.setupDone();
        engine.finishSetupIfReady();
        if (engine.state.setupDone()) {
            if (!done) Notifier.update(this);
            showStatus(mode);
        } else {
            showSetup(engine.step(), mode);
        }
    }

    /** @return vrai si l'écran vient de changer */
    private boolean show(int wanted) {
        if (layout == wanted) return false;
        layout = wanted;
        setContentView(wanted);
        return true;
    }

    // ------------------------------------------------------------------ mise en route

    private void showSetup(State.Step step, State.Mode mode) {
        if (step == State.Step.DONE) return;
        show(R.layout.setup);
        boolean locked = mode == State.Mode.LOCKED;
        int number = 0, title, body, button = R.string.activate;
        Runnable action;
        switch (step) {
            case INTRO:
                title = R.string.intro_title;
                body = locked ? R.string.intro_body_locked : R.string.intro_body;
                button = R.string.continue_button;
                action = () -> {
                    engine.state.acceptIntro();
                    refresh();
                };
                break;
            case NOTIFICATIONS:
                number = 1;
                title = R.string.notifications_name;
                body = R.string.notifications_why;
                action = this::askNotifications;
                break;
            case BATTERY:
                number = 2;
                title = R.string.battery_name;
                body = R.string.battery_why;
                action = this::askBattery;
                break;
            case SERVICE:
                number = 3;
                title = R.string.service_name;
                body = R.string.service_why;
                action = this::openAccessibility;
                break;
            case ADMIN:
                number = 4;
                title = R.string.admin_name;
                body = locked ? R.string.admin_why_locked : R.string.admin_why;
                action = this::askAdmin;
                break;
            default:
                title = R.string.time_name;
                body = R.string.time_why;
                button = R.string.retry;
                action = () -> engine.refreshTime(0, this::refresh);
        }
        TextView count = findViewById(R.id.step_number);
        count.setVisibility(number > 0 ? View.VISIBLE : View.INVISIBLE);
        text(R.id.step_number, getString(R.string.step, number));
        text(R.id.step_title, getString(title));
        text(R.id.step_body, getString(body));
        Button primary = findViewById(R.id.step_primary);
        text(R.id.step_primary, getString(button));
        primary.setOnClickListener(v -> action.run());
        set(R.id.step_secondary, step == State.Step.SERVICE);
        findViewById(R.id.step_secondary).setOnClickListener(v -> open(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri())));
        set(R.id.step_uninstall, !locked);
        findViewById(R.id.step_uninstall).setOnClickListener(v -> uninstall());

        // Enchaîner : les demandes du système s'ouvrent d'elles-mêmes, une fois ; ensuite, le bouton.
        int bit = 1 << step.ordinal();
        boolean popup = step == State.Step.NOTIFICATIONS || step == State.Step.BATTERY
                || step == State.Step.ADMIN;
        if (popup && resumed && (asked & bit) == 0) {
            asked |= bit;
            action.run();
        }
    }

    // ------------------------------------------------------------------ suivi

    private void showStatus(State.Mode mode) {
        if (show(R.layout.main)) {
            bindTheme();
            findViewById(R.id.banner_uninstall).setOnClickListener(v -> uninstall());
            findViewById(R.id.banner_toggle).setOnClickListener(v -> {
                engine.state.setTrial(!engine.state.trialOn());
                Notifier.update(this);
                refresh();
            });
        }
        boolean before = mode == State.Mode.BEFORE;

        set(R.id.banner, before);
        if (before) showBanner();

        int days = (int) engine.daysLeft();
        text(R.id.days, String.valueOf(days));
        text(R.id.days_label, getResources().getQuantityString(R.plurals.days_left, days));

        float progress = State.progress(engine.now());
        ((ProgressBar) findViewById(R.id.progress)).setProgress(Math.round(progress * 1000));
        text(R.id.progress_percent, getString(R.string.progress, (int) (progress * 100)));

        boolean[] granted = {engine.serviceEnabled(), engine.adminActive(), engine.batteryUnrestricted(),
                engine.notificationsAllowed()};
        Runnable[] requests = {this::openAccessibility, this::askAdmin, this::askBattery, this::askNotifications};
        int missing = -1;
        for (int i = ROWS.length - 1; i >= 0; i--) {
            row(ROWS[i][0], ROWS[i][1], granted[i], requests[i]);
            if (!granted[i]) missing = i;
        }

        // Avant le verrou seulement (ensuite la page pour le retirer est fermée) : un raccourci d'accessibilité
        // permettrait de couper le bloqueur.
        boolean shortcut = before && missing < 0 && engine.shortcutAssigned();
        boolean incomplete = missing >= 0 || shortcut;

        // Alerte en tête tant qu'une autorisation manque ; la courbe et le cadenas cèdent alors la place.
        set(R.id.alert, incomplete);
        set(R.id.locked, !incomplete && !before);
        set(R.id.chart, !incomplete);
        if (incomplete) {
            text(R.id.alert_text, shortcut ? getString(R.string.alert_shortcut)
                    : getString(R.string.alert_missing, getString(ROWS[missing][2])));
            text(R.id.alert_button, getString(shortcut ? R.string.open_settings : R.string.activate_now));
            Runnable request = shortcut ? this::openAccessibility : requests[missing];
            findViewById(R.id.alert_button).setOnClickListener(v -> request.run());
        }
        placeBlocks(incomplete);

        long today = engine.today();
        long total = engine.stats.total();
        text(R.id.blocks_total, String.valueOf(total));
        text(R.id.blocks_word, getResources().getQuantityString(R.plurals.blocks,
                (int) Math.min(total, Integer.MAX_VALUE)));
        text(R.id.blocks_today, getString(R.string.blocks_today, engine.stats.count(today)));
        long[] series = engine.stats.series(today);
        ((ChartView) findViewById(R.id.chart)).setData(series, today - series.length + 1);
    }

    /** Bandeau d'avant le 1er janvier : temps restant avant le verrou, essai, désinstallation. */
    private void showBanner() {
        long minutes = Math.max(1, (TimeKeeper.START - engine.now() + 59_999) / 60_000);
        String title = minutes >= 24 * 60
                ? getString(R.string.lock_in_days, minutes / (24 * 60), minutes % (24 * 60) / 60)
                : minutes >= 60 ? getString(R.string.lock_in_hours, minutes / 60, minutes % 60)
                : getString(R.string.lock_in_minutes, minutes);
        text(R.id.banner_title, title);
        boolean on = engine.state.trialOn();
        text(R.id.banner_state, getString(on ? R.string.trial_on : R.string.trial_off));
        text(R.id.banner_toggle, getString(on ? R.string.deactivate : R.string.activate));
    }

    /** La carte des blocages est au-dessus des autorisations, ou tout en bas pendant l'alerte. */
    private void placeBlocks(boolean atBottom) {
        ViewGroup page = findViewById(R.id.page);
        View card = findViewById(R.id.blocks_card);
        boolean bottom = page.indexOfChild(card) > page.indexOfChild(findViewById(R.id.theme));
        if (bottom == atBottom) return;
        page.removeView(card);
        page.addView(card, atBottom ? page.getChildCount()
                : page.indexOfChild(findViewById(R.id.locked)) + 1);
    }

    private void text(int id, String value) {
        TextView view = findViewById(id);
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private void set(int id, boolean visible) {
        findViewById(id).setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    /** Une ligne « Activé ✓ », ou toute la ligne en bouton « Activer » tant que ça manque. */
    private void row(int rowId, int stateId, boolean on, Runnable request) {
        TextView state = findViewById(stateId);
        View row = findViewById(rowId);
        if (state.getTag() != Boolean.valueOf(on)) {
            state.setTag(on);
            state.setText(on ? R.string.on : R.string.activate);
            state.setTextColor(getColor(on ? R.color.accent : R.color.on_warn));
            state.setTypeface(Typeface.create("sans-serif", on ? Typeface.NORMAL : Typeface.BOLD));
            state.setBackgroundResource(on ? 0 : R.drawable.pill_warn);
            int side = on ? 0 : dp(13), top = on ? 0 : dp(5);
            state.setPadding(side, top, side, top);
            row.setBackgroundColor(on ? 0 : getColor(R.color.warn_background));
        }
        if (on) {
            row.setOnClickListener(null);
            row.setClickable(false);
        } else {
            row.setOnClickListener(v -> request.run());
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void bindTheme() {
        SharedPreferences prefs = getSharedPreferences("apparence", MODE_PRIVATE);
        int choice = prefs.getInt("theme", UiModeManager.MODE_NIGHT_AUTO);
        for (int i = 0; i < THEME_VIEWS.length; i++) {
            View view = findViewById(THEME_VIEWS[i]);
            int mode = THEME_MODES[i];
            view.setSelected(mode == choice);
            view.setOnClickListener(v -> {
                prefs.edit().putInt("theme", mode).apply();
                for (int id : THEME_VIEWS) findViewById(id).setSelected(id == v.getId());
                getSystemService(UiModeManager.class).setApplicationNightMode(mode);
            });
        }
    }

    // ------------------------------------------------------------------ demandes au système

    private Uri packageUri() {
        return Uri.fromParts("package", getPackageName(), null);
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(Engine.TAG, "ouverture", e);
        }
    }

    private void openAccessibility() {
        open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void askBattery() {
        open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri()));
    }

    private void askNotifications() {
        if (engine.notificationsAllowed()) return;
        SharedPreferences prefs = getSharedPreferences("apparence", MODE_PRIVATE);
        // Android n'affiche la demande que quelques fois : ensuite, passer par les réglages.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && (!prefs.getBoolean("asked", false)
                || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
        } else {
            open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request == REQUEST_NOTIFICATIONS) Notifier.update(this);
    }

    private void askAdmin() {
        Intent intent = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, engine.admin())
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, getString(R.string.admin_description));
        try {
            startActivityForResult(intent, REQUEST_ADMIN);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(Engine.TAG, "administrateur", e);
        }
    }

    /** Possible avant le 1er janvier et à partir du 1er juin seulement. */
    private void uninstall() {
        if (engine.mode() == State.Mode.LOCKED) return;
        engine.releaseAdminForUninstall();
        // Le retrait de l'administrateur prend un instant.
        handler.postDelayed(new Runnable() {
            private int tries;

            @Override
            public void run() {
                if (engine.adminActive() && ++tries < 20) {
                    handler.postDelayed(this, 250);
                    return;
                }
                open(new Intent(Intent.ACTION_DELETE, packageUri()));
            }
        }, 250);
    }
}
