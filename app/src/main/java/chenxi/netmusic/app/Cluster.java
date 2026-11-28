package chenxi.netmusic.app;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** A sub-directory inside a playlist (root-created "song cluster"). */
public final class Cluster {

    public final String name;
    public final File dir;
    public final List<Song> songs = new ArrayList<>();

    public Cluster(String name, File dir) {
        this.name = name;
        this.dir = dir;
    }

    public long totalMs() {
        long ms = 0;
        for (Song s : songs) ms += s.durationMs;
        return ms;
    }
}
