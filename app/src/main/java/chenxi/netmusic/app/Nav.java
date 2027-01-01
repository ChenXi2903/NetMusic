package chenxi.netmusic.app;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;

/**
 * Bounded in-app navigation history shared by the screens (Main tabs, Detail, Search, Help).
 *
 * <p>Every screen state is one entry; only the newest {@link #MAX_DEPTH} entries are kept and
 * older ones are discarded (and their Activity finished when it owns no retained state any
 * more). Back unwinds the history in reverse: a new Main instance showing the player steps back
 * to the Detail page it was opened from, then to the playlist tab, then the previous tab, and
 * only at the oldest retained layer does back leave the app — through an explicit second
 * confirmation that moves the task to the background ({@code moveTaskToBack}) instead of
 * finishing it, so playback keeps running.
 */
final class Nav {

    static final int MAX_DEPTH = 6;

    static final int KIND_MAIN = 0;
    static final int KIND_DETAIL = 1;
    static final int KIND_SEARCH = 2;
    static final int KIND_HELP = 3;

    static final class Entry {
        final Activity owner;
        final int kind;
        final int tab;

        Entry(Activity owner, int kind, int tab) {
            this.owner = owner;
            this.kind = kind;
            this.tab = tab;
        }
    }

    private static final ArrayList<Entry> stack = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private Nav() { }

    /** Records a newly shown screen state and drops the oldest ones above the depth cap. */
    static synchronized void push(Activity owner, int kind, int tab) {
        if (owner == null) return;
        stack.add(new Entry(owner, kind, tab));
        while (stack.size() > MAX_DEPTH) {
            Entry dropped = stack.remove(0);
            finishIfOrphaned(dropped.owner);
        }
        Logs.b("nav: push kind=" + kind + (kind == KIND_MAIN ? " tab=" + tab : "")
                + " depth=" + stack.size());
    }

    /**
     * Finishes an Activity only when none of its states is retained. Posted because this runs
     * while the new Activity is still inside onCreate()/startActivity().
     */
    private static void finishIfOrphaned(final Activity owner) {
        if (owner == null) return;
        for (Entry e : stack) {
            if (e.owner == owner) return;
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!owner.isFinishing() && !owner.isDestroyed()) {
                        Logs.b("nav: discarding oldest screen " + owner.getClass().getSimpleName());
                        owner.finish();
                    }
                } catch (Throwable t) {
                    Logs.b("nav: drop failed (" + t.getClass().getSimpleName() + ")");
                }
            }
        });
    }

    /** Called from Activity.onDestroy so a finished screen never lingers in the history. */
    static synchronized void removeOwner(Activity owner) {
        if (owner == null) return;
        for (int i = stack.size() - 1; i >= 0; i--) {
            if (stack.get(i).owner == owner) stack.remove(i);
        }
    }

    /**
     * Handles the system back button / predictive back gesture for a tracked screen.
     * Pops the current layer; if the previous layer belongs to the same Activity (a Main tab
     * history entry) that tab is restored in place, otherwise this Activity is finished so the
     * previous Activity below it in the task is revealed. At the oldest retained layer a
     * confirmation dialog is shown and, once confirmed, the task is sent to the background.
     */
    static void back(final Activity a) {
        if (a == null) return;
        Entry prev;
        synchronized (Nav.class) {
            if (stack.isEmpty()) {
                if (a.isTaskRoot()) confirmExit(a);
                else a.finish();
                return;
            }
            Entry top = stack.get(stack.size() - 1);
            if (top.owner != a) {
                if (a.isTaskRoot()) confirmExit(a);
                else a.finish();
                return;
            }
            if (stack.size() <= 1) {
                // Only the task root sits on the first layer. A non-root screen with no retained
                // history (process restored, or a lower screen was destroyed by the system) must
                // finish and reveal the activity underneath instead of trapping the user behind
                // the "return to home" dialog.
                if (a.isTaskRoot()) confirmExit(a);
                else a.finish();
                return;
            }
            stack.remove(stack.size() - 1);
            prev = stack.get(stack.size() - 1);
        }
        if (prev.owner == a) {
            if (a instanceof Main) ((Main) a).restoreTabFromHistory(prev.tab);
            return;
        }
        a.finish();
    }

    /** Second confirmation before a back press leaves the UI (playback stays alive). */
    private static void confirmExit(final Activity a) {
        Sheets.confirm(a, "返回桌面？",
                "只返回桌面，应用不会退出，播放会在后台继续。\n如需彻底结束应用，请在系统后台中将其移除。",
                "返回桌面", "取消", new Runnable() {
                    @Override
                    public void run() {
                        try {
                            a.moveTaskToBack(true);
                        } catch (Throwable t) {
                            Logs.b("nav: moveTaskToBack failed (" + t.getClass().getSimpleName() + ")");
                        }
                    }
                });
    }
}
