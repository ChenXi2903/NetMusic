package chenxi.netmusic.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Whole-app backup: every playlist (audio files and .nmink pointers), the two cache files and the
 * small preference set, packed into one zip the user can share out and bring back later.
 *
 * <p>Media is stored, not deflated: flac/mp3 are already compressed, so deflating only burns CPU.
 */
public final class Backup {

    private static final String DIR_PLAYLISTS = "playlists";
    private static final String DIR_CACHE = "cache";
    /** Playlist cover images live next to the caches, under their own directory name. */
    private static final String PLC_OVERS = "plcovers";
    private static final String FILE_META = "backup.txt";
    private static final String FILE_PREFS = "prefs.txt";

    private static final String[] PREF_KEYS = { "log_level", "extra_ext", "mode" };

    private Backup() { }

    public static File exportDir() {
        File d = new File(Paths.ctx().getFilesDir(), "exports");
        Paths.mk(d);
        return d;
    }

    /** Builds a zip and returns it; caller owns the file and should share or delete it. */
    public static File exportZip(Context ctx) throws IOException {
        Paths.ensureLayout();
        File dir = exportDir();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File out = new File(dir, "NetMusic-backup-" + stamp + ".zip");

        ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)));
        // Level 0 keeps the single write pass (no CRC pre-pass as STORED would need) while skipping
        // deflate work on media that is already compressed.
        zip.setLevel(0);
        int files = 0;
        try {
            zip.putNextEntry(new ZipEntry(FILE_META));
            writeText(zip, "app=NetMusic+\npackage=" + ctx.getPackageName()
                    + "\nversion=" + versionName(ctx)
                    + "\ncreated=" + stamp + "\n");
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry(FILE_PREFS));
            writeText(zip, prefsText());
            zip.closeEntry();

            files += addTree(zip, Paths.playlistsDir(), DIR_PLAYLISTS);
            files += addTree(zip, Paths.coversDir(), DIR_CACHE + "/covers");
            files += addTree(zip, new File(Paths.cacheDir(), PLC_OVERS), DIR_CACHE + "/" + PLC_OVERS);
            files += addFile(zip, Paths.metaFile(), DIR_CACHE + "/meta.json");
            files += addFile(zip, Paths.orderFile(), DIR_CACHE + "/order.json");
        } finally {
            zip.close();
        }
        Logs.b("backup: exported " + out.getName() + " files=" + files + " bytes=" + out.length());
        return out;
    }

    /**
     * Restores a backup zip on top of what is already installed. Existing files are overwritten by
     * their backup counterparts; files that only exist locally are kept, so an import never wipes
     * music the user imported after the backup was taken.
     */
    public static int importZip(Context ctx, Uri uri) throws IOException {
        Paths.ensureLayout();
        InputStream raw = ctx.getContentResolver().openInputStream(uri);
        if (raw == null) throw new IOException("cannot open backup");

        int restored = 0;
        boolean marker = false;
        ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw));
        try {
            ZipEntry e;
            byte[] buf = new byte[64 * 1024];
            while ((e = zip.getNextEntry()) != null) {
                String name = e.getName();
                if (e.isDirectory()) continue;
                if (FILE_META.equals(name)) {
                    marker = true;
                } else if (FILE_PREFS.equals(name)) {
                    applyPrefs(readText(zip));
                } else if (name.startsWith(DIR_PLAYLISTS + "/")) {
                    File target = safeTarget(Paths.playlistsDir(), name.substring(DIR_PLAYLISTS.length() + 1));
                    if (target != null && copyTo(zip, target, buf)) restored++;
                } else if (name.startsWith(DIR_CACHE + "/covers/")) {
                    File target = safeTarget(Paths.coversDir(), name.substring((DIR_CACHE + "/covers/").length()));
                    if (target != null) copyTo(zip, target, buf);
                } else if (name.startsWith(DIR_CACHE + "/" + PLC_OVERS + "/")) {
                    File target = safeTarget(new File(Paths.cacheDir(), PLC_OVERS),
                            name.substring((DIR_CACHE + "/" + PLC_OVERS + "/").length()));
                    if (target != null) copyTo(zip, target, buf);
                } else if ((DIR_CACHE + "/meta.json").equals(name)) {
                    copyTo(zip, Paths.metaFile(), buf);
                } else if ((DIR_CACHE + "/order.json").equals(name)) {
                    copyTo(zip, Paths.orderFile(), buf);
                }
                // Anything else (backup.txt, unknown entries) is informational only.
            }
        } finally {
            zip.close();
        }
        if (!marker) {
            // A zip without backup.txt is some other archive: better to fail loudly than to
            // half-import random files into the playlist tree.
            throw new IOException("not a NetMusic backup");
        }
        Logs.b("backup: imported " + restored + " file(s)");
        return restored;
    }

    /** Deletes earlier exports so the folder cannot grow without bound. */
    public static void pruneExports(int keep) {
        File[] all = exportDir().listFiles();
        if (all == null || all.length <= keep) return;
        java.util.Arrays.sort(all, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        for (int i = keep; i < all.length; i++) {
            if (all[i].isFile() && !all[i].delete()) {
                Logs.b("backup: could not delete " + all[i].getName());
            }
        }
    }

    // ---------- zip helpers ----------

    private static int addTree(ZipOutputStream zip, File dir, String prefix) throws IOException {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] kids = dir.listFiles();
        if (kids == null) return 0;
        int n = 0;
        for (File f : kids) {
            String name = prefix + "/" + f.getName();
            if (f.isDirectory()) {
                n += addTree(zip, f, name);
            } else if (f.isFile()) {
                try {
                    n += addFile(zip, f, name);
                } catch (IOException e) {
                    // A file can vanish while the export runs (delete, rename, rescan).
                    Logs.b("backup: skipped " + name + " (" + e.getClass().getSimpleName() + ")");
                }
            }
        }
        return n;
    }

    private static int addFile(ZipOutputStream zip, File f, String entryName) throws IOException {
        if (f == null || !f.isFile()) return 0;
        zip.putNextEntry(new ZipEntry(entryName));
        InputStream in = new BufferedInputStream(new FileInputStream(f));
        try {
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) zip.write(buf, 0, r);
        } finally {
            in.close();
        }
        zip.closeEntry();
        return 1;
    }

    /** Rejects "../" escapes and absolute paths coming out of the zip. */
    private static File safeTarget(File base, String relative) {
        if (relative == null || relative.length() == 0) return null;
        if (relative.indexOf('\0') >= 0) return null;
        String[] parts = relative.split("/");
        File cur = base;
        for (String p : parts) {
            if (p.length() == 0 || ".".equals(p) || "..".equals(p)) return null;
            cur = new File(cur, p);
        }
        String root;
        String path;
        try {
            root = base.getCanonicalPath();
            path = cur.getCanonicalPath();
        } catch (IOException e) {
            return null;
        }
        if (!path.equals(root) && !path.startsWith(root + File.separator)) return null;
        return cur;
    }

    private static boolean copyTo(InputStream in, File target, byte[] buf) throws IOException {
        File parent = target.getParentFile();
        if (parent != null) Paths.mk(parent);
        File tmp = new File(target.getAbsolutePath() + ".part");
        OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp));
        try {
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        } finally {
            out.close();
        }
        if (target.isFile() && !target.delete()) {
            Logs.b("backup: cannot replace " + target.getName());
        }
        if (!tmp.renameTo(target)) {
            Logs.b("backup: cannot move " + target.getName());
            tmp.delete();
            return false;
        }
        return true;
    }

    private static void writeText(ZipOutputStream zip, String s) throws IOException {
        zip.write(s.getBytes("UTF-8"));
    }

    private static String readText(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        int total = 0;
        while ((r = in.read(buf)) > 0) {
            total += r;
            if (total > 256 * 1024) break;
            bos.write(buf, 0, r);
        }
        return new String(bos.toByteArray(), "UTF-8");
    }

    // ---------- preferences ----------

    private static String prefsText() {
        SharedPreferences p = Paths.prefs();
        StringBuilder sb = new StringBuilder();
        for (String k : PREF_KEYS) {
            Object v = p.getAll().get(k);
            if (v == null) continue;
            sb.append(k).append('=').append(String.valueOf(v)).append('\n');
        }
        return sb.toString();
    }

    private static void applyPrefs(String text) {
        if (text == null) return;
        SharedPreferences.Editor ed = Paths.prefs().edit();
        for (String line : text.split("\n")) {
            int i = line.indexOf('=');
            if (i <= 0) continue;
            String k = line.substring(0, i).trim();
            String v = line.substring(i + 1).trim();
            if ("log_level".equals(k)) {
                try {
                    ed.putInt(k, Integer.parseInt(v));
                } catch (NumberFormatException ignored) { }
            } else if ("mode".equals(k)) {
                try {
                    ed.putInt(k, Integer.parseInt(v));
                } catch (NumberFormatException ignored) { }
            } else if ("extra_ext".equals(k)) {
                ed.putString(k, v);
            }
        }
        ed.apply();
    }

    private static String versionName(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
