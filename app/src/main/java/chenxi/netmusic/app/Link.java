package chenxi.netmusic.app;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A play list entry that points at a song living in the shared library folder.
 *
 * <p>Every audio file is stored exactly once, inside the "已导入歌曲" directory. User playlists
 * and the heart list only hold tiny {@code .nmink} text files that reference it. Keeping the
 * pointer in a plain UTF-8 file (instead of a symbolic link) means the whole thing works on
 * filesystems without symlink support and stays readable with any text editor.
 *
 * <p>Format, one line of JSON:
 * <pre>{"v":1,"rel":"app_song_list/x.flac","t":"Title","a":"Artist","d":206586,"s":80416206,"m":1732800000000}</pre>
 * {@code rel} is the only field that matters for lookup; the rest is a snapshot so a playlist can
 * render before the library has finished rescanning. The snapshot is rewritten every time the
 * real song's tags are refreshed, see {@link Lib#syncLinks(Song)}.
 */
public final class Link {

    public static final String EXT = ".nmink";
    private static final int VERSION = 1;

    /** Path of the referenced song relative to the playlists root, '/'-separated. */
    public String rel;
    public String title;
    public String artist;
    public long durationMs;
    public long size;
    public long mtime;

    public static boolean isLink(File f) {
        return f != null && f.isFile() && f.getName().toLowerCase().endsWith(EXT);
    }

    /** File name for the pointer to {@code song} inside {@code dir}. */
    public static String nameFor(Song song) {
        String base = song == null || song.file == null
                ? "song" : Paths.sanitizeFileName(Paths.baseOf(song.file.getName()));
        if (base.length() == 0) base = "song";
        return base + EXT;
    }

    /** Reads a pointer file; returns null when it is not one or cannot be parsed. */
    public static Link read(File f) {
        if (f == null || !f.isFile()) return null;
        try {
            String text = new String(Lib.readAll(f), "UTF-8");
            Map<String, Object> m = Json.asObj(Json.parse(text));
            Link l = new Link();
            l.rel = Json.str(m, "rel", null);
            if (l.rel == null || l.rel.length() == 0) return null;
            l.title = Json.str(m, "t", null);
            l.artist = Json.str(m, "a", null);
            l.durationMs = Json.lng(m, "d", 0);
            l.size = Json.lng(m, "s", 0);
            l.mtime = Json.lng(m, "m", 0);
            return l;
        } catch (Exception e) {
            Logs.b("link: unreadable " + f.getName() + " (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    /**
     * Rewrites the pointer only when its content would actually change.
     *
     * <p>Scanning calls this for every song of every playlist, so skipping the identical case
     * keeps a full rescan from writing thousands of files that already say the right thing.
     */
    public static boolean writeIfChanged(File f, Song song) {
        if (f == null || song == null || song.rel == null) return false;
        Link old = read(f);
        if (old != null
                && song.rel.equals(old.rel)
                && eq(song.title, old.title)
                && eq(song.artist, old.artist)
                && song.durationMs == old.durationMs
                && song.size == old.size
                && song.mtime == old.mtime) {
            return true;
        }
        return write(f, song);
    }

    private static boolean eq(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        return a.equals(b);
    }

    /** Writes (or rewrites) the pointer to {@code song} and returns true on success. */
    public static boolean write(File f, Song song) {
        if (f == null || song == null || song.rel == null) return false;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("v", VERSION);
        m.put("rel", song.rel);
        m.put("t", song.title == null ? "" : song.title);
        m.put("a", song.artist == null ? "" : song.artist);
        m.put("d", song.durationMs);
        m.put("s", song.size);
        m.put("m", song.mtime);
        try {
            Lib.writeAll(f, Json.write(m).getBytes("UTF-8"));
            return true;
        } catch (Exception e) {
            Logs.e("link: write " + f.getName(), e);
            return false;
        }
    }
}
