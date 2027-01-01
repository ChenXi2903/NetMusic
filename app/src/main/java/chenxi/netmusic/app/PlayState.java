package chenxi.netmusic.app;

import java.util.List;
import java.util.Random;

/**
 * Front door to the play-state container: shuffle-without-repeats and the previous/next history.
 *
 * <p>The real work lives in {@code libnmstate.so} (source: {@code native-state/nmstate.c}); this
 * class maps songs to stable keys, keeps the queue mirror the UI reads, and degrades to the Java
 * container {@link PlayStateJava} when the native library is unavailable. The on-disk layout is
 * native-private — a versioned binary file with an end marker, atomically replaced on save — so a
 * truncated write or an archived round is never read as live state.
 */
final class PlayState {

    /** Queues above this many entries are too expensive to persist on every track start. */
    static final int MAX_ORDER = PlayStateJava.MAX_ORDER;

    /** Mirror of the native queue order, kept so the UI can read it directly. */
    long[] order = new long[0];
    int index = -1;
    String scope = "";

    private long nm;                   // 0 = native unavailable, fallback in use
    private PlayStateJava fallback;    // created only after a native failure
    private List<Song> songsRef;       // last bound queue, used to rebuild the fallback

    /** FNV-1a over the identity fields; rel survives rescans, entry survives renames. */
    static long key(Song s) {
        return PlayStateJava.key(s);
    }

    static PlayState load() {
        PlayState st = new PlayState();
        if (NativeState.available()) {
            try {
                st.nm = NativeState.create(NativeState.file().getAbsolutePath());
                if (st.nm != 0) {
                    long[] keys = NativeState.keys(st.nm);
                    st.order = keys == null ? new long[0] : keys;
                    String scope = NativeState.scope(st.nm);
                    st.scope = scope == null ? "" : scope;
                    st.index = NativeState.index(st.nm);
                    return st;
                }
            } catch (Throwable t) {
                Logs.b("state: native load failed (" + t.getClass().getSimpleName() + "), using Java fallback");
                st.nm = 0;
            }
        }
        st.fallback = PlayStateJava.load();
        if (st.fallback == null) st.fallback = new PlayStateJava();
        st.order = st.fallback.order;
        st.scope = st.fallback.scope;
        st.index = st.fallback.index;
        return st;
    }

    // ------------------------------------------------------------------ queue binding

    void bind(String scope, List<Song> songs) {
        String want = scope == null ? "" : scope;
        this.scope = want;
        this.songsRef = songs;
        this.index = -1;
        this.order = keysOf(songs);
        if (usingNative()) {
            try {
                NativeState.bind(nm, want, order, -1);
                return;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        fallback().bind(want, songs);
    }

    void reindex(List<Song> songs, long currentKey) {
        this.songsRef = songs;
        this.order = keysOf(songs);
        int at = -1;
        for (int i = 0; i < order.length; i++) {
            if (order[i] == currentKey) {
                at = i;
                break;
            }
        }
        this.index = at < 0 ? 0 : at;
        if (usingNative()) {
            try {
                NativeState.reindex(nm, order, index);
                return;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        fallback().reindex(songs, currentKey);
    }

    boolean trackable() {
        return order.length > 0;
    }

    private static long[] keysOf(List<Song> songs) {
        int n = songs == null ? 0 : songs.size();
        if (n > MAX_ORDER) return new long[0];
        long[] keys = new long[n];
        for (int i = 0; i < n; i++) keys[i] = key(songs.get(i));
        return keys;
    }

    // ------------------------------------------------------------------ shuffle / prev

    int pickShuffle(List<Song> songs, int currentIndex, Random rnd) {
        int n = songs == null ? 0 : songs.size();
        if (n <= 1) return n == 0 ? -1 : 0;
        if (usingNative()) {
            try {
                if (order.length != n) {
                    reindex(songs, currentIndex >= 0 && currentIndex < n ? key(songs.get(currentIndex)) : 0L);
                }
                int pick = NativeState.next(nm, currentIndex);
                if (pick == -2) pick = NativeState.startRound(nm, currentIndex);
                if (pick >= 0 && pick < n) return pick;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        return fallback().pickShuffle(songs, currentIndex, rnd);
    }

    int pickPrevious(List<Song> songs, boolean inCycle) {
        int n = songs == null ? 0 : songs.size();
        if (n == 0) return -1;
        if (usingNative()) {
            try {
                int prev = NativeState.prev(nm, inCycle);
                if (prev >= 0 && prev < n) {
                    this.index = prev;
                    NativeState.save(nm);
                    return prev;
                }
                return -1;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        int prev = fallback().pickPrevious(songs, inCycle);
        if (prev >= 0) this.index = prev;
        return prev;
    }

    /**
     * Follows the forward stack filled by {@link #pickPrevious}. Returns -1 when there is no
     * track ahead, so the caller can fall back to a fresh shuffle pick.
     */
    int pickForward(List<Song> songs, boolean inCycle) {
        int n = songs == null ? 0 : songs.size();
        if (n == 0) return -1;
        if (usingNative()) {
            try {
                int next = NativeState.forward(nm, inCycle);
                if (next >= 0 && next < n) {
                    this.index = next;
                    NativeState.save(nm);
                    return next;
                }
                return -1;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        int next = fallback().pickForward(songs, inCycle);
        if (next >= 0) this.index = next;
        return next;
    }

    void markLoaded(List<Song> songs, int i, boolean inCycle) {
        if (i < 0 || songs == null || i >= songs.size()) return;
        this.songsRef = songs;
        this.index = i;
        if (usingNative()) {
            try {
                NativeState.setIndex(nm, i, inCycle);
                return;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        fallback().markLoaded(songs, i, inCycle);
    }

    void noteStarted(List<Song> songs, int i, int mode) {
        if (i < 0 || songs == null || i >= songs.size()) return;
        this.songsRef = songs;
        this.index = i;
        if (usingNative()) {
            try {
                NativeState.mark(nm, i, mode == Pl.MODE_SHUFFLE);
                NativeState.save(nm);
                return;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        fallback().noteStarted(songs, i, mode);
    }

    void forget(long k) {
        if (usingNative()) {
            try {
                NativeState.forget(nm, k);
                return;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        fallback().forget(k);
    }

    void clear() {
        order = new long[0];
        index = -1;
        if (usingNative()) {
            try {
                NativeState.clear(nm);
                return;
            } catch (Throwable t) {
                degrade(t);
            }
        }
        fallback().clear();
    }

    // ------------------------------------------------------------------ native plumbing

    private boolean usingNative() {
        return nm != 0 && fallback == null;
    }

    private PlayStateJava fallback() {
        if (fallback == null) {
            fallback = PlayStateJava.load();
            if (fallback == null) fallback = new PlayStateJava();
            if (songsRef != null) fallback.bind(scope, songsRef);
        }
        return fallback;
    }

    /** A native call failed: switch this instance to the Java container and keep playing. */
    private void degrade(Throwable t) {
        Logs.b("state: native call failed (" + t.getClass().getSimpleName() + "), switching to Java fallback");
        long stale = nm;
        nm = 0;
        if (stale != 0) {
            try {
                NativeState.close(stale);
            } catch (Throwable ignored) {
                // The handle is already unusable; nothing else to release.
            }
        }
        if (songsRef != null) fallback().bind(scope, songsRef);
    }
}
