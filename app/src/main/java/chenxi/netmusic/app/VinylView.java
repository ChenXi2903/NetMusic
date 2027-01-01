package chenxi.netmusic.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;

/** Rotating glass vinyl disc with the album art in the label area. No allocation in onDraw. */
public class VinylView extends View {

    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF artDst = new RectF();
    private final RectF grooveRect = new RectF();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Bitmap art;
    private float angle;
    private boolean spinning;
    private float cx, cy, r, labelR;
    private boolean shadersReady;

    private final Runnable step = new Runnable() {
        @Override
        public void run() {
            angle += 0.42f;
            if (angle >= 360f) angle -= 360f;
            invalidate();
            if (spinning) ui.postDelayed(this, 16);
        }
    };

    public VinylView(Context c) {
        this(c, null);
    }

    public VinylView(Context c, AttributeSet a) {
        super(c, a);
        ringPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStyle(Paint.Style.STROKE);
        artPaint.setFilterBitmap(true);
        labelBg.setColor(Ui.CARD2);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void setArt(Bitmap b) {
        art = b;
        invalidate();
    }

    public void setSpinning(boolean on) {
        if (spinning == on) return;
        spinning = on;
        ui.removeCallbacks(step);
        if (on) ui.post(step);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cx = w / 2f;
        cy = h / 2f;
        r = Math.min(w, h) / 2f - Ui.dp(4);
        if (r <= 0) {
            shadersReady = false;
            return;
        }
        labelR = r * 0.41f;
        artDst.set(cx - labelR, cy - labelR, cx + labelR, cy + labelR);
        grooveRect.set(cx - r, cy - r, cx + r, cy + r);
        clip.reset();
        clip.addCircle(cx, cy, labelR, Path.Direction.CW);

        glowPaint.setShader(new RadialGradient(cx, cy, r * 1.16f,
                new int[] {
                        Ui.alpha(Ui.ACCENT, 26),
                        Ui.alpha(Ui.ACCENT, 12),
                        0x00000000
                }, new float[] { 0.6f, 0.82f, 1f }, Shader.TileMode.CLAMP));
        discPaint.setShader(new LinearGradient(cx, cy - r, cx, cy + r,
                new int[] {
                        Ui.mix(Ui.CARD2, Ui.ACCENT, 0.05f),
                        Ui.mix(Ui.CARD2, 0xFF06080D, 0.45f)
                }, new float[] { 0f, 1f }, Shader.TileMode.CLAMP));
        rimPaint.setShader(null);
        rimPaint.setColor(Ui.alpha(Ui.TEXT, 40));
        shadersReady = true;
    }

    @Override
    protected void onDetachedFromWindow() {
        spinning = false;
        ui.removeCallbacks(step);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!shadersReady || r <= 0) return;
        canvas.drawCircle(cx, cy, r * 1.16f, glowPaint);
        canvas.drawCircle(cx, cy, r, discPaint);

        ringPaint.setStrokeWidth(Math.max(1f, Ui.dp(0.6f)));
        ringPaint.setColor(Ui.alpha(0xFFFFFFFF, 26));
        for (int i = 1; i <= 7; i++) {
            canvas.drawCircle(cx, cy, r * (0.51f + i * 0.062f), ringPaint);
        }
        ringPaint.setStrokeWidth(Math.max(1f, Ui.dp(1.2f)));
        ringPaint.setColor(Ui.alpha(0xFFFFFFFF, 18));
        canvas.drawArc(grooveRect, 205f, 58f, false, ringPaint);

        rimPaint.setStrokeWidth(Math.max(1.2f, Ui.dp(1.6f)));
        canvas.drawCircle(cx, cy, r, rimPaint);

        canvas.save();
        canvas.clipPath(clip);
        canvas.save();
        canvas.rotate(angle, cx, cy);
        if (art != null) {
            canvas.drawBitmap(art, null, artDst, artPaint);
        } else {
            canvas.drawCircle(cx, cy, labelR, labelBg);
            ringPaint.setColor(Ui.alpha(Ui.ACCENT_LIGHT, 150));
            ringPaint.setStrokeWidth(Ui.dp(1.5f));
            canvas.drawCircle(cx, cy, labelR * 0.44f, ringPaint);
        }
        canvas.restore();
        // Soft specular lens over the label, static while the artwork rotates underneath.
        ringPaint.setColor(Ui.alpha(0xFFFFFFFF, 20));
        ringPaint.setStrokeWidth(Ui.dp(1.6f));
        canvas.drawCircle(cx, cy, labelR - Ui.dp(1f), ringPaint);
        canvas.restore();
    }
}
