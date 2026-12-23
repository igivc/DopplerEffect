package igivc.dopplereffect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import java.util.Locale;

/**
 * Draws a spectrum centered on the reference tone. Bars to the left show lower frequencies
 * and motion away from the phone. Bars to the right show higher frequencies and motion toward it.
 */
public final class SpectrumView extends View {
    private static final int MAX_LABELS = 4;
    private static final float MIN_AMPLITUDE = 0.00008f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF[] labelBounds = new RectF[MAX_LABELS];
    private final float density;
    private final float labelSize;
    private DopplerSettings settings;
    private SpectrumAnalyzer.Frame frame;

    public SpectrumView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        labelSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13,
                getResources().getDisplayMetrics());
        paint.setTypeface(Typeface.MONOSPACE);
        for (int i = 0; i < MAX_LABELS; i++) {
            labelBounds[i] = new RectF();
        }
    }

    void setSettings(DopplerSettings settings) {
        this.settings = settings;
        // Existing frames use the bin spacing and reference of the previous measurement.
        clear();
    }

    void setFrame(SpectrumAnalyzer.Frame frame) {
        this.frame = frame;
        invalidate();
    }

    void clear() {
        setFrame(null);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        float center = width / 2;
        paint.setColor(0xffb6b8ce);
        paint.setStrokeWidth(density);
        canvas.drawLine(center, 0, center, height, paint);
        if (frame == null || width == 0 || height == 0) {
            return;
        }

        // Scale the bars against this frame's strongest visible component. A floor keeps quiet
        // or empty frames from filling the display with background noise.
        float maximum = MIN_AMPLITUDE;
        for (float amplitude : frame.amplitudes) {
            maximum = Math.max(maximum, amplitude);
        }
        // Keep the frequency scale symmetric even when Nyquist or DC clips the available bins.
        float binWidth = width / (2 * SpectrumAnalyzer.DISPLAY_RADIUS + 1);
        float halfBar = binWidth * 0.42f;
        float topMargin = Math.min(height, labelSize * 1.4f);
        float plotHeight = height - topMargin;
        float cutoff = Math.max(MIN_AMPLITUDE, maximum * 0.045f);
        paint.setColor(Color.YELLOW);
        for (int i = 0; i < frame.amplitudes.length; i++) {
            float amplitude = frame.amplitudes[i];
            if (amplitude > cutoff) {
                float x = position(center, binWidth, i);
                canvas.drawRect(x - halfBar, height - plotHeight * amplitude / maximum,
                        x + halfBar, height, paint);
            }
        }
        drawLabels(canvas, center, binWidth, plotHeight, maximum, cutoff);
    }

    private float position(float center, float binWidth, int index) {
        return center + (frame.firstBin + index - settings.referenceBin) * binWidth;
    }

    /**
     * Labels the strongest local peaks first. Labels show absolute frequency and signed speed
     * in centimeters per second. A weaker peak is left unlabeled if its label would overlap.
     */
    private void drawLabels(Canvas canvas, float center, float binWidth, float plotHeight,
                            float maximum, float cutoff) {
        paint.setColor(0xff42ff33);
        paint.setTextSize(labelSize);
        float margin = 4 * density;
        float textHeight = paint.descent() - paint.ascent();
        float ceiling = Float.POSITIVE_INFINITY;
        int labels = 0;
        for (int attempt = 0; attempt < MAX_LABELS; attempt++) {
            int peak = strongestPeakBelow(ceiling, Math.max(cutoff, maximum * 0.15f));
            if (peak < 0) {
                return;
            }
            ceiling = frame.amplitudes[peak];
            int bin = frame.firstBin + peak;
            String label = String.format(Locale.US, "%.2f Hz  (%+.1f cm/s)",
                    settings.frequencyHz(bin), settings.reflectorSpeedMetersPerSecond(bin) * 100);
            float width = paint.measureText(label);
            if (width + 2 * margin > getWidth() || textHeight > getHeight()) {
                return;
            }
            float x = Math.min(getWidth() - width - margin,
                    Math.max(margin, position(center, binWidth, peak) + margin));
            float top = Math.max(0, getHeight() - plotHeight * ceiling / maximum - textHeight);
            RectF bounds = labelBounds[labels];
            bounds.set(x, top, x + width, top + textHeight);
            boolean overlaps = false;
            for (int i = 0; i < labels; i++) {
                overlaps |= RectF.intersects(bounds, labelBounds[i]);
            }
            if (!overlaps) {
                canvas.drawText(label, x, top - paint.ascent(), paint);
                labels++;
            }
        }
    }

    /** Finds the strongest local maximum below the amplitude of the previously selected peak. */
    private int strongestPeakBelow(float ceiling, float threshold) {
        int peak = -1;
        for (int i = 0; i < frame.amplitudes.length; i++) {
            float value = frame.amplitudes[i];
            float left = i == 0 ? 0 : frame.amplitudes[i - 1];
            float right = i + 1 == frame.amplitudes.length ? 0 : frame.amplitudes[i + 1];
            if (value > threshold && value < ceiling && value >= left && value >= right) {
                peak = i;
                threshold = value;
            }
        }
        return peak;
    }
}
