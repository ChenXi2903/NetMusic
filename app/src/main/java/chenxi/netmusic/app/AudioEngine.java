package chenxi.netmusic.app;

import java.io.File;

/**
 * Playback backend. {@link Pl} owns exactly one of these at a time and talks to nothing but this
 * interface, so a second implementation (software decoding for formats the system cannot open) can
 * be swapped in per track without touching the transport logic.
 *
 * <p>All calls happen on the main thread except {@link #position()}, {@link #duration()} and
 * {@link #isPlaying()}, which the progress ticker also reads there.
 */
interface AudioEngine {

    /** Receives engine events on the main thread. */
    interface Listener {
        void onPrepared();

        void onCompletion();

        /** {@code what}/{@code extra} are the platform codes, kept for the log line. */
        void onError(int what, int extra);
    }

    void setListener(Listener l);

    /** Opens {@code file} and starts preparing asynchronously. Throws when the source is unusable. */
    void open(File file) throws Exception;

    void start() throws Exception;

    void pause() throws Exception;

    void seekTo(long ms) throws Exception;

    void setVolume(float v) throws Exception;

    boolean isPlaying();

    long position();

    long duration();

    /** Drops the current source but keeps the object unusable until the next {@link #open}. */
    void reset();

    void release();
}
