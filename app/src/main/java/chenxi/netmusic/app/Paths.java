package chenxi.netmusic.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Storage layout, name rules, supported formats. All data lives in the app private dir. */
public final class Paths {

    /** Default playlist (visible name / directory name). */
    public static final String DIR_IMPORTED = "app_song_list";
    public static final String NAME_IMPORTED = "已导入歌曲";
    public static final String DIR_LIKE = "app_default_like";
    public static final String NAME_LIKE = "红心歌单";

    /** Max user playlists, default ones excluded. */
    public static final int MAX_PLAYLISTS = 150;
    /** Max length of a playlist display name. */
    public static final int MAX_NAME_LEN = 60;

    // Playable as-is by MediaPlayer. wma / ape / wv are deliberately absent: MediaPlayer has no
    // decoder for them on any supported device, so importing them only produced dead rows.
    private static final String[] BASE_AUDIO = { "mp3", "wav", "flac", "m4a", "aac", "ogg", "opus", "amr", "mka" };

    /**
     * Formats only the FFmpeg build can decode. MediaPlayer has no decoder for any of them, so they
     * are imported only when the software engine is present, and then played by it directly.
     */
    private static final String[] SOFT_AUDIO = { "ape", "wv", "wma" };

    public static boolean softOnly(String ext) {
        String e = ext.toLowerCase(Locale.US);
        for (String s : SOFT_AUDIO) if (s.equals(e)) return true;
        return false;
    }
    /** Encrypted containers: accepted on import, converted to mp3/m4a before they hit a playlist. */
    private static final String[] ENCRYPTED = {
            "ncm",
            // QMCv1: fixed table, decodable on device.
            "qmc0", "qmc2", "qmc3", "qmc6", "qmcflac", "qmcogg",
            // QMCv2 / KuGou: need a desktop player to recover the key, recognised only.
            "mflac", "mflac0", "mflach", "mgg", "mgg0", "mgg1", "mggl",
            "kgm", "kgma", "kgmflac", "kgg", "vpr", "kwm",
    };
    private static final String[] BASE_VIDEO = { "mp4", "m4v", "mkv", "avi", "mov", "3gp", "webm", "flv", "ts" };

    /** Name of the folder created inside the user-chosen directory. */
    public static final String DIR_BASE = "NetMusic+";
    /** SharedPreferences key holding the user-chosen storage directory ("" = private). */
    public static final String PREF_ROOT = "storage_root";

    private static Context app;
    private static File playlists;
    private static File cache;
    private static File covers;
    private static File tmp;
    private static File base;

    private Paths() { }

    /**
     * Resolves every storage path. Called from {@link App#onCreate()} and again after the user
     * changes the storage location, so everything downstream sees one consistent set of roots.
     */
    public static void init(Context c) {
        app = c.getApplicationContext();
        base = externalBase();
        File root = base != null ? base : app.getFilesDir();
        playlists = new File(root, "playlists");
        cache = new File(root, "cache");
        covers = new File(cache, "covers");
        tmp = new File(app.getCacheDir(), "work");
    }

    /** @return the user-chosen base directory ({@code <chosen>/NetMusic+}) or null for private storage. */
    private static File externalBase() {
        String chosen = prefs().getString(PREF_ROOT, "");
        if (chosen == null || chosen.length() == 0) return null;
        return new File(chosen, DIR_BASE);
    }

    /** Storage root currently in use (private files dir when nothing was chosen). */
    public static File storageBase() {
        return base != null ? base : app.getFilesDir();
    }

    /** True when songs live outside the app's private directory. */
    public static boolean isExternalStorage() { return base != null; }

    /** The private-directory variant of a storage sub-folder, used by the migration. */
    public static File privateSub(String name) { return new File(app.getFilesDir(), name); }

    public static Context ctx() { return app; }

    public static File playlistsDir() { return playlists; }
    public static File cacheDir() { return cache; }
    public static File coversDir() { return covers; }
    public static File workDir() { return tmp; }
    public static File metaFile() { return new File(cache, "meta.json"); }
    public static File orderFile() { return new File(cache, "order.json"); }

