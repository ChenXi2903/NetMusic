package chenxi.netmusic.app;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Shared page canvas: a matte vertical base with two very soft accent light pools and a gentle
 * bottom vignette. It is intentionally low-contrast so text and controls sit directly on it
 * without needing a separate card for every row.
 */
final class BackdropDrawable extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader base;
    private Shader glowTop;
    private Shader glowBottom;
    private Shader vignette;
    private Rect rect = new Rect();

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        rect = new Rect(bounds);
        float w = Math.max(1, bounds.width());
        float h = Math.max(1, bounds.height());

        base = new LinearGradient(bounds.left, bounds.top, bounds.left, bounds.bottom,
                new int[] { Ui.BG_TOP, Ui.BG, Ui.BG_BOTTOM },
                new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);

        glowTop = new RadialGradient(
                bounds.left + w * 0.82f, bounds.top + h * 0.04f, Math.max(w * 1.05f, Ui.dp(360)),
                new int[] {
                        Ui.alpha(Ui.ACCENT, 42),
                        Ui.alpha(Ui.ACCENT, 18),
                        Ui.alpha(Ui.ACCENT, 0)
                },
                new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);

        glowBottom = new RadialGradient(
                bounds.left + w * 0.08f, bounds.top + h * 0.82f, Math.max(w * 1.0f, Ui.dp(340)),
                new int[] {
                        Ui.alpha(Ui.ACCENT2, 28),
                        Ui.alpha(Ui.ACCENT2, 0)
                },
                new float[] { 0f, 1f }, Shader.TileMode.CLAMP);

        vignette = new RadialGradient(
                bounds.left + w * 0.5f, bounds.top + h * 0.42f, Math.max(w, h) * 0.86f,
                new int[] {
                        0x00000000,
                        0x00000000,
                        Ui.alpha(0xFF000000, 70)
                },
                new float[] { 0f, 0.68f, 1f }, Shader.TileMode.CLAMP);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        if (base == null || rect.width() != b.width() || rect.height() != b.height()) {
            onBoundsChange(b);
        }
        paint.setShader(base);
        canvas.drawRect(b, paint);
        paint.setShader(glowTop);
        canvas.drawRect(b, paint);
        paint.setShader(glowBottom);
        canvas.drawRect(b, paint);
        paint.setShader(vignette);
        canvas.drawRect(b, paint);
        paint.setShader(null);
    }

    @Override
    public void setAlpha(int alpha) { }

    @Override
    public void setColorFilter(android.graphics.ColorFilter colorFilter) { }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.OPAQUE;
    }
}
