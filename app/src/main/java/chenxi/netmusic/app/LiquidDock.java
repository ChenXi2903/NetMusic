package chenxi.netmusic.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;

/**
 * Floating dock for the three primary tabs. The capsule is the single strongest surface in the
 * app; behind the tab items a calm accent pill slides between slots. Touch feedback lives on
 * each item (spring scale + haptic) so the dock never moves out of the layout flow or covers
 * page content.
 */
public class LiquidDock extends LinearLayout {

    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private Shader pillShader;
    private float indicatorPos = 0f;
    private int active = 0;
    private ValueAnimator anim;

    public LiquidDock(Context c) {
        super(c);
        setWillNotDraw(false);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER);
        setPadding(Ui.dp(6), Ui.dp(4), Ui.dp(6), Ui.dp(4));
        setBackground(Ui.glassStrong(36));
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, Ui.dp(1.1f)));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        pillShader = new LinearGradient(0, 0, 0, h,
                new int[] {
                        Ui.mix(Ui.ACCENT, 0xFFFFFFFF, 0.10f),
                        Ui.ACCENT,
                        Ui.mix(Ui.ACCENT, Ui.ACCENT_DEEP, 0.55f)
                },
                new float[] { 0f, 0.45f, 1f }, Shader.TileMode.CLAMP);
    }

    public void setActive(int index, boolean animate) {
        if (index < 0) return;
        active = index;
        if (getWidth() == 0 || !animate) {
            cancelAnim();
            indicatorPos = index;
            invalidate();
            return;
        }
        if (Math.abs(indicatorPos - index) < 0.001f) return;
        cancelAnim();
        anim = ValueAnimator.ofFloat(indicatorPos, index);
        anim.setDuration(300);
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                indicatorPos = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                anim = null;
            }
        });
        anim.start();
    }

    private void cancelAnim() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int n = getChildCount();
        if (n <= 1 || pillShader == null) return;
        float left = getPaddingLeft();
        float right = getWidth() - getPaddingRight();
        float top = getPaddingTop();
        float bottom = getHeight() - getPaddingBottom();
        float slot = (right - left) / n;
        float inset = Ui.dp(2f);
        float x0 = left + slot * indicatorPos + inset;
        rect.set(x0, top + inset, x0 + slot - inset * 2f, bottom - inset);
        float radius = rect.height() / 2f;
        path.reset();
        path.addRoundRect(rect, radius, radius, Path.Direction.CW);
        pillPaint.setShader(pillShader);
        canvas.drawPath(path, pillPaint);
        pillPaint.setShader(null);
        rimPaint.setColor(Ui.alpha(0xFFFFFFFF, 34));
        canvas.drawPath(path, rimPaint);
    }
}
