package chenxi.netmusic.app;

import java.io.File;

/** A single playable entry inside a playlist directory. */
public final class Song {

    public File file;
    /** Path relative to the playlists root, always '/'-separated. */
    public String rel;
    public String title;
    public String artist;
    public long durationMs;
    public long size;
    public long mtime;
    /** True while the tag data still has to be read from the file. */
    public boolean needsMeta;

    /** Name of the song cluster directory this song lives in, or null for loose songs. */
    public String cluster;

    /**
     * Pointer file this entry came from, or null when the audio file itself sits in the
     * playlist directory. {@link #file} and {@link #rel} always describe the real audio file
     * inside "已导入歌曲", so playback, tags and covers need no special casing.
     */
    public File link;

    /**
     * Path of the entry that represents this song inside the current playlist: the {@code .nmink}
     * pointer for user playlists, the audio file itself for "已导入歌曲". This is what manual
     * ordering is keyed on, because the same audio file can sit in many playlists.
     */
    public String entry;

    public boolean isLink() { return link != null; }

    public String displayTitle() {
        if (title != null && title.trim().length() > 0) return title.trim();
        if (file == null) return "";
        String base = Paths.baseOf(file.getName());
        String[] split = Paths.splitArtistTitle(base);
        return split == null ? base : split[1];
    }

    public String displayArtist() {
        if (artist != null && artist.trim().length() > 0) return artist.trim();
        if (file != null) {
            String[] split = Paths.splitArtistTitle(Paths.baseOf(file.getName()));
            if (split != null) return split[0];
        }
        return "None";
    }

    public String durationText() {
        return Ui.time(durationMs);
    }

    public boolean exists() {
        return file != null && file.isFile();
    }
}
