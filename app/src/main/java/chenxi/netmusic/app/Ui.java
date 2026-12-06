package chenxi.netmusic.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

/** Tiny UI toolkit: colors, dp/sp conversion, rounded shapes, small factories. */
public final class Ui {

    public static final int BG = 0xFF0B0C0F;
    public static final int CARD = 0xFF15171C;
    public static final int CARD2 = 0xFF1E2129;
    public static final int TEXT = 0xFFF3F4F6;
    public static final int DIM = 0xFF8B909A;
    public static final int ACCENT = 0xFFFF2E55;
    public static final int LINE = 0xFF262A33;

    /** Icon scale in dp. Every icon in the app uses one of these, nothing else. */
    public static final float ICON_XS = 18f;
    public static final float ICON_SM = 22f;
    public static final float ICON_MD = 28f;
    public static final float ICON_LG = 30f;
    public static final float ICON_XL = 38f;

    /** Primary transport button. */
    public static final float PLAY = 34f;

    /** Minimum touch target in dp; 48 is the platform floor, 52 leaves room for 2K panels. */
    public static final float TAP = 52f;

    private Ui() { }

    public static int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                Paths.ctx().getResources().getDisplayMetrics()));
    }

    public static float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v,
                Paths.ctx().getResources().getDisplayMetrics());
    }

    public static int screenWidth() {
        return Paths.ctx().getResources().getDisplayMetrics().widthPixels;
    }

    public static int screenHeight() {
        return Paths.ctx().getResources().getDisplayMetrics().heightPixels;
    }

    /** mm:ss, or h:mm:ss when the track is longer than an hour. */
    public static String time(long ms) {
        if (ms < 0) ms = 0;
        long total = ms / 1000L;
        long h = total / 3600L;
        long m = (total % 3600L) / 60L;
        long s = total % 60L;
        if (h > 0) return String.format("%d:%02d:%02d", h, m, s);
        return String.format("%d:%02d", m, s);
    }

    public static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(int color, float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable d = round(color, radiusDp);
        d.setStroke(dp(strokeDp), strokeColor);
        return d;
    }

    public static TextView text(Context c, CharSequence s, float sizeSp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView bold(Context c, CharSequence s, float sizeSp, int color) {
        TextView t = text(c, s, sizeSp, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static ImageView icon(Context c, int resId, float sizeDp, int tint) {
        ImageView v = new ImageView(c);
        v.setImageResource(resId);
        int px = dp(sizeDp);
        v.setLayoutParams(new android.view.ViewGroup.LayoutParams(px, px));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (tint != 0) v.setColorFilter(tint);
        return v;
    }

    /** Borderless ripple so every tappable icon reacts the same way. */
    public static android.graphics.drawable.Drawable ripple(Context c) {
        TypedValue out = new TypedValue();
        if (c.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, out, true)) {
            return c.getDrawable(out.resourceId);
        }
        return null;
    }

    /** Icon of exactly sizeDp, centred in a TAP-sized box, with ripple feedback. */
    public static ImageView tapIcon(Context c, int resId, float sizeDp, int tint) {
        ImageView v = icon(c, resId, sizeDp, tint);
        int box = dp(TAP);
        v.setLayoutParams(new android.view.ViewGroup.LayoutParams(box, box));
        int inset = Math.max(0, (box - dp(sizeDp)) / 2);
        v.setPadding(inset, inset, inset, inset);
        v.setBackground(ripple(c));
        return v;
    }

    public static void pad(View v, float all) {
        int p = dp(all);
        v.setPadding(p, p, p, p);
    }

    public static void pad(View v, float l, float t, float r, float b) {
        v.setPadding(dp(l), dp(t), dp(r), dp(b));
    }

    public static void toast(Context c, CharSequence msg) {
        if (c == null || msg == null) return;
        try {
            android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            // A toast after the activity window is gone has nowhere to show; nothing to recover.
        }
    }
}
