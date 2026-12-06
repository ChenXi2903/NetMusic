package chenxi.netmusic.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Version check against the public repository. The repo keeps a one-line {@code version.txt} on the
 * default branch, so the check costs a single small GET and needs no API token or rate-limit budget.
 */
public final class Update {

    /** Owner/repo of the public source; also used by the About row. */
    public static final String OWNER = "ChenXi2903";
    public static final String REPO = "NetMusic";
    public static final String PROJECT_URL = "https://github.com/" + OWNER + "/" + REPO;

    private static final String VERSION_URL =
            "https://raw.githubusercontent.com/" + OWNER + "/" + REPO + "/main/version.txt";
    /** Hard budget for the whole check: 开发指令 §3.3 asks for an answer within five seconds. */
    private static final int TIMEOUT_MS = 5000;

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private Update() { }

    public interface Result {
        /** @param latest null when the network or the file failed. */
        void done(String latest, boolean newer);
    }

    public static String localVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    public static void check(final Context ctx, final Result cb) {
        // A slow DNS or a half-open socket can outlive both timeouts; the watchdog guarantees the
        // caller always hears back within the promised five seconds.
        final java.util.concurrent.atomic.AtomicBoolean answered =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable watchdog = new Runnable() {
            @Override
            public void run() {
                if (!answered.compareAndSet(false, true)) return;
                Logs.b("update: check timed out");
                if (cb != null) cb.done(null, false);
            }
        };
        UI.postDelayed(watchdog, TIMEOUT_MS + 200);

        new Thread(new Runnable() {
            @Override
            public void run() {
                String latest = null;
                try {
                    latest = fetch(VERSION_URL);
                } catch (Exception e) {
                    Logs.b("update: check failed (" + e.getClass().getSimpleName() + ")");
                }
                final String got = latest;
                final boolean newer = got != null && compare(got, localVersion(ctx)) > 0;
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        UI.removeCallbacks(watchdog);
                        if (!answered.compareAndSet(false, true)) return;   // watchdog already spoke
                        Logs.b("update: check ok (remote " + got + ", newer=" + newer + ")");
                        if (cb != null) cb.done(got, newer);
                    }
                });
            }
        }, "update").start();
    }

    /** @return the first non-empty line, trimmed; null when nothing usable came back. */
    private static String fetch(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setRequestProperty("User-Agent", "NetMusic-App");
        try {
            int code = c.getResponseCode();
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    // Editors and Windows clients like to prepend a BOM; without stripping it the
                    // value becomes "\uFEFF1.7" and the comparison silently reports "up to date".
                    String t = line.replace("\uFEFF", "").trim();
                    if (t.length() > 0 && t.charAt(0) != '#') return t;
                }
            } finally {
                r.close();
            }
            return null;
        } finally {
            c.disconnect();
        }
    }

    /** Numeric segment compare so "1.10" beats "1.9"; missing segments count as zero. */
    static int compare(String a, String b) {
        return compareNumeric(split(a), split(b));
    }

    private static String[] split(String v) {
        String s = v == null ? "" : v.trim();
        // Drop a leading "v" and any suffix such as "-beta".
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int cut = s.indexOf('-');
        if (cut > 0) s = s.substring(0, cut);
        String[] parts = s.split("\\.");
        String[] out = new String[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String d = parts[i].replaceAll("[^0-9]", "");
            out[i] = d.length() == 0 ? "0" : d;
        }
        String[] nums = new String[out.length];
        for (int i = 0; i < out.length; i++) {
            try {
                nums[i] = String.valueOf(Integer.parseInt(out[i]));
            } catch (NumberFormatException e) {
                nums[i] = "0";
            }
        }
        return nums;
    }

    /** Numeric strings compare wrongly as text, so this converts back to ints for compare(). */
    static int compareNumeric(String[] a, String[] b) {
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int va = i < a.length ? Integer.parseInt(a[i]) : 0;
            int vb = i < b.length ? Integer.parseInt(b[i]) : 0;
            if (va != vb) return va > vb ? 1 : -1;
        }
        return 0;
    }
}
