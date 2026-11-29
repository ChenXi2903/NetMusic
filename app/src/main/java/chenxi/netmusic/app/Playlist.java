package chenxi.netmusic.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** One playlist = one directory under files/playlists. */
public final class Playlist {

    /** Directory name under files/playlists, e.g. {@code app_song_list} or {@code _歌单名_}. */
    public String key;
    public File dir;
    public String name;
    public final List<Song> songs = new ArrayList<>();
    public final List<Cluster> clusters = new ArrayList<>();
    public long totalMs;
    /** User-chosen playlist cover file, or null to use {@link #coverSong}. */
    public String cover;
    /** Newest song of this playlist; its embedded artwork is the default cover. */
    public Song coverSong;

    public Playlist(String key) {
        this.key = key;
        this.dir = Paths.dirOf(key);
        this.name = Paths.displayOf(key);
    }

    public boolean isImported() { return Paths.DIR_IMPORTED.equals(key); }

    public boolean isLike() { return Paths.DIR_LIKE.equals(key); }

    public boolean isSystem() { return Paths.isSystemDir(key); }

    public int count() {
        int n = songs.size();
        for (Cluster c : clusters) n += c.songs.size();
        return n;
    }

    public void recomputeTotals() {
        long ms = 0;
        for (Song s : songs) ms += s.durationMs;
        for (Cluster c : clusters) ms += c.totalMs();
        totalMs = ms;
    }

    /** Drawer ordering: loose songs first, then clusters one by one. */
    public List<Song> ordered() {
        List<Song> out = new ArrayList<>(songs);
        for (Cluster c : clusters) out.addAll(c.songs);
        return out;
    }
}