    public static SharedPreferences prefs() { return app.getSharedPreferences("netmusic", Context.MODE_PRIVATE); }

    public static void ensureLayout() {
        mk(playlists);
        mk(new File(playlists, DIR_IMPORTED));
        mk(new File(playlists, DIR_LIKE));
        mk(cache);
        mk(tmp);
        // cache/covers is deliberately NOT created: per-song art lives inside each audio file now,
        // and only Migration reads that folder to clean up copies made by older versions.
    }

    public static void mk(File d) {
        if (!d.exists()) d.mkdirs();
    }

    public static boolean isSystemDir(String key) {
        return DIR_IMPORTED.equals(key) || DIR_LIKE.equals(key);
    }

    public static File dirOf(String key) { return new File(playlists, key); }

    public static String displayOf(String key) {
        if (DIR_IMPORTED.equals(key)) return NAME_IMPORTED;
        if (DIR_LIKE.equals(key)) return NAME_LIKE;
        if (key.length() >= 2 && key.startsWith("_") && key.endsWith("_")) return key.substring(1, key.length() - 1);
        return key;
    }

    public static String keyOf(String display) { return "_" + display + "_"; }

    /** Audio + video extensions accepted on import / scan. */
    public static List<String> supported() {
        List<String> out = new ArrayList<>();
        out.addAll(Arrays.asList(BASE_AUDIO));
        if (Engines.softAvailable()) out.addAll(Arrays.asList(SOFT_AUDIO));
        out.addAll(Arrays.asList(BASE_VIDEO));
        String extra = prefs().getString("extra_ext", "");
        if (extra != null && extra.length() > 0) out.add(extra.toLowerCase(Locale.US));
        return out;
    }

    public static boolean isVideo(String ext) { return Arrays.asList(BASE_VIDEO).contains(ext.toLowerCase(Locale.US)); }

    public static String extOf(String name) {
        int i = name.lastIndexOf('.');
        if (i < 0 || i == name.length() - 1) return "";
        return name.substring(i + 1).toLowerCase(Locale.US);
    }

    public static String baseOf(String name) {
        int i = name.lastIndexOf('.');
        return i <= 0 ? name : name.substring(0, i);
    }

    /**
     * Splits "作曲者1 作曲者2 - 歌名" into {artist, title}.
     *
     * <p>NetEase Cloud Music (and a few other downloaders) name files that way: the composers,
     * then a hyphen padded with spaces on both sides, then the song name. The rule only fires on a
     * single " - " with something on both sides, so ordinary names like "A-B" or "Track - 01 - x"
     * stay untouched in the sense that the first separator wins and the rest stays with the title.
     *
     * @return {artist, title}, or null when the name does not follow that shape
     */
    public static String[] splitArtistTitle(String base) {
        if (base == null) return null;
        int at = base.indexOf(" - ");
        if (at <= 0 || at + 3 >= base.length()) return null;
        String artist = base.substring(0, at).trim();
        String title = base.substring(at + 3).trim();
        if (artist.length() == 0 || title.length() == 0) return null;
        return new String[] { artist, title };
    }

    /** Name-only check: a SAF document is a cursor row, not a file on disk. */
    public static boolean isSupportedName(String name) {
        if (name == null || name.length() == 0 || name.startsWith(".")) return false;
        String ext = extOf(name);
        if (ext.length() == 0) return false;
        if (supported().contains(ext)) return true;
        for (String e : ENCRYPTED) if (e.equals(ext)) return true;
        return false;
    }

    /** Encrypted container that the import pipeline must unpack. */
    public static boolean isEncrypted(String name) {
        String ext = extOf(name == null ? "" : name);
        for (String e : ENCRYPTED) if (e.equals(ext)) return true;
        return false;
    }

    public static boolean isSupported(File f) {
        return f != null && f.isFile() && isSupportedName(f.getName());
    }

