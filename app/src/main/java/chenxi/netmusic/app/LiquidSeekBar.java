package chenxi.netmusic.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Theme-gradient seek bar: flat track, accent fill, a thumb with a soft glow that swells on
 * touch and settles back. The track is inset far enough that the thumb (including its ring and
 * pressed scale) never gets clipped at either end. No allocation in onDraw.
 */
public class LiquidSeekBar extends View {

    public interface Listener {
        void onProgress(int progress, boolean fromUser);
        void onStart();
        void onStop();
    }

    private int max = 1000;
    private int progress = 0;
    private boolean dragging;
    private Listener listener;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float trackLeft, trackRight, trackY, trackH;
    private float thumbRadius;
    private float scale = 1f;

    public LiquidSeekBar(Context c) {
        super(c);
        setWillNotDraw(false);
        thumbRing.setStyle(Paint.Style.STROKE);
        trackH = Ui.dp(6);
        thumbRadius = Ui.dp(8.5f);
        thumbRing.setStrokeWidth(Ui.dp(1.6f));
        trackPaint.setColor(Ui.alpha(0xFFFFFFFF, 34));
        thumbPaint.setColor(0xFFFFFFFF);
        thumbRing.setColor(Ui.alpha(Ui.ACCENT_LIGHT, 230));
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setMax(int m) {
        max = Math.max(1, m);
        invalidate();
    }

    public int getProgress() {
        return progress;
    }

    public void setProgress(int p) {
        int np = Math.max(0, Math.min(max, p));
        if (np == progress) return;
        progress = np;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float inset = Ui.dp(17f);
        trackLeft = inset;
        trackRight = Math.max(inset, w - inset);
        trackY = h / 2f;
        float span = trackRight - trackLeft;
        if (span <= 0) return;
        Shader fill = new LinearGradient(trackLeft, 0, trackRight, 0,
                new int[] { Ui.ACCENT_LIGHT, Ui.ACCENT, Ui.ACCENT_DEEP, Ui.ACCENT },
                new float[] { 0f, 0.36f, 0.72f, 1f }, Shader.TileMode.CLAMP);
        fillPaint.setShader(fill);
        trackRect(rect, trackLeft - trackH / 2f, trackRight + trackH / 2f, trackY, trackH);
    }

    private void trackRect(RectF out, float l, float r, float cy, float h) {
        out.set(l, cy - h / 2f, r, cy + h / 2f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float span = trackRight - trackLeft;
        if (span <= 0) return;
        trackRect(rect, trackLeft, trackRight, trackY, trackH);
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, trackPaint);

        float frac = max > 0 ? progress / (float) max : 0f;
        float x = trackLeft + span * frac;
        trackRect(rect, trackLeft, Math.max(trackLeft + trackH, x), trackY, trackH);
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, fillPaint);

        float radius = thumbRadius * scale;
        // Glow stays inside the 17dp end inset even at the pressed scale so no circle is cut off.
        thumbGlow.setColor(Ui.alpha(Ui.ACCENT, 26));
        canvas.drawCircle(x, trackY, radius * 1.5f, thumbGlow);
        thumbGlow.setColor(Ui.alpha(Ui.ACCENT_LIGHT, 64));
        canvas.drawCircle(x, trackY, radius * 1.24f, thumbGlow);
        canvas.drawCircle(x, trackY, radius, thumbPaint);
        canvas.drawCircle(x, trackY, radius + Ui.dp(1f), thumbRing);
    }

    private void updateFromTouch(float x) {
        float span = Math.max(1f, trackRight - trackLeft);
        float frac = Math.max(0f, Math.min(1f, (x - trackLeft) / span));
        int np = Math.round(frac * max);
        if (np != progress) {
            progress = np;
            invalidate();
            if (listener != null) listener.onProgress(progress, true);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (!isEnabled()) return false;
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                scale = 1.32f;
                getParent().requestDisallowInterceptTouchEvent(true);
                try {
                    performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                } catch (Throwable ignored) { }
                updateFromTouch(e.getX());
                if (listener != null) listener.onStart();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                updateFromTouch(e.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                dragging = false;
                scale = 1f;
                updateFromTouch(e.getX());
                if (listener != null) listener.onStop();
                invalidate();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }
}
