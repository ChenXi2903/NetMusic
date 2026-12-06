package chenxi.netmusic.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Playlist repository: scans the private music directory, caches metadata, applies user ordering. */
public final class Lib {

    private static Lib inst;

    public static synchronized Lib get(Context c) {
        if (inst == null) inst = new Lib();
        return inst;
    }

    private final List<Playlist> playlists = new ArrayList<>();
    private final Map<String, Object> cacheEntries = new LinkedHashMap<>();
    private final Map<String, List<String>> songOrder = new LinkedHashMap<>();
    private List<String> playlistOrder = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile boolean scanning;
    private volatile long scannedAt;
    /** Poke coalescing: one UI refresh per window instead of one per imported song. */
    private boolean pokePending;
    private static final long POKE_DELAY_MS = 250L;

    private Lib() { }

    // ------------------------------------------------------------------ access

    public synchronized List<Playlist> playlists() {
        return new ArrayList<>(playlists);
    }

    public synchronized Playlist byKey(String key) {
        for (Playlist p : playlists) if (p.key.equals(key)) return p;
        return null;
    }

    public Playlist imported() { return byKey(Paths.DIR_IMPORTED); }

    public Playlist like() { return byKey(Paths.DIR_LIKE); }

    public long scannedAt() { return scannedAt; }

    public boolean isScanning() { return scanning; }

    public synchronized Song findByRel(String rel) {
        for (Playlist p : playlists) {
            for (Song s : p.songs) if (rel.equals(s.rel)) return s;
            for (Cluster c : p.clusters) for (Song s : c.songs) if (rel.equals(s.rel)) return s;
        }
        return null;
    }

    /** Playlist that physically owns this song path. */
    public synchronized Playlist ownerOf(String rel) {
        int slash = rel.indexOf('/');
        String key = slash < 0 ? rel : rel.substring(0, slash);
        return byKey(key);
    }

    public File coverFileFor(String key) {
        File dir = new File(Paths.cacheDir(), "plcovers");
        Paths.mk(dir);
        return new File(dir, Meta.sha1(key) + ".jpg");
    }

    // ------------------------------------------------------------------ scanning

    /** Progressive scan results, always delivered on the main thread. */
    public interface ScanListener {
        /** Something changed; refresh the visible lists. */
        void onScanTick();

        /** The whole library has been walked. */
        void onScanDone();
    }

    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Object tickLock = new Object();
    private boolean tickPending;
    private long lastTickAt;

