package chenxi.netmusic.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.OvalShape;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

/** Tiny UI toolkit: theme tokens, glass materials, rounded shapes, small factories. */
public final class Ui {

    // ---- mutable theme tokens (filled by applyTheme; existing screens read them as static fields)
    public static int BG = 0xFF070A11;
    public static int BG_TOP = 0xFF0D1320;
    public static int BG_BOTTOM = 0xFF070A11;
    public static int CARD = 0xFF141B29;
    public static int CARD2 = 0xFF1D2638;
    public static int TEXT = 0xFFF4F7FC;
    public static int DIM = 0xFF93A0B8;
    public static int ACCENT = 0xFF1279C8;
    public static int ACCENT_LIGHT = 0xFF7AD5FF;
    public static int ACCENT_DEEP = 0xFF0A4C8C;
    public static int ACCENT2 = 0xFF5B7CFF;
    public static int ON_ACCENT = 0xFFFFFFFF;
    public static int LINE = 0xFF2A3347;
    public static int DANGER = 0xFFFF6B6B;
    public static int SUCCESS = 0xFF4FD6A5;
    public static int SCRIM = 0xB8080B12;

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

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Ui() { }

    // ------------------------------------------------------------------ theme

    static void applyTheme(Theme.Accent a, Theme.Backdrop b) {
        BG = b.bottom;
        BG_TOP = b.top;
        BG_BOTTOM = b.bottom;
        CARD = b.surface;
        CARD2 = b.surface2;
        TEXT = b.text;
        DIM = b.dim;
        LINE = b.line;
        ACCENT = a.main;
        ACCENT_LIGHT = a.light;
        ACCENT_DEEP = a.deep;
        ACCENT2 = a.secondary;
        ON_ACCENT = 0xFFFFFFFF;
        DANGER = 0xFFFF6B6B;
        SUCCESS = 0xFF4FD6A5;
        SCRIM = b.key.equals("amoled") ? 0xC0000000 : 0xB8090D16;
    }

