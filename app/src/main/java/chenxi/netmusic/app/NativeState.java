package chenxi.netmusic.app;

import java.io.File;

/**
 * JNI bridge to {@code libnmstate.so}, the native half of the play-state container.
 *
 * <p>The native side owns the shuffle cycle, the previous-track history and the on-disk file (see
 * {@code native-state/nmstate.c}); Java only maps songs to keys and reads back positions. When the
 * library cannot be loaded — a build without the .so, an unsupported ABI — {@link #available()}
 * is false and {@link PlayState} keeps working through its Java fallback, so a missing .so
 * degrades playback rather than breaking it.
 */
final class NativeState {

    private static final boolean READY;

    static {
        boolean ok;
        try {
            System.loadLibrary("nmstate");
            ok = true;
        } catch (Throwable t) {
            Logs.b("state: native library unavailable (" + t.getClass().getSimpleName() + ")");
            ok = false;
        }
        READY = ok;
    }

    private NativeState() {
    }

    static boolean available() {
        return READY;
    }

    /** Where the native container keeps its file; the Java fallback uses the same path. */
    static File file() {
        App app = App.get();
        return app == null ? null : new File(app.getFilesDir(), "playstate.bin");
    }

    static native long create(String path);

    /** Queue keys currently held by the native container (empty array when untracked). */
    static native long[] keys(long handle);

    /** Playlist key the container was bound to, "" for a one-off queue. */
    static native String scope(long handle);

    static native void bind(long handle, String scope, long[] keys, int index);

    static native void reindex(long handle, long[] keys, int index);

    /** Next unplayed position, -1 = untracked, -2 = the cycle is complete. */
    static native int next(long handle, int current);

    /** Archives the finished cycle and returns the first track of the new one. */
    static native int startRound(long handle, int current);

    /** Previous track from the history; pushes the track left onto the forward stack. */
    static native int prev(long handle, boolean inCycle);

    /** Next forward track (the track we came back from); -1 when the forward stack is empty. */
    static native int forward(long handle, boolean inCycle);

    static native void mark(long handle, int i, boolean inCycle);

    static native void setIndex(long handle, int i, boolean inCycle);

    static native void forget(long handle, long key);

    static native int index(long handle);

    static native int playedCount(long handle);

    static native void save(long handle);

    static native void clear(long handle);

    static native void close(long handle);
}
