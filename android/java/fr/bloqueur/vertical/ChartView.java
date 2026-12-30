package fr.bloqueur.vertical;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Locale;

import fr.bloqueur.vertical.core.ChartScale;

/**
 * Courbe des blocages cumulés, façon « Mon profil » de Digital Education (planche F1) : grille, points reliés
 * (masqués au-delà d'un mois), dates en bas ; toucher la courbe donne la valeur du jour.
 */
public class ChartView extends View {
    private static final DateTimeFormatter AXIS = DateTimeFormatter.ofPattern("dd/MM", Locale.FRANCE);
    private static final DateTimeFormatter TIP = DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density, scaled;
    /** Blocages cumulés à la fin de chaque jour. */
    private long[] totals = new long[1];
    private long firstDay;
    private int selected = -1;

    public ChartView(Context context, AttributeSet attributes) {
        super(context, attributes);
        density = context.getResources().getDisplayMetrics().density;
        scaled = context.getResources().getDisplayMetrics().scaledDensity;
    }

    /** @param counts un nombre par jour, à partir de {@code firstDay} (jour compté depuis 1970) */
    void setData(long[] counts, long firstDay) {
        long[] sums = ChartScale.cumulate(counts);
        if (this.firstDay == firstDay && Arrays.equals(totals, sums)) return;
        totals = sums;
        this.firstDay = firstDay;
        selected = -1;
        setContentDescription(title() + ". " + tip(totals.length - 1));
        invalidate();
    }

    private String title() {
        return getResources().getString(R.string.chart_title, totals[totals.length - 1]);
    }

    private String tip(int i) {
        int n = (int) Math.min(totals[i], Integer.MAX_VALUE);
        return getResources().getQuantityString(R.plurals.chart_tip, n,
                LocalDate.ofEpochDay(firstDay + i).format(TIP), n);
    }

    private float left() {
        return 34 * density;
    }

    private float right() {
        return getWidth() - 10 * density;
    }

    private float x(int day) {
        return left() + ChartScale.position(day, totals.length) * (right() - left());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int text = getContext().getColor(R.color.text);
        int muted = getContext().getColor(R.color.chart_text);
        int grid = getContext().getColor(R.color.chart_grid);
        int accent = getContext().getColor(R.color.chart_line);

        float top = 24 * density, bottom = getHeight() - 28 * density;
        long high = Math.max(4, totals[totals.length - 1]);
        float unit = (bottom - top) / high;

        paint.reset();
        paint.setAntiAlias(true);
        paint.setTextSize(11 * scaled);
        paint.setColor(muted);
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(title(), left(), 12 * density, paint);

        for (long value : ChartScale.ticks(high)) {
            float y = bottom - value * unit;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(grid);
            paint.setStrokeWidth(density);
            canvas.drawLine(left(), y, right(), y, paint);
            paint.setColor(muted);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(String.valueOf(value), left() - 7 * density, y + 4 * density, paint);
        }

        int[] days = ChartScale.labelDays(totals.length);
        for (int k = 0; k < days.length; k++) {
            float x = x(days[k]);
            paint.setColor(grid);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setPathEffect(new DashPathEffect(new float[]{2 * density, 4 * density}, 0));
            Path dashed = new Path();
            dashed.moveTo(x, top);
            dashed.lineTo(x, bottom);
            canvas.drawPath(dashed, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(muted);
            boolean first = k == 0, last = k == days.length - 1;
            paint.setTextAlign(first ? Paint.Align.LEFT : last ? Paint.Align.RIGHT : Paint.Align.CENTER);
            float labelX = first ? left() : last ? right() : x;
            canvas.drawText(LocalDate.ofEpochDay(firstDay + days[k]).format(AXIS), labelX,
                    bottom + 18 * density, paint);
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(muted);
        paint.setStrokeWidth(1.2f * density);
        canvas.drawLine(left(), top, left(), bottom, paint);
        canvas.drawLine(left(), bottom, right(), bottom, paint);

        Path curve = new Path();
        for (int i = 0; i < totals.length; i++) {
            float y = bottom - totals[i] * unit;
            if (i == 0) curve.moveTo(x(i), y);
            else curve.lineTo(x(i), y);
        }
        paint.setColor(accent);
        paint.setStrokeWidth(3 * density);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        // Halo bleu sous la courbe.
        paint.setShadowLayer(10 * density, 0, 6 * density, (accent & 0x00FFFFFF) | 0x47000000);
        canvas.drawPath(curve, paint);
        paint.clearShadowLayer();

        paint.setStyle(Paint.Style.FILL);
        if (ChartScale.showDots(totals.length)) {
            for (int i = 0; i < totals.length; i++) {
                canvas.drawCircle(x(i), bottom - totals[i] * unit, 4 * density, paint);
            }
        }

        if (selected >= 0 && selected < totals.length) {
            float x = x(selected), y = bottom - totals[selected] * unit;
            canvas.drawCircle(x, y, 7 * density, paint);
            String label = tip(selected);
            paint.setTextSize(11 * scaled);
            paint.setFakeBoldText(true);
            paint.setTextAlign(Paint.Align.LEFT);
            float width = paint.measureText(label) + 24 * density, height = 24 * density;
            float boxLeft = Math.max(0, Math.min(x - width / 2, getWidth() - width));
            float boxTop = y - height - 12 * density < 0 ? y + 12 * density : y - height - 12 * density;
            paint.setColor(text);
            canvas.drawRoundRect(new RectF(boxLeft, boxTop, boxLeft + width, boxTop + height),
                    6 * density, 6 * density, paint);
            paint.setColor(getContext().getColor(R.color.background));
            canvas.drawText(label, boxLeft + 12 * density, boxTop + 16 * density, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            // Le geste était un défilement de la page.
            selected = -1;
            invalidate();
            return true;
        }
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE
                && action != MotionEvent.ACTION_UP) {
            return true;
        }
        int nearest = 0;
        for (int i = 1; i < totals.length; i++) {
            if (Math.abs(x(i) - event.getX()) < Math.abs(x(nearest) - event.getX())) nearest = i;
        }
        selected = nearest;
        invalidate();
        if (action == MotionEvent.ACTION_UP) performClick();
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