    public void scanAsync(final ScanListener listener) {
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    scanIncremental(listener);
                } catch (Exception e) {
                    // keep whatever we have; the UI keeps the previous state
                    Logs.e("library: scan failed", e);
                }
                if (listener != null) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            listener.onScanDone();
                        }
                    });
                }
            }
        });
    }

    public void scanAsync(final Runnable done) {
        scanAsync(done == null ? null : new ScanListener() {
            @Override
            public void onScanTick() { }

            @Override
            public void onScanDone() {
                done.run();
            }
        });
    }

    public synchronized void scanBlocking() {
        scanIncremental(null);
    }

    /**
     * Drops every in-memory view of the library so the next scan rebuilds it from the current
     * {@link Paths} roots. Called after the storage location changes; without this the old
     * {@code Song} objects (pointing into the previous directory) would leak into the UI.
     */
    public synchronized void resetForStorage() {
        playlists.clear();
        cacheEntries.clear();
        songOrder.clear();
        playlistOrder = new ArrayList<>();
        scannedAt = 0;
        Logs.b("lib: reset for storage change -> " + Paths.storageBase().getAbsolutePath());
    }

    /** Publishes every playlist immediately, then fills in tags one song at a time. */
    private void scanIncremental(ScanListener listener) {
        if (scanning) return;
        scanning = true;
        try {
            Paths.ensureLayout();
            loadCache();
            loadOrder();
            // Older builds copied audio into every playlist; fold that data into the single-file
            // model before listing anything, so the UI never shows the same song twenty times.
            // The repair is idempotent but costs a content hash per song, so only run it when the
            // cheap check says there is still something to repair.
            try {
                if (Migration.needed()) Migration.run();
            } catch (Exception e) {
                Logs.e("scan: migration", e);
            }
            List<File> dirs = listDirs();
            List<Playlist> built = new ArrayList<>();
            for (File dir : dirs) built.add(listPlaylist(dir));
            synchronized (this) {
                playlists.clear();
                playlists.addAll(built);
            }
            Logs.b("scan start: " + built.size() + " playlist(s)");
            tick(listener);
            int resolved = 0;
            for (File dir : dirs) {
                Playlist p;
                synchronized (this) {
                    p = byKey(dir.getName());
                }
                if (p == null) continue;
                for (Song s : p.songs) {
                    if (resolve(s, p)) resolved++;
                    if (resolved > 0 && resolved % 40 == 0) saveCache();
                    tick(listener);
                }
                for (Cluster c : p.clusters) {
                    for (Song s : c.songs) {
                        if (resolve(s, p)) resolved++;
                        if (resolved > 0 && resolved % 40 == 0) saveCache();
                        tick(listener);
                    }
                }
                refreshCover(p);
                Logs.v("scan playlist " + p.key + " songs=" + p.songs.size()
                        + " clusters=" + p.clusters.size());
                tick(listener);
            }
            saveCache();
            scannedAt = System.currentTimeMillis();
            Logs.b("scan done: resolved=" + resolved);
        } finally {
            scanning = false;
        }
    }

    private List<File> listDirs() {
        List<File> dirs = new ArrayList<>();
        File[] raw = Paths.playlistsDir().listFiles();
        if (raw != null) {
            for (File f : raw) {
                if (f.isDirectory() && !f.getName().startsWith(".")) dirs.add(f);
            }
        }
        Collections.sort(dirs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                int ia = playlistOrder.indexOf(a.getName());
                int ib = playlistOrder.indexOf(b.getName());
                if (ia < 0) ia = Integer.MAX_VALUE;
                if (ib < 0) ib = Integer.MAX_VALUE;
                if (ia != ib) return ia < ib ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        return dirs;
    }

    private Playlist listPlaylist(File dir) {
        Playlist p = new Playlist(dir.getName());
        File[] kids = dir.listFiles();
        if (kids != null) {
            List<Song> loose = new ArrayList<>();
            List<File> subdirs = new ArrayList<>();
            for (File k : kids) {
                if (k.isDirectory() && !k.getName().startsWith(".")) {
                    subdirs.add(k);
                } else {
                    Song s = entrySong(k);
                    if (s != null && s.cluster == null) loose.add(s);
                }
            }
            sortSongs(p.key, loose);
            p.songs.addAll(loose);
            Collections.sort(subdirs, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File sub : subdirs) {
                Cluster c = new Cluster(sub.getName(), sub);
                List<File> deep = new ArrayList<>();
                collect(sub, deep);
                Collections.sort(deep, new Comparator<File>() {
                    @Override
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                for (File f : deep) {
                    Song s = entrySong(f);
                    if (s == null) continue;
                    s.cluster = sub.getName();
                    c.songs.add(s);
                }
                if (c.songs.size() > 0) p.clusters.add(c);
            }
        }
        p.recomputeTotals();
        refreshCover(p);
        return p;
    }

    /**
     * Builds the in-memory entry for one file found inside a playlist directory.
     *
     * <p>Two shapes exist: a real audio file (only "已导入歌曲" holds those now) and an
     * {@code .nmink} pointer that references a song in "已导入歌曲". In both cases the returned
     * song describes the real audio file, so playback and tag handling never branch.
     */
    private Song entrySong(File f) {
        if (Link.isLink(f)) {
            Link l = Link.read(f);
            if (l == null) return null;
            File target = new File(Paths.playlistsDir(), l.rel);
            if (!target.isFile()) {
                Logs.b("link: dangling " + f.getName() + " -> " + l.rel);
                return null;
            }
            Song s = songFast(target);
            s.link = f;
            s.entry = relInside(f);
            if (s.needsMeta) {
                // Snapshot from the pointer: enough to render before the tags are re-read.
                s.title = l.title;
                s.artist = l.artist;
                s.durationMs = l.durationMs;
            }
            return s;
        }
        if (!Paths.isPlayable(f)) return null;
        Song s = songFast(f);
        s.entry = s.rel;
        return s;
    }

    /** Reads the tags of a single song; returns true when something was actually resolved. */
    private boolean resolve(Song s, Playlist p) {
        if (s == null || !s.needsMeta) return false;
        try {
            Meta.read(s);
        } catch (Exception e) {
            Logs.b("library: meta read failed for " + s.file.getName() + " (" + e.getClass().getSimpleName() + ")");
            s.needsMeta = false;
            return false;
        }
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("s", s.size);
        e.put("m", s.mtime);
        e.put("t", s.title == null ? "" : s.title);
        e.put("a", s.artist == null ? "" : s.artist);
        e.put("d", s.durationMs);
        synchronized (this) {
            cacheEntries.put(s.rel, e);
        }
        s.needsMeta = false;
        p.recomputeTotals();
        // Tags changed or were read for the first time: every pointer that references this song
        // must carry the new snapshot, otherwise a playlist opened before the rescan finished
        // shows stale text (or nothing at all).
        syncLinks(s);
        return true;
    }

    /**
     * Rewrites every {@code .nmink} pointer that references {@code s} with its current tags.
     * Called after tags are read and after a rename or tag edit, so the mapping never goes stale.
     */
    public synchronized void syncLinks(Song s) {
        if (s == null || s.rel == null) return;
        for (Playlist p : playlists) {
            for (Song x : p.songs) {
                if (x.link != null && s.rel.equals(x.rel)) Link.writeIfChanged(x.link, s);
            }
            for (Cluster c : p.clusters) {
                for (Song x : c.songs) {
                    if (x.link != null && s.rel.equals(x.rel)) Link.writeIfChanged(x.link, s);
                }
            }
        }
    }

    /**
     * Keeps two things in sync with the directory: the user-chosen playlist cover file (if any)
     * and the newest song, whose embedded artwork is the fallback cover. No picture is copied.
     */
    private void refreshCover(Playlist p) {
        File cover = coverFileFor(p.key);
        p.cover = cover.isFile() && cover.length() > 0 ? cover.getAbsolutePath() : null;
        Song newest = null;
        for (Song s : p.songs) {
            if (newest == null || s.mtime > newest.mtime) newest = s;
        }
        for (Cluster c : p.clusters) {
            for (Song s : c.songs) {
                if (newest == null || s.mtime > newest.mtime) newest = s;
            }
        }
        p.coverSong = newest;
    }

    /** Coalesced, rate limited UI notification: at most one refresh per 100 ms. */
    private void tick(final ScanListener listener) {
        if (listener == null) return;
        long now = System.currentTimeMillis();
        synchronized (tickLock) {
            if (tickPending) return;
            tickPending = true;
            long wait = 100 - (now - lastTickAt);
            if (wait < 0) wait = 0;
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    synchronized (tickLock) {
                        tickPending = false;
                        lastTickAt = System.currentTimeMillis();
                    }
                    listener.onScanTick();
                }
            }, wait);
        }
    }

    private void collect(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) {
                if (!k.getName().startsWith(".")) collect(k, out);
            } else if (Paths.isPlayable(k) || Link.isLink(k)) {
                out.add(k);
            }
        }
    }

    /** Applies the user's manual order, keyed on the entry path inside the playlist. */
    private void sortSongs(String key, List<Song> songs) {
        final List<String> order = songOrder.get(key);
        if (order == null || order.isEmpty()) {
            Collections.sort(songs, new Comparator<Song>() {
                @Override
                public int compare(Song a, Song b) {
                    return a.entry.compareToIgnoreCase(b.entry);
                }
            });
            return;
        }
        Collections.sort(songs, new Comparator<Song>() {
            @Override
            public int compare(Song a, Song b) {
                int ia = order.indexOf(a.entry);
                int ib = order.indexOf(b.entry);
                if (ia >= 0 || ib >= 0) {
                    if (ia < 0) ia = Integer.MAX_VALUE;
                    if (ib < 0) ib = Integer.MAX_VALUE;
                    if (ia != ib) return ia < ib ? -1 : 1;
                }
                return a.entry.compareToIgnoreCase(b.entry);
            }
        });
    }

    private String relInside(File f) {
        String root = Paths.playlistsDir().getAbsolutePath();
        String abs = f.getAbsolutePath();
        if (abs.startsWith(root)) {
            String r = abs.substring(root.length());
            if (r.startsWith(File.separator)) r = r.substring(1);
            return r.replace(File.separatorChar, '/');
        }
        return f.getName();
    }

    /** Never touches the file: cached entries keep their tags, everything else is flagged. */
    private Song songFast(File f) {
        String rel = relInside(f);
        Song s = new Song();
        s.file = f;
        s.rel = rel;
        s.size = f.length();
        s.mtime = f.lastModified();
        Object cached;
        synchronized (this) {
            cached = cacheEntries.get(rel);
        }
        Map<String, Object> m = Json.asObj(cached);
        boolean fresh = cached != null
                && Json.lng(m, "s", -1) == s.size
                && Json.lng(m, "m", -1) == s.mtime;
        if (fresh) {
            s.title = Json.str(m, "t", null);
            s.artist = Json.str(m, "a", null);
            s.durationMs = Json.lng(m, "d", 0);
            // A cache row written before the tag reader improved (or for a file whose tags were
            // unreadable) has no title/artist. Treat it as stale so one rescan fixes the list
            // instead of showing "None" until the file changes.
            s.needsMeta = s.title == null || s.artist == null;
        } else {
            s.needsMeta = true;
        }
        return s;
    }

    // ------------------------------------------------------------------ live updates

    private final java.util.List<Runnable> watchers = new java.util.ArrayList<>();

    /** Registers a main thread callback fired whenever a song is added outside a scan. */
    public synchronized void addWatcher(Runnable r) {
        if (r != null && !watchers.contains(r)) watchers.add(r);
    }

    public synchronized void removeWatcher(Runnable r) {
        watchers.remove(r);
    }

    /**
     * Notifies the UI that the library changed.
     *
     * <p>Coalesced on purpose: a batch import of 100 songs used to call this 100 times, which each
     * time made PlayPage and ListPage rebuild from scratch on the main thread. One delayed pass
     * per ~250 ms is enough for the user and keeps the progress bar smooth.
     */
    private void poke() {
        synchronized (this) {
            if (pokePending) return;
            pokePending = true;
        }
        ui.postDelayed(pokeRunner, POKE_DELAY_MS);
    }

    private final Runnable pokeRunner = new Runnable() {
        @Override
        public void run() {
            Runnable[] arr;
            synchronized (Lib.this) {
                pokePending = false;
                arr = watchers.toArray(new Runnable[0]);
            }
            for (Runnable r : arr) {
                try {
                    r.run();
                } catch (RuntimeException e) {
                    Logs.e("watcher", e);
                }
            }
        }
    };

    /**
     * Adds a freshly imported audio file to a playlist without a rescan.
     *
     * <p>Only "已导入歌曲" stores audio; for any other playlist a {@code .nmink} pointer is
     * written next to it and the entry added in memory.
     */
    public Song addLive(String playlistKey, File f) {
        if (playlistKey == null || f == null || !f.isFile()) return null;
        Song s = songFast(f);
        s.entry = s.rel;
        if (s.needsMeta) {
            try {
                Meta.read(s);
            } catch (Exception e) {
                Logs.v("live meta failed for " + s.rel);
            }
            s.needsMeta = false;
        }
        boolean added = insertLive(playlistKey, s);
        if (!added) return null;
        poke();
        return s;
    }

    /**
     * Returns the library file that already holds this content, deleting {@code produced} when it
     * is a duplicate.
     *
     * <p>Re-importing the same song used to create "歌名 (1).flac", "歌名 (2).flac" … each of which
     * became its own song. Comparing content before the file is kept makes the library idempotent:
     * the third import of a song adds nothing.
     */
    public synchronized File canonicalFile(File produced) {
        if (produced == null || !produced.isFile()) return produced;
        String print = Content.fingerprint(produced);
        if (print == null) return produced;
        // Only files of exactly the same length can be duplicates, so index the library by size
        // once instead of stat-ing every file for every imported song (that was near O(n^2)).
        List<File> sameSize = sizeIndex().get(produced.length());
        if (sameSize == null) return produced;
        for (File f : sameSize) {
            if (!f.isFile() || f.equals(produced)) continue;
            if (!Paths.isPlayable(f)) continue;
            if (!print.equals(Content.fingerprint(f))) continue;
            if (produced.delete()) {
                Logs.b("import: duplicate content, reuse " + f.getName());
            } else {
                Logs.b("import: duplicate content, could not delete " + produced.getName());
            }
            return f;
        }
        return produced;
    }

    /** size -> library files of that size; rebuilt on demand and patched on add/delete. */
    private Map<Long, List<File>> sizeIndex;

    private synchronized Map<Long, List<File>> sizeIndex() {
        if (sizeIndex == null) {
            sizeIndex = new HashMap<>();
            File[] files = Paths.dirOf(Paths.DIR_IMPORTED).listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && Paths.isPlayable(f)) indexAdd(f);
                }
            }
        }
        return sizeIndex;
    }

    private void indexAdd(File f) {
        if (sizeIndex == null || f == null) return;
        List<File> list = sizeIndex.get(f.length());
        if (list == null) {
            list = new ArrayList<>();
            sizeIndex.put(f.length(), list);
        }
        if (!list.contains(f)) list.add(f);
    }

    private void indexRemove(File f) {
        if (sizeIndex == null || f == null) return;
        // Deletions are rare, so drop the whole index instead of carefully untangling a bucket that
        // may list the same length under several directories.
        sizeIndex = null;
    }

    /**
     * Registers an already written pointer file in memory. Used right after importing into a
     * user playlist, so the song shows up immediately instead of only after the next full scan.
     */
    public synchronized Song addLiveLink(String playlistKey, File linkFile) {
        if (playlistKey == null || linkFile == null) return null;
        Song s = entrySong(linkFile);
        if (s == null) return null;
        if (s.needsMeta) {
            try {
                Meta.read(s);
            } catch (Exception e) {
                Logs.v("link meta failed for " + s.rel);
            }
            s.needsMeta = false;
        }
        boolean added = insertLive(playlistKey, s);
        if (!added) return null;
        poke();
        return s;
    }

    private synchronized boolean insertLive(String playlistKey, Song s) {
        Playlist p = byKey(playlistKey);
        if (p == null) return false;
        String key = s.entry == null ? s.rel : s.entry;
        for (Song x : p.songs) if (key.equals(x.entry)) return false;
        for (Cluster c : p.clusters) {
            for (Song x : c.songs) if (key.equals(x.entry)) return false;
        }
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("s", s.size);
        e.put("m", s.mtime);
        e.put("t", s.title == null ? "" : s.title);
        e.put("a", s.artist == null ? "" : s.artist);
        e.put("d", s.durationMs);
        cacheEntries.put(s.rel, e);
        String[] parts = key.split("/");
        if (parts.length > 2) {
            String cname = parts[1];
            s.cluster = cname;
            Cluster hit = null;
            for (Cluster c : p.clusters) {
                if (c.name.equals(cname)) hit = c;
            }
            if (hit == null) {
                hit = new Cluster(cname, new File(p.dir, cname));
                p.clusters.add(hit);
            }
            hit.songs.add(s);
        } else {
            s.cluster = null;
            p.songs.add(s);
        }
        p.recomputeTotals();
        refreshCover(p);
        indexAdd(s.file);
        Logs.v("live add " + key + " -> " + p.key);
        return true;
    }

    // ------------------------------------------------------------------ cache io

    private void loadCache() {
        cacheEntries.clear();
        File f = Paths.metaFile();
        if (!f.isFile()) return;
        try {
            String text = new String(readAll(f), "UTF-8");
            Map<String, Object> root = Json.asObj(Json.parse(text));
            Map<String, Object> e = Json.asObj(root.get("e"));
            cacheEntries.putAll(e);
        } catch (Exception e) {
            // corrupted cache is not fatal: just re-read metadata
            Logs.b("library: metadata cache unreadable (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void saveCache() {
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("v", 1);
            root.put("e", cacheEntries);
            writeAll(Paths.metaFile(), Json.write(root).getBytes("UTF-8"));
        } catch (IOException e) {
            // cache is disposable
            Logs.b("library: metadata cache not saved (" + e.getClass().getSimpleName() + ")");
        }
    }

    private void loadOrder() {
        songOrder.clear();
        playlistOrder = new ArrayList<>();
        File f = Paths.orderFile();
        if (!f.isFile()) return;
        try {
            String text = new String(readAll(f), "UTF-8");
            Map<String, Object> root = Json.asObj(Json.parse(text));
            Object po = root.get("playlists");
            if (po instanceof List) {
                for (Object o : (List<?>) po) playlistOrder.add(String.valueOf(o));
            }
            Map<String, Object> so = Json.asObj(root.get("songs"));
            for (Map.Entry<String, Object> e : so.entrySet()) {
                List<String> list = new ArrayList<>();
                if (e.getValue() instanceof List) {
                    for (Object o : (List<?>) e.getValue()) list.add(String.valueOf(o));
                }
                songOrder.put(e.getKey(), list);
            }
        } catch (Exception e) {
            Logs.b("library: order file unreadable (" + e.getClass().getSimpleName() + ")");
        }
    }

    public synchronized void saveOrder() {
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            List<String> pkeys = new ArrayList<>();
            for (Playlist p : playlists) pkeys.add(p.key);
            root.put("playlists", pkeys);
            Map<String, Object> so = new LinkedHashMap<>();
            for (Playlist p : playlists) {
                if (songOrder.containsKey(p.key)) so.put(p.key, songOrder.get(p.key));
            }
            root.put("songs", so);
            writeAll(Paths.orderFile(), Json.write(root).getBytes("UTF-8"));
        } catch (IOException e) {
            Logs.b("library: order file not saved (" + e.getClass().getSimpleName() + ")");
        }
    }

    public synchronized void setSongOrder(String key, List<String> order) {
        songOrder.put(key, new ArrayList<>(order));
        // Apply it immediately: the list is rendered straight from memory, so waiting for the
        // next scan would make the up/down buttons look dead.
        Playlist p = byKey(key);
        if (p != null) {
            sortSongs(key, p.songs);
            for (Cluster c : p.clusters) sortSongs(key, c.songs);
            poke();
        }
        saveOrder();
    }

    public synchronized List<String> songOrder(String key) {
        List<String> o = songOrder.get(key);
        return o == null ? new ArrayList<String>() : new ArrayList<>(o);
    }

    // ------------------------------------------------------------------ mutations

    public synchronized String createPlaylist(String displayName) {
        String name = Paths.sanitizeName(displayName);
        if (name == null) return "名称不合法";
        if (name.length() > Paths.MAX_NAME_LEN) return "名称过长";
        int userCount = 0;
        for (Playlist p : playlists) if (!p.isSystem()) userCount++;
        if (userCount >= Paths.MAX_PLAYLISTS) return "最多 " + Paths.MAX_PLAYLISTS + " 个自定义歌单";
        String key = Paths.keyOf(name);
        File dir = Paths.dirOf(key);
        if (dir.exists()) return "同名歌单已存在";
        if (!dir.mkdirs()) return "无法创建目录";
        return null;
    }

    /**
     * Returns the playlist with this name, creating its directory and registering the object when
     * it does not exist yet. The folder importer needs a usable Playlist immediately: creating the
     * directory alone leaves {@link #byKey(String)} empty until the next scan, which silently drops
     * every file it was about to import.
     */
    public synchronized Playlist openOrCreate(String displayName) {
        String name = Paths.sanitizeName(displayName);
        if (name == null || name.length() > Paths.MAX_NAME_LEN) return null;
        String key = Paths.keyOf(name);
        Playlist existing = byKey(key);
        if (existing != null) return existing;
        File dir = Paths.dirOf(key);
        if (!dir.exists()) {
            int userCount = 0;
            for (Playlist p : playlists) if (!p.isSystem()) userCount++;
            if (userCount >= Paths.MAX_PLAYLISTS) return null;
            if (!dir.mkdirs()) return null;
        }
        Playlist made = new Playlist(key);
        playlists.add(made);
        Logs.b("playlist: open " + key + " (import target)");
        return made;
    }

    public synchronized String renamePlaylist(Playlist p, String newDisplay) {
        if (p == null) return "歌单不存在";
        if (p.isSystem()) return "默认歌单不可重命名";
        String name = Paths.sanitizeName(newDisplay);
        if (name == null) return "名称不合法";
        String newKey = Paths.keyOf(name);
        File target = Paths.dirOf(newKey);
        if (target.exists() && !target.equals(p.dir)) return "同名歌单已存在";
        String oldKey = p.key;
        File oldDir = p.dir;
        if (!oldDir.renameTo(target)) return "重命名失败";
        // Keep the in-memory playlist usable until the next scan replaces it: a stale key would
        // strand the song order and the playlist cover under the old directory name.
        p.name = name;
        p.key = newKey;
        p.dir = target;
        List<String> order = songOrder.remove(oldKey);
        if (order != null) songOrder.put(newKey, order);
        File oldCover = coverFileFor(oldKey);
        File newCover = coverFileFor(newKey);
        if (oldCover.isFile()) {
            if (!oldCover.renameTo(newCover)) {
                try {
                    copyFile(oldCover, newCover);
                } catch (IOException e) {
                    Logs.e("rename playlist: cover", e);
                }
                oldCover.delete();
            }
            p.cover = newCover.isFile() ? newCover.getAbsolutePath() : p.cover;
        }
        saveOrder();
        Logs.b("playlist rename: " + oldKey + " -> " + newKey);
        return null;
    }

    public synchronized String deletePlaylist(Playlist p) {
        if (p == null) return "歌单不存在";
        if (p.isSystem()) return "默认歌单不可删除";
        deleteRecursive(p.dir);
        File cover = coverFileFor(p.key);
        if (cover.isFile()) cover.delete();
        playlists.remove(p);
        songOrder.remove(p.key);
        saveOrder();
        return null;
    }

    public synchronized void movePlaylist(Playlist p, int toIndex) {
        if (p == null) return;
        int from = playlists.indexOf(p);
        if (from < 0) return;
        if (toIndex < 0) toIndex = 0;
        if (toIndex >= playlists.size()) toIndex = playlists.size() - 1;
        playlists.remove(from);
        playlists.add(toIndex, p);
        List<String> keys = new ArrayList<>();
        for (Playlist x : playlists) keys.add(x.key);
        playlistOrder = keys;
        saveOrder();
    }

    /**
     * Removes a song from one playlist.
     *
     * <p>For a user playlist only the {@code .nmink} pointer is deleted, the audio stays in
     * "已导入歌曲". For the library itself the file is deleted together with its cover, cache row
     * and every pointer that referenced it, so no playlist is left pointing at nothing.
     */
    public synchronized String deleteSong(Playlist p, Song s) {
        if (s == null || s.file == null) return "歌曲不存在";
        if (s.link != null) {
            if (!s.link.delete()) return "删除失败";
            if (p != null) {
                inMemoryRemove(p, s);
                poke();
            }
            return null;
        }
        // No hard block for "已导入歌曲": deleting a song you no longer want is a normal thing to
        // do, and that list is where the audio actually lives. Callers warn first (see
        // Detail.deleteSongConfirmed) because this branch also drops every pointer to the file.
        if (!s.file.delete()) return "删除失败";
        deleteSidecar(s.file);
        Art.invalidate(s.file);
        indexRemove(s.file);
        cacheEntries.remove(s.rel);
        removePointers(s.rel);
        if (p != null) inMemoryRemove(p, s);
        poke();
        return null;
    }

    /** Drops every pointer that references {@code rel}, both on disk and in memory. */
    private synchronized void removePointers(String rel) {
        for (Playlist p : playlists) {
            if (p.isImported()) continue;
            List<Song> drop = new ArrayList<>();
            for (Song x : p.songs) if (rel.equals(x.rel) && x.link != null) drop.add(x);
            for (Cluster c : p.clusters) {
                for (Song x : c.songs) if (rel.equals(x.rel) && x.link != null) drop.add(x);
            }
            for (Song x : drop) {
                if (x.link != null && x.link.isFile()) x.link.delete();
                inMemoryRemove(p, x);
            }
        }
    }

    public void metaCacheInvalidate() {
        cacheEntries.clear();
        try { Paths.metaFile().delete(); } catch (Exception e) { Logs.b("library: cache delete failed"); }
    }

    // ------------------------------------------------------------------ likes / cross playlist

    /** True when the song sits in the heart playlist. Pointers make this a rel comparison. */
    public synchronized boolean isLiked(Song s) {
        if (s == null || s.rel == null) return false;
        Playlist like = byKey(Paths.DIR_LIKE);
        if (like == null) return false;
        for (Song x : like.songs) if (s.rel.equals(x.rel)) return true;
        for (Cluster c : like.clusters) {
            for (Song x : c.songs) if (s.rel.equals(x.rel)) return true;
        }
        return false;
    }

    /** Writes a pointer to the song into the heart playlist. */
    public synchronized String like(Song s) {
        if (s == null || s.file == null || s.rel == null) return "歌曲不存在";
        if (isLiked(s)) return "已经在红心歌单里了";
        File dir = Paths.dirOf(Paths.DIR_LIKE);
        Paths.mk(dir);
        File target = freeLinkFile(dir, s);
        if (!Link.write(target, s)) return "加入失败";
        Song made = entrySong(target);
        if (made != null) insertLive(Paths.DIR_LIKE, made);
        poke();
        return null;
    }

    public synchronized String unlike(Song s) {
        Playlist like = byKey(Paths.DIR_LIKE);
        if (like == null || s == null || s.rel == null) return "歌单不存在";
        Song hit = null;
        for (Song x : like.songs) if (s.rel.equals(x.rel)) hit = x;
        if (hit == null) {
            for (Cluster c : like.clusters) {
                for (Song x : c.songs) if (s.rel.equals(x.rel)) hit = x;
            }
        }
        if (hit == null) return "不在红心歌单里";
        File victim = hit.link != null ? hit.link : hit.file;
        inMemoryRemove(like, hit);
        if (victim != null && victim.isFile() && !victim.delete()) return "移除失败";
        poke();
        return null;
    }
    private static void deleteSidecar(File audio) {
        if (audio == null) return;
        File dir = audio.getParentFile();
        if (dir == null) return;
        String base = Paths.baseOf(audio.getName());
        for (String ext : new String[] { ".cover.jpg", ".cover.png" }) {
            File f = new File(dir, base + ext);
            if (f.isFile()) f.delete();
        }
    }

    private File freeLinkFile(File dir, Song s) {
        String name = Link.nameFor(s);
        File target = new File(dir, name);
        if (!target.exists()) return target;
        String base = Paths.baseOf(name);
        int n = 1;
        while (target.exists()) target = new File(dir, base + " (" + (n++) + ")" + Link.EXT);
        return target;
    }

    /** Drops a song from a loaded playlist without touching the disk. */
    private synchronized void inMemoryRemove(Playlist p, Song s) {
        p.songs.remove(s);
        for (Cluster c : p.clusters) c.songs.remove(s);
        // The metadata cache row belongs to the audio file, not to this playlist entry: dropping
        // it here would make every other playlist re-read the tags of a song that is still there.
        p.recomputeTotals();
        refreshCover(p);
    }

    /**
     * Writes a pointer to {@code s} into playlist {@code p}. No audio is copied: the file lives
     * once in "已导入歌曲" and every playlist references it by relative path.
     */
    public synchronized String addSongTo(Playlist p, Song s) {
        return addSongTo(p, s, s == null ? null : s.cluster);
    }

    /**
     * Writes a pointer to {@code s} into playlist {@code p}, optionally inside {@code cluster}.
     *
     * <p>The cluster is a parameter instead of being read from {@code s}: the same song object is
     * also the library entry, and giving it a cluster name would leak into "已导入歌曲".
     */
    public synchronized String addSongTo(Playlist p, Song s, String cluster) {
        if (p == null || s == null || s.file == null || s.rel == null) return "参数错误";
        if (p.isImported()) return "“已导入歌曲”是音频库，不能手动加入";
        for (Song x : p.songs) {
            if (s.rel.equals(x.rel)) return "已经在这个歌单里了";
        }
        for (Cluster c : p.clusters) {
            for (Song x : c.songs) if (s.rel.equals(x.rel)) return "已经在这个歌单里了";
        }
        // Pick the final location first: cluster entries live in their own sub directory, so
        // writing to the playlist root and moving afterwards would leave a dangling pointer for a
        // moment and double the disk writes.
        File dir = p.dir;
        if (cluster != null && cluster.length() > 0) {
            dir = new File(p.dir, cluster);
        }
        Paths.mk(dir);
        File target = freeLinkFile(dir, s);
        if (!Link.write(target, s)) return "加入失败";
        Song made = entrySong(target);
        if (made != null) insertLive(p.key, made);
        poke();
        return null;
    }

    public synchronized String ownerKeyOf(Song s) {
        if (s == null || s.rel == null) return "";
        int i = s.rel.indexOf('/');
        return i < 0 ? "" : s.rel.substring(0, i);
    }

    /**
     * Renames the real audio file and repairs every pointer that references it.
     *
     * <p>This is the one place a {@code .nmink} can silently break: the pointer stores the target
     * path, so a rename that does not rewrite them leaves every user playlist pointing at a file
     * that no longer exists. The cover and the metadata cache are moved along as well.
     */
    public synchronized String renameSong(Song s, String newBase) {
        if (s == null || s.file == null) return "歌曲不存在";
        String clean = Paths.sanitizeFileName(newBase);
        if (clean.length() == 0) return "名称不能为空";
        String ext = Paths.extOf(s.file.getName());
        File dir = s.file.getParentFile();
        File target = new File(dir, ext.length() == 0 ? clean : clean + "." + ext);
        if (target.exists() && !target.equals(s.file)) return "同名文件已存在";
        String oldRel = s.rel;
        if (!s.file.renameTo(target)) return "重命名失败";
        String newRel = relInside(target);

        Object cached;
        cached = cacheEntries.remove(oldRel);
        if (cached != null) cacheEntries.put(newRel, cached);
        // Invalidate the file that will actually exist; also the old path, since a stale entry for
        // it would otherwise survive until the next restart.
        Art.invalidate(s.file);
        Art.invalidate(target);
        deleteSidecar(target);
        indexRemove(s.file);
        s.file = target;
        s.rel = newRel;
        s.size = target.length();
        s.mtime = target.lastModified();
        indexAdd(target);
        if (s.link != null) {
            File oldLink = s.link;
            File newLink = freeLinkFile(oldLink.getParentFile(), s);
            oldLink.delete();
            s.link = newLink;
            s.entry = relInside(newLink);
            Link.write(newLink, s);
        } else {
            s.entry = newRel;
        }

        // Every other playlist entry references the old path: rewrite both the pointer file name
        // and its content.
        for (Playlist p : playlists) {
            List<Song> all = new ArrayList<>(p.songs);
            for (Cluster c : p.clusters) all.addAll(c.songs);
            for (Song x : all) {
                if (x == s || !oldRel.equals(x.rel)) continue;
                x.file = target;
                x.rel = newRel;
                x.size = s.size;
                x.mtime = s.mtime;
                if (x.link != null) {
                    File oldLink = x.link;
                    File newLink = freeLinkFile(oldLink.getParentFile(), x);
                    oldLink.delete();
                    x.link = newLink;
                    x.entry = relInside(newLink);
                    Link.write(newLink, x);
                }
            }
        }
        saveCache();
        Logs.b("rename: " + oldRel + " -> " + newRel);
        return null;
    }

    static void copyFile(File src, File dst) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        try {
            FileOutputStream out = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    // ------------------------------------------------------------------ helpers

    static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }

    static byte[] readAll(File f) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            long len = f.length();
            byte[] buf = new byte[(int) Math.max(16, len)];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            if (off == buf.length) return buf;
            byte[] out = new byte[off];
            System.arraycopy(buf, 0, out, 0, off);
            return out;
        } finally {
            in.close();
        }
    }

    static void writeAll(File f, byte[] data) throws IOException {
        File dir = f.getParentFile();
        if (dir != null) Paths.mk(dir);
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(data);
            fos.flush();
        } finally {
            fos.close();
        }
        if (f.exists()) f.delete();
        if (!tmp.renameTo(f)) {
            Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8");
            try {
                w.write(new String(data, "UTF-8"));
            } finally {
                w.close();
            }
            tmp.delete();
        }
    }
}
