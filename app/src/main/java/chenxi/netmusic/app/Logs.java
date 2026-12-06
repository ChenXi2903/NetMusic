package chenxi.netmusic.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Two tier, opt in file logger.
 * 基础 writes milestones to logs/basic.log, 所有 adds per file detail to logs/verbose.log.
 * Nothing is written while the level is OFF.
 */
public final class Logs {

    public static final int OFF = 0;
    public static final int BASIC = 1;
    public static final int ALL = 2;

    private static final long MAX_BYTES = 256L * 1024L;
    private static final Object LOCK = new Object();
    private static Context app;
    private static volatile int level = OFF;

    private Logs() { }

    public static void init(Context c) {
        app = c.getApplicationContext();
        try {
            level = Paths.prefs().getInt("log_level", OFF);
        } catch (Exception ignored) {
            level = OFF;
        }
    }

    public static int level() {
        return level;
    }

    public static void setLevel(int l) {
        level = l;
        Paths.prefs().edit().putInt("log_level", l).apply();
    }

    public static String levelName() {
        if (level == ALL) return "所有";
        if (level == BASIC) return "基础";
        return "关闭";
    }

    public static File dir() {
        if (app == null) return null;
        File d = new File(app.getFilesDir(), "logs");
        if (!d.isDirectory() && !d.mkdirs()) return null;
        return d;
    }

    public static File basicFile() {
        File d = dir();
        return d == null ? null : new File(d, "basic.log");
    }

    /** Crash traces land here even when logging is off, so the row always has a target. */
    public static File crashFile() {
        File d = dir();
        return d == null ? null : new File(d, "crash.log");
    }
    public static File verboseFile() {
        File d = dir();
        return d == null ? null : new File(d, "verbose.log");
    }

    /** Milestone line: written when the level is 基础 or 所有. */
    public static void b(String msg) {
        if (level >= BASIC) append("basic.log", msg);
    }

    /** Detail line: written only when the level is 所有. */
    public static void v(String msg) {
        if (level >= ALL) append("verbose.log", msg);
    }

    public static void e(String where, Throwable t) {
        if (level == OFF) return;
        String head = where + " FAILED: "
                + (t == null ? "unknown" : (t.getClass().getSimpleName() + ": " + t.getMessage()));
        if (level >= BASIC) append("basic.log", head);
        if (level >= ALL && t != null) {
            StringBuilder sb = new StringBuilder(head);
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < st.length && i < 12; i++) {
                sb.append("\n    at ").append(st[i].toString());
            }
            append("verbose.log", sb.toString());
        }
    }

    /**
     * A crash trace is written even when logging is OFF: it is the only record of why the process
     * died, and without it a user report is unactionable. Everything else stays opt in.
     */
    public static void crash(String where, Throwable t) {
        StringBuilder sb = new StringBuilder(where)
                .append(" CRASH: ")
                .append(t == null ? "unknown" : (t.getClass().getName() + ": " + t.getMessage()));
        if (t != null) {
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < st.length && i < 24; i++) sb.append("\n    at ").append(st[i].toString());
            Throwable cause = t.getCause();
            if (cause != null) sb.append("\n    caused by ").append(cause);
        }
        append("crash.log", sb.toString());
    }

    private static void append(String name, String msg) {
        if (app == null) return;
        synchronized (LOCK) {
            File d = dir();
            if (d == null) return;
            try {
                File f = new File(d, name);
                if (f.length() > MAX_BYTES) {
                    File old = new File(d, name + ".1");
                    if (old.exists()) old.delete();
                    f.renameTo(old);
                    f = new File(d, name);
                }
                FileOutputStream out = new FileOutputStream(f, true);
                try {
                    String line = stamp() + "  " + msg + "\n";
                    out.write(line.getBytes("UTF-8"));
                } finally {
                    out.close();
                }
            } catch (Exception ignored) {
                // logging must never break playback
            }
        }
    }

    private static String stamp() {
        return new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
    }
}
