package fr.bloqueur.vertical;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.TypefaceSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Les écrans noirs d'un écran (téléphone, écran externe). Ils ne prennent pas le focus (le geste « retour » va à
 * l'application dessous) et ne recouvrent jamais la barre d'état ni la barre de navigation.
 */
final class Overlay {
    private final Context context;
    private final WindowManager windows;
    private final List<View> views = new ArrayList<>();
    private final List<Rect> rects = new ArrayList<>();
    /** Pour chaque zone : laisse-t-elle passer les appuis ? */
    private final List<Boolean> passing = new ArrayList<>();

    Overlay(Context service, Display display) {
        Context there = service.createDisplayContext(display);
        context = there.createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null);
        // La fenêtre doit être ajoutée avec un gestionnaire venant du service, qui porte son autorisation.
        windows = display.getDisplayId() == Display.DEFAULT_DISPLAY
                ? service.getSystemService(WindowManager.class) : there.getSystemService(WindowManager.class);
    }

    /** Les dimensions de l'écran. */
    Rect screen() {
        return context.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
    }

    boolean shown() {
        return !views.isEmpty();
    }

    /** Affiche exactement ces zones ; une liste vide retire tout. */
    void show(List<Rect> wanted) {
        show(wanted, Collections.emptyList());
    }

    /**
     * @param through zones noires qui laissent passer les appuis : sur une fenêtre flottante, on doit pouvoir
     *                continuer à la déplacer ou la fermer (elle peut cacher les boutons d'un appel)
     * @return vrai si une de ces zones flottantes vient de bouger ou de changer de taille
     */
    boolean show(List<Rect> solid, List<Rect> through) {
        boolean moved = false;
        Rect safe = safeArea();
        List<Rect> targets = new ArrayList<>();
        List<Boolean> pass = new ArrayList<>();
        for (int i = 0; i < solid.size() + through.size(); i++) {
            Rect t = new Rect(i < solid.size() ? solid.get(i) : through.get(i - solid.size()));
            if (safe != null && !t.intersect(safe)) continue;
            if (t.width() > 0 && t.height() > 0) {
                targets.add(t);
                pass.add(i >= solid.size());
            }
        }
        while (views.size() > targets.size()) remove(views.size() - 1);
        for (int i = 0; i < targets.size(); i++) {
            Rect t = targets.get(i);
            try {
                if (i >= views.size()) {
                    View v = LayoutInflater.from(context).inflate(R.layout.overlay, null);
                    style(v, t);
                    windows.addView(v, params(t, pass.get(i)));
                    views.add(v);
                    rects.add(t);
                    passing.add(pass.get(i));
                } else if (!rects.get(i).equals(t) || !passing.get(i).equals(pass.get(i))) {
                    moved |= pass.get(i);
                    style(views.get(i), t);
                    windows.updateViewLayout(views.get(i), params(t, pass.get(i)));
                    rects.set(i, t);
                    passing.set(i, pass.get(i));
                }
            } catch (RuntimeException e) {
                Log.e(Engine.TAG, "écran noir", e);
                break;
            }
        }
        return moved;
    }

    /**
     * « ?!? » en bleu, texte réduit dans une petite fenêtre (écran partagé, fenêtre flottante), et aucun texte
     * sur une simple bande (autour d'une fenêtre posée par-dessus) : il serait coupé.
     */
    private void style(View v, Rect r) {
        TextView question = v.findViewById(R.id.question);
        TextView reason = v.findViewById(R.id.reason);
        Resources res = context.getResources();
        float density = res.getDisplayMetrics().density;
        boolean small = r.height() < 480 * density || r.width() < 300 * density;
        int visibility = r.height() < 160 * density || r.width() < 200 * density ? View.INVISIBLE : View.VISIBLE;
        question.setVisibility(visibility);
        reason.setVisibility(visibility);
        question.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                res.getDimension(small ? R.dimen.reason_size : R.dimen.question_size));
        reason.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                res.getDimension(small ? R.dimen.small_size : R.dimen.reason_size));
        String text = context.getString(R.string.block_question);
        String accent = context.getString(R.string.block_accent);
        SpannableString span = new SpannableString(text);
        int at = text.indexOf(accent);
        if (at >= 0) {
            span.setSpan(new ForegroundColorSpan(context.getColor(R.color.overlay_accent)), at,
                    at + accent.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            span.setSpan(new TypefaceSpan("sans-serif-medium"), at, at + accent.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        question.setText(span);
    }

    void hide() {
        while (!views.isEmpty()) remove(views.size() - 1);
    }

    private void remove(int i) {
        View v = views.remove(i);
        rects.remove(i);
        passing.remove(i);
        try {
            windows.removeViewImmediate(v);
        } catch (RuntimeException e) {
            Log.e(Engine.TAG, "retrait de l'écran noir", e);
        }
    }

    private Rect safeArea() {
        try {
            WindowMetrics m = context.getSystemService(WindowManager.class).getMaximumWindowMetrics();
            Insets i = m.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Rect r = new Rect(m.getBounds());
            r.left += i.left;
            r.top += i.top;
            r.right -= i.right;
            r.bottom -= i.bottom;
            return r;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static WindowManager.LayoutParams params(Rect r, boolean through) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(r.width(), r.height(), r.left, r.top,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | (through ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0),
                PixelFormat.OPAQUE);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.setFitInsetsTypes(0);
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return p;
    }
}