    /**
     * A file the player can actually open. Encrypted containers (.ncm and friends) are
     * accepted on import because they get unpacked there, but if one ends up sitting in a
     * playlist directory it must not be listed as a song.
     */
    public static boolean isPlayable(File f) {
        return f != null && f.isFile() && isSupportedName(f.getName()) && !isEncrypted(f.getName());
    }

    /**
     * Reads the first bytes of a freshly copied file and reports what it really is.
     * A SAF display name is not trustworthy: providers hand out names without extensions, and a
     * user can rename anything. Content sniffing is what makes "the app does not recognise my
     * file" impossible for the formats we support.
     *
     * @return a lowercase extension, or null when the content is not a format we handle
     */
    /**
     * True for fragmented MP4 (the ".m4s" segments streamed by video sites). MediaPlayer opens such
     * a file but cannot seek inside it, so the seek bar and 上一曲/下一曲 behave randomly. The boxes
     * are plain ASCII, so the first 64 KB are enough to tell.
     */
    public static boolean isFragmentedMp4(File f) {
        if (f == null || !f.isFile() || f.length() < 16) return false;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            byte[] buf = new byte[64 * 1024];
            int n = raf.read(buf);
            for (int i = 0; i + 4 <= n; i++) {
                if (buf[i] == 'm' && buf[i + 1] == 'o' && buf[i + 2] == 'o' && buf[i + 3] == 'f') return true;
            }
            return false;
        } catch (Exception e) {
            Logs.b("paths: fragmented check failed (" + e.getClass().getSimpleName() + ")");
            return false;
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception e) { Logs.b("paths: close failed"); }
        }
    }
    public static String sniffExt(File f) {
        if (f == null || !f.isFile() || f.length() < 4) return null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            byte[] h = new byte[12];
            int n = raf.read(h);
            if (n < 4) return null;
            if (n >= 8 && h[0] == 'C' && h[1] == 'T' && h[2] == 'E' && h[3] == 'N'
                    && h[4] == 'F' && h[5] == 'D' && h[6] == 'A' && h[7] == 'M') return "ncm";
            if (h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C') return "flac";
            if (h[0] == 'O' && h[1] == 'g' && h[2] == 'g' && h[3] == 'S') return "ogg";
            if (h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F') return "wav";
            if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') return "mp3";
            if ((h[0] & 0xFF) == 0xFF && (h[1] & 0xE0) == 0xE0) return "mp3";
            if (n >= 8 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p') return "m4a";
            if ((h[0] & 0xFF) == 0x1A && (h[1] & 0xFF) == 0x45
                    && (h[2] & 0xFF) == 0xDF && (h[3] & 0xFF) == 0xA3) return "mka";
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception ignored) { }
        }
    }

    /**
     * Validates a user supplied playlist name. Returns the trimmed name, or null when rejected.
     * Rules: letters of any language, digits, Chinese chars, '-' and other half-width symbols,
     * but nothing that is illegal in a Linux file name, no path separators, no control chars,
     * no leading/trailing space or dot.
     */
    public static String sanitizeName(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() == 0 || s.length() > MAX_NAME_LEN) return null;
        if (s.startsWith(".") || s.endsWith(".")) return null;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ch == 0x7f) return null;
            switch (ch) {
                case '/': case '\\': case ':': case '*': case '?': case '"':
                case '<': case '>': case '|': case '\0':
                    return null;
                default:
                    break;
            }
        }
        return s;
    }

    /** Sanitizes a file base name used for imported songs. */
    public static String sanitizeFileName(String raw) {
        String s = raw == null ? "" : raw.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ch == 0x7f) continue;
            switch (ch) {
                case '/': case '\\': case ':': case '*': case '?': case '"':
                case '<': case '>': case '|': case '\0':
                    sb.append('_');
                    break;
                default:
                    sb.append(ch);
            }
        }
        String out = sb.toString().trim();
        if (out.length() == 0) out = "untitled";
        if (out.length() > 96) out = out.substring(0, 96);
        return out;
    }
}
