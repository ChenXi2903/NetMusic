package chenxi.netmusic.app;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Small themed overlays: glass dialogs, popup menus and list panels. Nothing here uses the
 * platform AlertDialog — every surface is self-drawn from the current accent/backdrop tokens so
 * system theme styles cannot tint a dialog out of shape.
 */
public final class Sheets {

    public interface OnText {
        void on(String text);
    }

    public interface OnIndex {
        void on(int index);
    }

    private Sheets() { }

    // ------------------------------------------------------------------ popup menu

    /** Drop-down glass menu, clamped to the room available on screen and scrollable. */
    public static void menu(Context c, View anchor, String[] items, final OnIndex cb) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.glassStrong(20));
        Ui.pad(box, 8);

        int width = Ui.dp(212);
        int rowHeight = Ui.dp(46);
        int wanted = items.length * rowHeight + Ui.dp(16);
        int screenH = Ui.screenHeight();
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        int below = screenH - (loc[1] + anchor.getHeight()) - Ui.dp(24);
        int above = loc[1] - Ui.dp(36);
        boolean dropUp = wanted > below && above > below;
        int room = Math.max(Ui.dp(96), dropUp ? above : below);
        int height = Math.min(wanted, room);

        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(false);
        scroll.addView(box);
        final PopupWindow pw = new PopupWindow(scroll, width, height, true);
        pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pw.setOutsideTouchable(true);
        pw.setElevation(Ui.dp(14));

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView t = Ui.text(c, items[i], 15, Ui.TEXT);
            t.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(t, 14, 11, 14, 11);
            t.setBackground(Ui.glassSoft(14));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowHeight - Ui.dp(4));
            lp.topMargin = Ui.dp(2);
            lp.bottomMargin = Ui.dp(2);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pw.dismiss();
                    cb.on(idx);
                }
            });
            box.addView(t, lp);
        }

        int screenW = Ui.screenWidth();
        int offsetX = anchor.getWidth() - width;
        int left = loc[0] + offsetX;
        if (left < Ui.dp(8)) offsetX = Ui.dp(8) - loc[0];
        if (loc[0] + offsetX + width > screenW - Ui.dp(8)) {
            offsetX = screenW - Ui.dp(8) - width - loc[0];
        }
        if (dropUp) {
            pw.showAsDropDown(anchor, offsetX, -(anchor.getHeight() + height) - Ui.dp(4));
        } else {
            pw.showAsDropDown(anchor, offsetX, -Ui.dp(4));
        }
    }

    // ------------------------------------------------------------------ generic glass dialog

    /** Wraps content in the shared glass card with scrim, fade/scale entrance and back close. */
    public static Dialog show(Context c, View content, boolean outsideDismiss) {
        final Dialog d = new Dialog(c, android.R.style.Theme_Translucent_NoTitleBar);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameRoot root = new FrameRoot(c);
        root.setBackgroundColor(Ui.SCRIM);

        final FrameCard card = new FrameCard(c);
        card.setBackground(Ui.glassStrong(28));
        card.setClickable(true);
        Ui.pad(card, 20, 20, 20, 18);

        MaxScroll sc = new MaxScroll(c, Math.round(Ui.screenHeight() * 0.68f));
        sc.setFillViewport(false);
        sc.addView(content, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(sc, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int width = Math.min(Ui.dp(440), Ui.screenWidth() - Ui.dp(36));
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(card, lp);
        root.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (outsideDismiss) d.dismiss();
            }
        });

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setDimAmount(0f);
        }
        d.setCanceledOnTouchOutside(false);
        d.setCancelable(true);
        d.show();

        card.setAlpha(0f);
        card.setScaleX(0.93f);
        card.setScaleY(0.93f);
        card.setTranslationY(Ui.dp(16));
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0)
                .setDuration(230).setInterpolator(new DecelerateInterpolator(1.8f)).start();
        return d;
    }

    private static final class FrameRoot extends android.widget.FrameLayout {
        FrameRoot(Context c) { super(c); }
    }

    private static final class FrameCard extends android.widget.FrameLayout {
        FrameCard(Context c) { super(c); }
    }

    // ------------------------------------------------------------------ dialogs

    public static void prompt(Context c, String title, String initial, boolean multiline,
                              final OnText cb) {
        final Dialog[] holder = new Dialog[1];
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.bold(c, title, 17, Ui.ACCENT_LIGHT));

        final EditText et = new EditText(c);
        et.setText(initial == null ? "" : initial);
        et.setSingleLine(!multiline);
        et.setTextColor(Ui.TEXT);
        et.setHintTextColor(Ui.DIM);
        et.setHint("请输入");
        et.setTextSize(15);
        et.setInputType(InputType.TYPE_CLASS_TEXT
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        et.setBackground(Ui.glassInput(16));
        et.setHighlightColor(Ui.alpha(Ui.ACCENT, 90));
        Ui.pad(et, 14, 12, 14, 12);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = Ui.dp(14);
        box.addView(et, ep);

        LinearLayout actions = actionsRow(c);
        TextView cancel = Ui.pill(c, "取消", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                holder[0].dismiss();
            }
        });
        TextView ok = Ui.pill(c, "确定", true);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                holder[0].dismiss();
                cb.on(et.getText().toString());
            }
        });
        actions.addView(cancel);
        actions.addView(spacer(c));
        actions.addView(ok);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Ui.dp(18);
        box.addView(actions, ap);
        holder[0] = show(c, box, true);
    }

    public static void confirm(Context c, String title, String msg, final Runnable ok) {
        confirm(c, title, msg, "确定", "取消", ok);
    }

    public static void confirm(Context c, String title, String msg, String positive,
                               String negative, final Runnable ok) {
        final Dialog[] holder = new Dialog[1];
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.bold(c, title, 17, Ui.ACCENT_LIGHT));
        TextView body = Ui.text(c, msg, 14, Ui.TEXT);
        body.setLineSpacing(Ui.dp(3), 1f);
        body.setAlpha(0.88f);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(12);
        box.addView(body, bp);

        LinearLayout actions = actionsRow(c);
        TextView cancel = Ui.pill(c, negative, false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                holder[0].dismiss();
            }
        });
        TextView okBtn = Ui.pill(c, positive, true);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                holder[0].dismiss();
                ok.run();
            }
        });
        actions.addView(cancel);
        actions.addView(spacer(c));
        actions.addView(okBtn);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Ui.dp(18);
        box.addView(actions, ap);
        holder[0] = show(c, box, true);
    }

    public static void choice(Context c, String title, String[] items, final OnIndex cb) {
        choiceChecked(c, title, items, -1, cb);
    }

    public static void choiceChecked(Context c, String title, String[] items, int checked,
                                     final OnIndex cb) {
        showChoice(c, title, items, checked, cb, null);
    }

    public static void choiceCancelable(Context c, String title, String[] items,
                                        final OnIndex cb, final Runnable onCancel) {
        showChoice(c, title, items, -1, cb, onCancel);
    }

    private static void showChoice(Context c, String title, String[] items, int checked,
                                   final OnIndex cb, final Runnable onCancel) {
        final Dialog[] holder = new Dialog[1];
        final boolean[] resolved = { false };
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.bold(c, title, 17, Ui.ACCENT_LIGHT));
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean on = i == checked;
            TextView row = Ui.text(c, items[i], 15, on ? Ui.ON_ACCENT : Ui.TEXT);
            row.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(row, 16, 13, 16, 13);
            row.setBackground(Ui.chipBg(on, 14));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    resolved[0] = true;
                    holder[0].dismiss();
                    cb.on(idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = i == 0 ? Ui.dp(14) : Ui.dp(8);
            box.addView(row, lp);
        }
        LinearLayout actions = actionsRow(c);
        TextView cancel = Ui.pill(c, "取消", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                resolved[0] = true;
                holder[0].dismiss();
                if (onCancel != null) onCancel.run();
            }
        });
        actions.addView(spacer(c));
        actions.addView(cancel);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Ui.dp(16);
        box.addView(actions, ap);
        holder[0] = show(c, box, true);
        if (onCancel != null) {
            // Back key or a tap outside dismisses the dialog without a selection: treat that the
            // same as Cancel so a caller like ShareAct does not leave an empty window behind.
            holder[0].setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(android.content.DialogInterface d) {
                    if (!resolved[0]) {
                        resolved[0] = true;
                        onCancel.run();
                    }
                }
            });
        }
    }

    public static void info(Context c, String title, String msg) {
        final Dialog[] holder = new Dialog[1];
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.bold(c, title, 17, Ui.ACCENT_LIGHT));
        TextView body = Ui.text(c, msg, 14, Ui.TEXT);
        body.setLineSpacing(Ui.dp(3), 1f);
        body.setAlpha(0.88f);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(12);
        box.addView(body, bp);
        LinearLayout actions = actionsRow(c);
        TextView ok = Ui.pill(c, "知道了", true);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                holder[0].dismiss();
            }
        });
        actions.addView(spacer(c));
        actions.addView(ok);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Ui.dp(18);
        box.addView(actions, ap);
        holder[0] = show(c, box, true);
    }

    // ------------------------------------------------------------------ list panels

    /** Rounded glass panel used by the playlist / queue sheets. */
    public static LinearLayout panel(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setBackground(Ui.glassStrong(24));
        return v;
    }

    public static ScrollView scroller(Context c, View child) {
        ScrollView s = new ScrollView(c);
        s.setFillViewport(true);
        s.addView(child);
        return s;
    }

    private static LinearLayout actionsRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private static View spacer(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    /** ScrollView capped to a fraction of the screen so tall dialogs stay reachable. */
    static final class MaxScroll extends ScrollView {
        private final int cap;

        MaxScroll(Context c, int capPx) {
            super(c);
            this.cap = Math.max(capPx, Ui.dp(160));
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int available = MeasureSpec.getSize(heightSpec);
            int limit = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                    ? cap : Math.min(cap, available > 0 ? available : cap);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
        }
    }
}