    static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, a))) << 24);
    }

    static int mix(int c1, int c2, float t) {
        float u = Math.max(0f, Math.min(1f, t));
        int a = (int) (((c1 >>> 24) & 0xFF) * (1f - u) + ((c2 >>> 24) & 0xFF) * u);
        int r = (int) (((c1 >> 16) & 0xFF) * (1f - u) + ((c2 >> 16) & 0xFF) * u);
        int g = (int) (((c1 >> 8) & 0xFF) * (1f - u) + ((c2 >> 8) & 0xFF) * u);
        int b = (int) ((c1 & 0xFF) * (1f - u) + (c2 & 0xFF) * u);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    // ------------------------------------------------------------------ geometry / text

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

    // ------------------------------------------------------------------ shapes / glass

    /** Flat rounded shape, kept for small elements where a full glass layer is overkill. */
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

    /** Unified panel behind a group of rows (the default container surface). */
    public static Drawable panel(float radiusDp) {
        return new GlassDrawable(GlassDrawable.CARD, dp(radiusDp));
    }

    /** Standard matte card for panels, rows, sections. */
    public static Drawable glass(float radiusDp) {
        return new GlassDrawable(GlassDrawable.CARD, dp(radiusDp));
    }

    /** Invisible row surface for children drawn directly on a panel or the page canvas. */
    public static Drawable row() {
        return new GlassDrawable(GlassDrawable.ROW, 0);
    }

    /** Hairline colour used between rows that share one panel. */
    public static int hairline() {
        return alpha(TEXT, 22);
    }

    /** Lighter translucent glass for chips, small controls, secondary rows. */
    public static Drawable glassSoft(float radiusDp) {
        return new GlassDrawable(GlassDrawable.SOFT, dp(radiusDp));
    }

    /** Dense, brighter glass for the dock, dialogs and menus. */
    public static Drawable glassStrong(float radiusDp) {
        return new GlassDrawable(GlassDrawable.STRONG, dp(radiusDp));
    }

    /** Accent-filled glass for primary buttons and selected chips. */
    public static Drawable glassAccent(float radiusDp) {
        return new GlassDrawable(GlassDrawable.ACCENT, dp(radiusDp));
    }

    /** Recessed glass for text fields and inputs. */
    public static Drawable glassInput(float radiusDp) {
        return new GlassDrawable(GlassDrawable.INPUT, dp(radiusDp));
    }

    public static Drawable glassDanger(float radiusDp) {
        return new GlassDrawable(GlassDrawable.DANGER, dp(radiusDp));
    }

    public static Drawable glassOutline(float radiusDp) {
        return new GlassDrawable(GlassDrawable.OUTLINE, dp(radiusDp));
    }

    /** Ambient animated-looking (static gradient) page background shared by every screen. */
    public static Drawable backdrop(Context c) {
        return new BackdropDrawable();
    }

    public static Drawable chipBg(boolean selected, float radiusDp) {
        return selected ? glassAccent(radiusDp) : glassSoft(radiusDp);
    }

    // ------------------------------------------------------------------ factories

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

    /** Pill button with glass material; primary uses the accent gradient. */
    public static TextView pill(Context c, CharSequence label, boolean primary) {
        TextView t = bold(c, label, 14, primary ? ON_ACCENT : TEXT);
        t.setGravity(android.view.Gravity.CENTER);
        t.setBackground(primary ? glassAccent(18) : glassSoft(18));
        pad(t, 18, 11, 18, 11);
        pressable(t);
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

    /** Accent-tinted circular ripple used for every tappable icon. */
    public static Drawable ripple(Context c) {
        try {
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(0xFFFFFFFF);
            return new RippleDrawable(ColorStateList.valueOf(alpha(ACCENT_LIGHT, 70)), null, mask);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Icon of exactly sizeDp, centred in a TAP-sized box, with ripple + spring press. */
    public static ImageView tapIcon(Context c, int resId, float sizeDp, int tint) {
        ImageView v = icon(c, resId, sizeDp, tint);
        int box = dp(TAP);
        v.setLayoutParams(new android.view.ViewGroup.LayoutParams(box, box));
        int inset = Math.max(0, (box - dp(sizeDp)) / 2);
        v.setPadding(inset, inset, inset, inset);
        v.setBackground(ripple(c));
        v.setClickable(true);
        pressable(v, 0.9f);
        return v;
    }

    /** Touch-down shrink + single-direction decelerating rebound (no overshoot). */
    public static void pressable(View v) {
        pressable(v, 0.95f);
    }

    public static void pressable(final View v, final float pressedScale) {
        if (v == null) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    view.animate().cancel();
                    view.animate().scaleX(pressedScale).scaleY(pressedScale)
                            .setDuration(90).setInterpolator(new DecelerateInterpolator()).start();
                    try {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP,
                                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    } catch (Throwable ignored) {
                        // Haptics are optional and can be disabled by the system.
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(240).setInterpolator(new DecelerateInterpolator(2f)).start();
                }
                return false;
            }
        });
    }

    public static void pad(View v, float all) {
        int p = dp(all);
        v.setPadding(p, p, p, p);
    }

    public static void pad(View v, float l, float t, float r, float b) {
        v.setPadding(dp(l), dp(t), dp(r), dp(b));
    }

    /** Rounded pill toast drawn with the theme instead of the system toast plate. */
    public static void toast(final Context c, final CharSequence msg) {
        if (c == null || msg == null) return;
        final Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    toast(c, msg);
                }
            });
            return;
        }
        try {
            android.widget.Toast t = new android.widget.Toast(c);
            TextView tv = bold(c, msg, 14, TEXT);
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setBackground(glassStrong(22));
            pad(tv, 20, 12, 20, 12);
            int maxW = Math.max(dp(160), screenWidth() - dp(64));
            tv.setMaxWidth(maxW);
            t.setView(tv);
            t.setDuration(android.widget.Toast.LENGTH_SHORT);
            t.setGravity(android.view.Gravity.BOTTOM, 0, dp(108));
            t.show();
        } catch (Throwable e) {
            try {
                android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
                // A toast after the activity window is gone has nowhere to show.
            }
        }
    }
}
