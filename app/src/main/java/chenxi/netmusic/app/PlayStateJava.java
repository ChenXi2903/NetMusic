package chenxi.netmusic.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Java fallback container behind "shuffle without repeats" and the previous-track button.
 *
 * <p>Persisted layout (big endian, private format, one file per install):
 * <pre>
 *   int   magic     0x4E4D5031 ("NMP1")
 *   int   version   2
 *   utf   scope     playlist key, "" for a one-off queue
 *   int   count     queue entries (0 when the queue is too big to track)
 *   long[count]     queue order, each entry the stable key of one song
 *   int   index     position of the loaded track, -1 when nothing is loaded
 *   int   playedN   number of played keys (the shuffle cycle)
 *   long[playedN]   keys already played in this cycle
 *   int   histN     number of history keys, oldest first
 *   long[histN]     keys in the order they were played (current track at the tail)
 *   int   fwdN      number of forward keys, nearest next last
 *   long[fwdN]      tracks to return to when next() follows a previous() step
 * </pre>
 *
 * <p>The order section is what the previous/next buttons follow: after a library rescan the
 * playlist objects are new, so positions are rebuilt from the recorded keys instead of trusting
 * an index that may now point at a different song. Keys are FNV-1a over (rel, entry); they
 * survive renames of the display name and reorders inside the playlist.
 *
 * <p>Bounds are deliberate: a queue above {@link #MAX_ORDER} is not tracked at all (shuffle then
 * falls back to plain random for that session, and the file keeps the previous scope), and a
 * played set above {@link #MAX_PLAYED} is dropped so the cycle restarts instead of growing
 * without limit.
 */
final class PlayStateJava {

    private static final int MAGIC = 0x4E4D5031;
    private static final int VERSION = 2;
    private static final String FILE = "playstate.bin";

    /** Queues above this many entries are too expensive to persist on every track start. */
    static final int MAX_ORDER = 8192;
    /** A played set bigger than this means the playlist is huge; start a new cycle instead. */
    static final int MAX_PLAYED = 4096;
    /** Previous-track history; older entries are dropped first. */
    static final int MAX_HISTORY = 100;

    String scope = "";
    long[] order = new long[0];
    int index = -1;
    final Set<Long> played = new HashSet<>();
    final ArrayDeque<Long> history = new ArrayDeque<>();
    final ArrayDeque<Long> forward = new ArrayDeque<>();

    /** FNV-1a over the identity fields; rel survives rescans, entry survives renames. */
    static long key(Song s) {
        if (s == null) return 0L;
        String rel = s.rel;
        String entry = s.entry;
        String file = s.file == null ? null : s.file.getAbsolutePath();
        long h = 0xcbf29ce484222325L;
        h = mix(h, rel);
        h = mix(h, entry);
        h = mix(h, file);
        return h;
    }

    private static long mix(long h, String s) {
        if (s == null) s = "";
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        h ^= 0x1f;
        h *= 0x100000001b3L;
        return h;
    }

    // ------------------------------------------------------------------ queue binding

    /**
     * Points the container at {@code songs}. Re-entering the same playlist keeps the played set
     * (so a cycle survives pauses and restarts); a different playlist starts a fresh cycle.
     */
    void bind(String scope, List<Song> songs) {
        String want = scope == null ? "" : scope;
        boolean same = want.equals(this.scope) && this.order.length > 0;
        this.scope = want;
        rebuildOrder(songs);
        if (!same) {
            played.clear();
            history.clear();
            forward.clear();
        }
        index = -1;
    }

    private void rebuildOrder(List<Song> songs) {
        int n = songs == null ? 0 : songs.size();
        if (n > MAX_ORDER) {
            order = new long[0];
            Logs.b("state: queue too big to track (" + n + " > " + MAX_ORDER + ")");
            return;
        }
        long[] next = new long[n];
        for (int i = 0; i < n; i++) next[i] = key(songs.get(i));
        order = next;
    }

    /**
     * Follows a library rescan: the queue order may have changed, so positions are rebuilt from
     * the recorded keys. Played keys and history stay valid because they are keyed by song.
     */
    void reindex(List<Song> songs, long currentKey) {
        rebuildOrder(songs);
        index = -1;
        if (currentKey != 0L) {
            for (int i = 0; i < order.length; i++) {
                if (order[i] == currentKey) {
                    index = i;
                    break;
                }
            }
        }
        if (index < 0) index = 0;
    }

    boolean trackable() {
        return order.length > 0;
    }

    // ------------------------------------------------------------------ shuffle / prev

    /**
     * Picks the next position in shuffle mode: only songs not played in the current cycle. When
     * every song has been played the cycle restarts (played set cleared), which is what makes a
     * full pass through the playlist feel exhaustive instead of lottery-like.
     */
    int pickShuffle(List<Song> songs, int currentIndex, Random rnd) {
        int n = songs == null ? 0 : songs.size();
        if (n <= 1) return n == 0 ? -1 : 0;
        if (order.length != n) reindex(songs, key(index >= 0 && index < n ? songs.get(index) : null));
        List<Integer> candidates = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (i == currentIndex) continue;
            if (order.length == n && played.contains(order[i])) continue;
            candidates.add(i);
        }
        if (candidates.isEmpty()) {
            // A complete pass: start over, still avoiding an immediate repeat of this track.
            played.clear();
            for (int i = 0; i < n; i++) if (i != currentIndex) candidates.add(i);
            if (candidates.isEmpty()) return currentIndex;
            Logs.b("shuffle: cycle complete, reshuffling " + n + " songs");
        }
        return candidates.get(rnd.nextInt(candidates.size()));
    }

    /**
     * Previous track in shuffle mode: the real history stack, newest first. The track we leave
     * is pushed onto the forward stack so the following next() returns to it instead of rolling
     * a fresh random track.
     */
    int pickPrevious(List<Song> songs, boolean inCycle) {
        int n = songs == null ? 0 : songs.size();
        if (n == 0) return -1;
        if (n == 1) {
            index = 0;
            return 0;
        }
        long curKey = index >= 0 && index < n ? key(songs.get(index)) : 0L;
        if (!history.isEmpty() && (curKey == 0L || history.peekLast() == curKey)) {
            if (curKey == 0L) curKey = history.pollLast();
            else history.pollLast();
        }
        int target = -1;
        long targetKey = 0L;
        while (!history.isEmpty()) {
            long k = history.pollLast();
            int idx = positionOf(songs, k);
            if (idx < 0 || idx == index || (curKey != 0L && k == curKey)) continue;
            target = idx;
            targetKey = k;
            break;
        }
        if (target >= 0) {
            history.addLast(targetKey);
            if (curKey != 0L) pushForward(curKey);
            if (inCycle) addPlayed(targetKey);
            index = target;
            save();
            return target;
        }
        // No usable history: fall back to the slot before this one, still filling forward.
        int base = index >= 0 && index < n ? index : n - 1;
        int fb = base <= 0 ? n - 1 : base - 1;
        if (fb < 0) fb = 0;
        if (index >= 0 && index < n && fb == index) return -1;
        long fbKey = key(songs.get(fb));
        if (curKey != 0L) pushForward(curKey);
        if (inCycle) addPlayed(fbKey);
        if (history.isEmpty() || history.peekLast() != fbKey) pushHistory(fbKey);
        index = fb;
        save();
        return fb;
    }

    /** Next forward track after a prev(); -1 when there is nothing ahead to return to. */
    int pickForward(List<Song> songs, boolean inCycle) {
        int n = songs == null ? 0 : songs.size();
        if (n == 0) return -1;
        long curKey = index >= 0 && index < n ? key(songs.get(index)) : 0L;
        while (!forward.isEmpty()) {
            long k = forward.pollLast();
            int idx = positionOf(songs, k);
            if (idx < 0 || (curKey != 0L && idx == index) || (curKey != 0L && k == curKey)) continue;
            if (curKey != 0L && (history.isEmpty() || history.peekLast() != curKey)) {
                pushHistory(curKey);
            }
            if (history.isEmpty() || history.peekLast() != k) pushHistory(k);
            if (inCycle) addPlayed(k);
            index = idx;
            save();
            return idx;
        }
        return -1;
    }

    private static int positionOf(List<Song> songs, long k) {
        for (int i = 0; i < songs.size(); i++) {
            if (key(songs.get(i)) == k) return i;
        }
        return -1;
    }

    /**
     * Records a displayed track that was not reached through next()/prev() (the paused first
     * track on launch, or a queue refresh). It joins the navigation history the first time, so
     * prev() after the first next() returns to the track the home screen showed, and while
     * shuffle is active it is added to the played set so the cycle cannot repeat it.
     */
    void markLoaded(List<Song> songs, int i, boolean inCycle) {
        if (i < 0 || songs == null || i >= songs.size()) return;
        if (order.length != songs.size()) reindex(songs, key(songs.get(i)));
        index = i;
        long k = key(songs.get(i));
        if (history.isEmpty() || history.peekLast() != k) {
            pushHistory(k);
            forward.clear();
        }
        if (inCycle) addPlayed(k);
        save();
    }

    /** Records that the song at {@code i} actually started playing. */
    void noteStarted(List<Song> songs, int i, int mode) {
        if (i < 0 || songs == null || i >= songs.size()) return;
        if (order.length != songs.size()) reindex(songs, key(songs.get(i)));
        index = i;
        long k = key(songs.get(i));
        if (mode == Pl.MODE_SHUFFLE) addPlayed(k);
        if (history.isEmpty() || history.peekLast() != k) {
            pushHistory(k);
            forward.clear();
        }
        save();
    }

    private void addPlayed(long k) {
        if (played.contains(k)) return;
        if (played.size() >= MAX_PLAYED) {
            Logs.b("shuffle: played set full, starting a new cycle");
            played.clear();
        }
        played.add(k);
    }

    private void pushHistory(long k) {
        if (!history.isEmpty() && history.peekLast() == k) return;
        history.addLast(k);
        while (history.size() > MAX_HISTORY) history.pollFirst();
    }

    private void pushForward(long k) {
        if (k == 0L) return;
        if (!forward.isEmpty() && forward.peekLast() == k) return;
        forward.addLast(k);
        while (forward.size() > MAX_HISTORY) forward.pollFirst();
    }

    /** Forgets a track removed from disk so it cannot pin the cycle open. */
    void forget(long k) {
        played.remove(k);
        while (history.remove(k)) { /* remove every occurrence */ }
        while (forward.remove(k)) { /* remove every occurrence */ }
    }

    void clear() {
        order = new long[0];
        index = -1;
        played.clear();
        history.clear();
        forward.clear();
        save();
    }

    // ------------------------------------------------------------------ io

    private static File file() {
        App app = App.get();
        return app == null ? null : new File(app.getFilesDir(), FILE);
    }

    /** Reads the saved state. Any truncation or format drift yields null instead of crashing. */
    static PlayStateJava load() {
        File f = file();
        if (f == null || !f.isFile()) return null;
        byte[] raw = readAll(f);
        if (raw == null) return null;
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
            if (in.readInt() != MAGIC) return null;
            if (in.readInt() != VERSION) return null;
            PlayStateJava s = new PlayStateJava();
            s.scope = in.readUTF();
            int n = in.readInt();
            if (n < 0 || n > MAX_ORDER) return null;
            s.order = new long[n];
            for (int i = 0; i < n; i++) s.order[i] = in.readLong();
            s.index = in.readInt();
            int pn = in.readInt();
            if (pn < 0 || pn > MAX_PLAYED * 4) return null;
            for (int i = 0; i < pn; i++) s.played.add(in.readLong());
            int hn = in.readInt();
            if (hn < 0 || hn > MAX_HISTORY * 4) return null;
            for (int i = 0; i < hn; i++) s.history.addLast(in.readLong());
            int fn = in.readInt();
            if (fn < 0 || fn > MAX_HISTORY * 4) return null;
            for (int i = 0; i < fn; i++) s.forward.addLast(in.readLong());
            return s;
        } catch (IOException e) {
            Logs.b("state: unreadable (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    void save() {
        File f = file();
        if (f == null) return;
        try {
            ByteArrayOutputStream buf = new ByteArrayOutputStream(64 + order.length * 8);
            DataOutputStream out = new DataOutputStream(buf);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeUTF(scope);
            out.writeInt(order.length);
            for (long k : order) out.writeLong(k);
            out.writeInt(index);
            out.writeInt(played.size());
            for (long k : played) out.writeLong(k);
            out.writeInt(history.size());
            for (long k : history) out.writeLong(k);
            out.writeInt(forward.size());
            for (long k : forward) out.writeLong(k);
            out.flush();
            FileOutputStream fos = new FileOutputStream(f);
            try {
                fos.write(buf.toByteArray());
                fos.getFD().sync();
            } finally {
                fos.close();
            }
        } catch (IOException e) {
            Logs.b("state: save failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static byte[] readAll(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] data = new byte[(int) Math.min(f.length(), 1 << 20)];
                int off = 0;
                while (off < data.length) {
                    int n = in.read(data, off, data.length - off);
                    if (n < 0) break;
                    off += n;
                }
                if (off == data.length) return data;
                byte[] cut = new byte[off];
                System.arraycopy(data, 0, cut, 0, off);
                return cut;
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return null;
        }
    }
}
