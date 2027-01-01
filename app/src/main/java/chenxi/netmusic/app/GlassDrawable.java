package chenxi.netmusic.app;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * One quiet, matte surface material for cards, dialogs, chips and buttons.
 *
 * <p>Earlier revisions imitated desktop Aero glass with a white gloss cap, a lens flare and a
 * bright rim; that read as dated. This version is deliberately calm: a flat translucent fill
 * with a barely-there vertical tone shift and a single hairline outline. Depth comes from the
 * shared backdrop and spacing, not from stacked reflections.
 */
final class GlassDrawable extends Drawable {

    static final int CARD = 0;      // unified panel / list surface
    static final int SOFT = 1;      // subtle chip, field, icon plate
    static final int STRONG = 2;    // dock, dialog, menu (near-opaque)
    static final int ACCENT = 3;    // primary action / selected
    static final int INPUT = 4;     // text field
    static final int DANGER = 5;    // destructive action
    static final int OUTLINE = 6;   // stroke only
    static final int ROW = 7;       // transparent row inside a panel

    private final int style;
    private final float radiusPx;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    GlassDrawable(int style, float radiusPx) {
        this.style = style;
        this.radiusPx = radiusPx;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, Ui.dp(1f)));
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        if (style != ROW) canvas.drawPath(path, fill);
        if (style != ROW) canvas.drawPath(path, stroke);
    }

    @Override
    protected void onBoundsChange(Rect b) {
        super.onBoundsChange(b);
        rect.set(b.left, b.top, b.right, b.bottom);
        float w = b.width();
        float h = b.height();
        float r = Math.min(radiusPx, Math.min(w, h) / 2f);
        path.reset();
        path.addRoundRect(rect, r, r, Path.Direction.CW);

        int top, bottom, hairline;
        switch (style) {
            case ACCENT: {
                top = Ui.mix(Ui.ACCENT, 0xFFFFFFFF, 0.08f);
                bottom = Ui.mix(Ui.ACCENT, Ui.ACCENT_DEEP, 0.40f);
                hairline = Ui.alpha(0xFFFFFFFF, 26);
                break;
            }
            case DANGER: {
                top = Ui.mix(Ui.DANGER, 0xFFFFFFFF, 0.06f);
                bottom = Ui.mix(Ui.DANGER, 0xFF2A0A0A, 0.34f);
                hairline = Ui.alpha(0xFFFFFFFF, 24);
                break;
            }
            case SOFT: {
                top = Ui.alpha(Ui.CARD2, 120);
                bottom = Ui.alpha(Ui.CARD2, 96);
                hairline = Ui.alpha(Ui.TEXT, 14);
                break;
            }
            case STRONG: {
                top = Ui.alpha(Ui.mix(Ui.CARD2, 0xFFFFFFFF, 0.04f), 250);
                bottom = Ui.alpha(Ui.CARD, 250);
                hairline = Ui.alpha(Ui.TEXT, 26);
                break;
            }
            case INPUT: {
                top = Ui.alpha(Ui.mix(Ui.CARD, 0xFF000000, 0.28f), 230);
                bottom = Ui.alpha(Ui.mix(Ui.CARD, 0xFF000000, 0.20f), 230);
                hairline = Ui.alpha(Ui.TEXT, 20);
                break;
            }
            case OUTLINE: {
                top = 0;
                bottom = 0;
                hairline = Ui.alpha(Ui.TEXT, 60);
                break;
            }
            case ROW: {
                top = 0;
                bottom = 0;
                hairline = 0;
                break;
            }
            case CARD:
            default: {
                top = Ui.alpha(Ui.CARD2, 214);
                bottom = Ui.alpha(Ui.CARD, 200);
                hairline = Ui.alpha(Ui.TEXT, 17);
                break;
            }
        }
        if (style == ROW) {
            fill.setShader(null);
            stroke.setShader(null);
            return;
        }
        if (top == bottom) {
            fill.setShader(null);
            fill.setColor(top);
        } else {
            fill.setShader(new LinearGradient(b.left, b.top, b.left, b.bottom,
                    new int[] { top, bottom }, new float[] { 0f, 1f }, Shader.TileMode.CLAMP));
        }
        stroke.setShader(null);
        stroke.setColor(hairline);
    }

    @Override
    public void setAlpha(int alpha) {
        // Surface opacities are baked into the fill; alpha is applied by the host view.
    }

    @Override
    public void setColorFilter(android.graphics.ColorFilter colorFilter) {
        // Tints are not applied to surfaces.
    }

    @Override
    public int getOpacity() {
        return android.graphics.PixelFormat.TRANSLUCENT;
    }
}
