package chenxi.netmusic.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Long running work (imports, exports, storage migration) reports progress in the notification
 * shade instead of a modal dialog, so the user keeps the whole UI while files are copied.
 *
 * <p>All methods are safe to call from a background thread; notification updates are throttled and
 * marshalled onto the main thread. When notifications are not permitted the calls become no-ops, so
 * callers never have to check anything.
 */
public final class Tasks {

    private static final String CHANNEL = "tasks";
    private static final int NOTIF_ID = 41;
    private static final long THROTTLE_MS = 250;

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static volatile String title;
    private static volatile String text;
    private static volatile int done;
    private static volatile int total;
    private static volatile long lastPost;

    private Tasks() { }

    /** Starts (or restarts) the progress notification. */
    public static void begin(Context ctx, String headline) {
        title = headline;
        text = "准备中…";
        done = 0;
        total = 0;
        lastPost = 0;
        post(ctx, true);
    }

    /** Updates the headline text and, when {@code total > 0}, the determinate bar. */
    public static void progress(String message, int finished, int count) {
        text = message;
        if (count > 0) {
            done = Math.max(0, finished);
            total = count;
        }
        Context ctx = Paths.ctx();
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        if (now - lastPost < THROTTLE_MS) return;
        lastPost = now;
        post(ctx, false);
    }

    /** Removes the notification; {@code finalText} is only used for logging. */
    public static void finish(String finalText) {
        Context ctx = Paths.ctx();
        if (ctx != null) {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                try {
                    nm.cancel(NOTIF_ID);
                } catch (Exception e) {
                    Logs.b("task: cancel notification failed (" + e.getClass().getSimpleName() + ")");
                }
            }
        }
        Logs.b("task done: " + title + (finalText == null ? "" : " — " + finalText));
        title = null;
        text = null;
        done = 0;
        total = 0;
    }

    /** True while a task notification is showing. */
    public static boolean running() { return title != null; }

    public static String title() { return title; }

    private static void post(final Context ctx, boolean immediate) {
        Runnable r = new Runnable() {
            @Override
            public void run() {
                publish(ctx);
            }
        };
        if (immediate) UI.post(r);
        else UI.post(r);
    }

    private static void publish(Context ctx) {
        if (title == null) return;
        try {
            NotificationManager nm =
                    (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel existing = nm.getNotificationChannel(CHANNEL);
                if (existing == null) {
                    NotificationChannel ch = new NotificationChannel(
                            CHANNEL, "后台进度", NotificationManager.IMPORTANCE_HIGH);
                    ch.setDescription("导入、导出与存储迁移的实时进度（焦点通知）");
                    ch.setShowBadge(false);
                    ch.setSound(null, null);
                    ch.enableVibration(false);
                    ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                    nm.createNotificationChannel(ch);
                }
            }
            Intent open = new Intent(ctx, Main.class);
            open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            open.putExtra("tab", Main.TAB_PLAY);
            int flags = Build.VERSION.SDK_INT >= 23
                    ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getActivity(ctx, 0, open, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CHANNEL)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_sys_download);
            b.setColor(Ui.ACCENT);
            b.setContentTitle(title);
            String t = text == null ? "" : text;
            if (total > 0) {
                int pct = Math.max(0, Math.min(100, (int) (done * 100L / total)));
                t = t + " · " + pct + "%";
            }
            b.setContentText(t);
            b.setContentIntent(pi);
            b.setOngoing(true);
            b.setOnlyAlertOnce(true);
            b.setVisibility(Notification.VISIBILITY_PUBLIC);
            b.setCategory(Notification.CATEGORY_PROGRESS);
            if (total > 0) b.setProgress(total, done, false);
            else b.setProgress(0, 0, true);
            // High-importance channel gives a silent heads-up when the screen is on. No
            // full-screen intent: a progress notification must never wake the screen or launch
            // the app over whatever the user is doing.
            nm.notify(NOTIF_ID, b.build());
        } catch (Exception e) {
            Logs.b("task: notify failed (" + e.getClass().getSimpleName() + ")");
        }
    }
}
