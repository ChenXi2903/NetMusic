package chenxi.netmusic.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.View;

/** Rotating vinyl disc with the album art in the label area. */
public class VinylView extends View {

    private final Paint discPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint holePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint artPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Bitmap art;
    private float angle;
    private boolean spinning;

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
        holePaint.setColor(0xFF0B0C0F);
        artPaint.setFilterBitmap(true);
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
    protected void onDetachedFromWindow() {
        spinning = false;
        ui.removeCallbacks(step);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - Ui.dp(4);

        discPaint.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
                0xFF23262D, 0xFF0D0E12, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, discPaint);
        discPaint.setShader(null);

        ringPaint.setStrokeWidth(Math.max(1f, Ui.dp(0.6f)));
        ringPaint.setColor(0x22FFFFFF);
        for (int i = 1; i <= 7; i++) {
            canvas.drawCircle(cx, cy, r * (0.52f + i * 0.062f), ringPaint);
        }
        ringPaint.setColor(0x33FFFFFF);
        ringPaint.setStrokeWidth(Math.max(1f, Ui.dp(1f)));
        canvas.drawCircle(cx, cy, r, ringPaint);

        float labelR = r * 0.40f;
        clip.reset();
        clip.addCircle(cx, cy, labelR, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);

        canvas.save();
        canvas.rotate(angle, cx, cy);
        if (art != null) {
            RectF dst = new RectF(cx - labelR, cy - labelR, cx + labelR, cy + labelR);
            canvas.drawBitmap(art, null, dst, artPaint);
        } else {
            Paint fallback = new Paint(Paint.ANTI_ALIAS_FLAG);
            fallback.setColor(0xFF2A2E37);
            canvas.drawCircle(cx, cy, labelR, fallback);
            fallback.setColor(0x66FFFFFF);
            fallback.setStyle(Paint.Style.STROKE);
            fallback.setStrokeWidth(Ui.dp(1.5f));
            canvas.drawCircle(cx, cy, labelR * 0.42f, fallback);
        }
        canvas.restore();
        canvas.restore();

        holePaint.setColor(0xFF07080A);
        canvas.drawCircle(cx, cy, r * 0.035f, holePaint);
        holePaint.setColor(0xFF2A2E37);
        canvas.drawCircle(cx, cy, r * 0.045f, holePaint);
    }
}
