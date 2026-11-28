package chenxi.netmusic.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

/** Small dialogs / popup menus in the dark NetEase-ish style. */
public final class Sheets {

    public interface OnText {
        void on(String text);
    }

    public interface OnIndex {
        void on(int index);
    }

    private Sheets() { }

    /**
     * Drop-down menu that never gets clipped by the screen edge: the height is capped by the room
     * actually available on the chosen side (below the anchor, or above it when the bottom is
     * already occupied), and the item list scrolls when it does not fit.
     */
    public static void menu(Context c, View anchor, String[] items, final OnIndex cb) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.round(Ui.CARD2, 14));
        Ui.pad(box, 6);

        int width = Ui.dp(196);
        int rowHeight = Ui.dp(44);
        int wanted = items.length * rowHeight + Ui.dp(12);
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
        pw.setElevation(Ui.dp(8));

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            TextView t = Ui.text(c, items[i], 16, Ui.TEXT);
            Ui.pad(t, 14, 11, 14, 11);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pw.dismiss();
                    cb.on(idx);
                }
            });
            box.addView(t);
        }

        // Right-align with the anchor, then clamp so the popup never leaves the screen.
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

    public static void sheet(Context c, View content, int heightRatio) {
        // reserved for future bottom sheets
    }

    public static void prompt(Context c, String title, String initial, boolean multiline,
                              final OnText cb) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        Ui.pad(box, 20);
        final EditText et = new EditText(c);
        et.setText(initial == null ? "" : initial);
        et.setSingleLine(!multiline);
        et.setTextColor(Ui.TEXT);
        et.setHintTextColor(Ui.DIM);
        et.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        box.addView(et);

        AlertDialog d = new AlertDialog.Builder(c, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        cb.on(et.getText().toString());
                    }
                })
                .setNegativeButton("取消", null)
                .create();
        d.show();
    }

    public static void confirm(Context c, String title, String msg, final Runnable ok) {
        new AlertDialog.Builder(c, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        ok.run();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public static void choice(Context c, String title, String[] items, final OnIndex cb) {
        new AlertDialog.Builder(c, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        cb.on(which);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public static void info(Context c, String title, String msg) {
        new AlertDialog.Builder(c, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("知道了", null)
                .show();
    }

    /** Rounded dark panel used by the playlist chooser and the song list sheet. */
    public static LinearLayout panel(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setBackground(Ui.round(Ui.CARD, 18));
        return v;
    }

    public static ScrollView scroller(Context c, View child) {
        ScrollView s = new ScrollView(c);
        s.setFillViewport(true);
        s.addView(child);
        return s;
    }
}
