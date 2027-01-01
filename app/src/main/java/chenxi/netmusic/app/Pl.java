package chenxi.netmusic.app;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Playback engine: queue, three play modes, "play next" stack, sleep timer, audio focus. */
public final class Pl {

    public static final int MODE_SINGLE = 0;
    public static final int MODE_LIST = 1;
    public static final int MODE_SHUFFLE = 2;

    /** Setting key: pause when headphones are unplugged or the Bluetooth route disappears. */
    public static final String PREF_PAUSE_ON_UNPLUG = "pause_on_unplug";

    /**
     * Setting key: whether the player asks Android for audio focus at all.
     * {@link #FOCUS_EXCLUSIVE} is the default and pauses for calls and other players;
     * {@link #FOCUS_NONE} never requests focus, so our sound simply mixes with whatever else plays.
     */
    public static final String PREF_FOCUS_MODE = "focus_mode";
    public static final String FOCUS_EXCLUSIVE = "exclusive";
    public static final String FOCUS_NONE = "none";

    /**
     * Setting key: what to do when the output route disappears (headphones out, Bluetooth gone).
     * {@link #ROUTE_SPEAKER} pauses only when the sound would land on the loudspeaker;
     * {@link #ROUTE_NEVER} keeps playing no matter where the audio goes.
     */
    public static final String PREF_ROUTE_MODE = "route_mode";
    public static final int ROUTE_SPEAKER = 0;
    public static final int ROUTE_NEVER = 1;

    /** Volume kept while the system ducks us under a navigation prompt or a notification tone. */
    private static final float DUCK_VOLUME = 0.2f;

    public interface Listener {
        void onSong(Song song);

        void onState();

        void onProgress();
    }

    private static Pl inst;

    public static Pl get() {
        if (inst == null) inst = new Pl();
        return inst;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final List<Song> queue = new ArrayList<>();
    private final List<Song> nextUp = new ArrayList<>();
    private final Random rnd = new Random();
    private AudioEngine mp;

    /** One software-decoding retry per track: a second failure is a real failure. */
    private boolean softTried;
    private int index = -1;
    private int mode = MODE_LIST;
    private String playlistKey;
    private String playlistName;
    private boolean prepared;
    private int prepareToken;
    private boolean playing;
    private Song current;
    private Playlist pending;
    /**
     * How many tracks in a row failed to open. Without a ceiling, one corrupt playlist made the
     * player walk the whole queue at 600 ms per file, toasting non-stop; after this many misses we
     * stop and let the user decide.
     */
    private int consecutiveErrors;
    private static final int MAX_CONSECUTIVE_ERRORS = 3;

    /**
     * Shuffle cycle and previous-track history, persisted in one binary file. Loaded lazily so a
     * launch that never plays anything does not touch the disk.
     */
    private PlayState state;

    private PlayState state() {
        if (state == null) {
            state = PlayState.load();
            if (state == null) state = new PlayState();
        }
        return state;
    }

    // sleep timer
    private long sleepDeadline;
    private boolean sleepAfterTrack;
    private boolean sleepFinishCurrent;
    private boolean sleepExitApp;
    private boolean stopPending;
    public Runnable exitHook;

    /** Audio focus owner; created on first playback so a launch without music costs nothing. */
    private Focus focus;
    /** True while the system asked us to play quietly instead of stopping. */
    private boolean ducked;
    /** Bumped on every route event so a stale delayed check cannot pause a newer track. */
    private int routeToken;

    /**
     * Progress heartbeat. It keeps running while a track is loaded (not only while the internal
     * playing flag is set) so the seek bar and the time labels follow the real player state even
     * after a pause/resume or a silent prepare failure on one track.
     */
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            fireProgress();
            if (mp != null && (prepared || playing)) ui.postDelayed(this, 400);
        }
    };

    private Pl() { }

    // ------------------------------------------------------------------ listeners

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void fireSong() {
        List<Listener> copy = new ArrayList<>(listeners);
        for (Listener l : copy) l.onSong(current);
    }

    private void fireState() {
        List<Listener> copy = new ArrayList<>(listeners);
        for (Listener l : copy) l.onState();
    }

    private void fireProgress() {
        List<Listener> copy = new ArrayList<>(listeners);
        for (Listener l : copy) l.onProgress();
    }

    // ------------------------------------------------------------------ state

    public Song current() { return current; }

    /**
     * True state of the transport. Asking MediaPlayer directly keeps the icon and the ticker honest
     * even if an internal flag was missed (e.g. after a silent prepare failure on one track).
     */
    public boolean isPlaying() {
        try {
            if (mp != null && prepared && mp.isPlaying()) return true;
        } catch (Exception e) {
            probeFailed("isPlaying", e);
        }
        return playing;
    }

    public int mode() { return mode; }

    public void setMode(int m) {
        mode = m;
        Paths.prefs().edit().putInt("mode", m).apply();
        fireState();
    }

    public void loadMode() {
        mode = Paths.prefs().getInt("mode", MODE_LIST);
    }

    public long position() {
        try {
            if (mp != null && prepared) return mp.position();
        } catch (Exception e) {
            probeFailed("position", e);
        }
        return 0;
    }

    public long duration() {
        try {
            if (mp != null && prepared) return mp.duration();
        } catch (Exception e) {
            probeFailed("duration", e);
        }
        return current == null ? 0 : current.durationMs;
    }

    public String playlistKey() { return playlistKey; }

    /** Playlist the header should highlight: a pending switch target wins over the current one. */
    public String visiblePlaylistKey() {
        return pending != null ? pending.key : playlistKey;
    }

    public String playlistName() { return playlistName; }

    public List<Song> queue() { return new ArrayList<>(queue); }

    // ------------------------------------------------------------------ controls

    public void playFrom(Playlist p, int startIndex) {
        if (p == null) return;
        consecutiveErrors = 0;
        List<Song> songs = p.ordered();
        if (songs.isEmpty()) return;
        if (startIndex < 0) startIndex = 0;
        if (startIndex >= songs.size()) startIndex = songs.size() - 1;
        queue.clear();
        queue.addAll(songs);
        playlistKey = p.key;
        playlistName = p.name;
        nextUp.clear();
        state().bind(p.key, queue);
        startAt(startIndex, true);
    }

    /**
     * Plays queue.get(position) exactly as the queue panel lists it. That panel shows the live
     * queue, which "add to next" and reordering mutate, so the old path (index into the playlist
     * behind the panel) played the wrong track, and an empty playlist key made it a silent no-op.
     */
    public void playAt(int position) {
        if (queue.isEmpty()) {
            Logs.b("playAt ignored: queue empty");
            return;
        }
        if (position < 0 || position >= queue.size()) {
            Logs.b("playAt ignored: " + position + " outside 0.." + (queue.size() - 1));
            return;
        }
        consecutiveErrors = 0;
        startAt(position, true);
    }

    public void playSingle(Song s, Playlist context) {
        if (s == null) return;
        if (context != null) {
            playFrom(context, context.ordered().indexOf(s));
            return;
        }
        queue.clear();
        queue.add(s);
        playlistName = null;
        playlistKey = null;
        state().bind("", queue);
        startAt(0, true);
    }

    /** Load the queue and prepare the first track, but stay paused (used on first launch). */
    public void primePaused(Playlist p, int startIndex) {
        if (p == null) return;
        List<Song> songs = p.ordered();
        if (songs.isEmpty()) return;
        queue.clear();
        queue.addAll(songs);
        playlistKey = p.key;
        playlistName = p.name;
        nextUp.clear();
        state().bind(p.key, queue);
        int i = startIndex;
        if (i < 0 || i >= queue.size()) i = 0;
        startAt(i, false);
    }

    /**
     * Cold start: restore the queue and position from the container instead of parking a random
     * song on the deck. Returns false when there is nothing usable to restore.
     */
    public boolean resumePaused() {
        if (current != null) return false;
        PlayState st = state();
        if (st.order.length == 0 || st.index < 0 || st.scope.isEmpty()) return false;
        Playlist p;
        try {
            App app = App.get();
            if (app == null) return false;
            p = Lib.get(app).byKey(st.scope);
        } catch (Throwable t) {
            Logs.b("resume: lookup failed (" + t.getClass().getSimpleName() + ")");
            return false;
        }
        if (p == null || p.count() == 0) return false;
        List<Song> songs = p.ordered();
        int i = st.index;
        if (i >= songs.size()) i = songs.size() - 1;
        primePaused(p, i);
        return current != null;
    }

    private void startAt(int i) {
        startAt(i, true);
    }

    private void startAt(int i, boolean autoStart) {
        // Formats the platform decoder never handles go straight to the software engine so the
        // user does not hear the "cannot play" toast before the retry kicks in. On the slim line
        // softOnly() is always false, so this is a no-op there.
        boolean soft = false;
        if (Engines.softAvailable() && i >= 0 && i < queue.size()) {
            Song s = queue.get(i);
            if (s != null && s.file != null) soft = Paths.softOnly(Paths.extOf(s.file.getName()));
        }
        startAt(i, autoStart, soft);
    }

    /**
     * Starts a track reached through the history buttons. The state container already moved its
     * history/forward cursor in pickPrevious()/pickForward(), so noteStarted() must not record a
     * fresh start here (that would push the track back onto the history and clear forward).
     */
    private void startFromHistory(int i) {
        boolean soft = false;
        if (Engines.softAvailable() && i >= 0 && i < queue.size()) {
            Song s = queue.get(i);
            if (s != null && s.file != null) soft = Paths.softOnly(Paths.extOf(s.file.getName()));
        }
        startAt(i, true, soft, true);
    }

    private void startAt(int i, boolean autoStart, boolean soft) {
        startAt(i, autoStart, soft, false);
    }

    private void startAt(int i, boolean autoStart, boolean soft, boolean fromHistory) {
        if (queue.isEmpty()) return;
        if (i < 0) i = 0;
        if (i >= queue.size()) i = 0;
        index = i;
        current = queue.get(i);
        if (autoStart) {
            if (!fromHistory) state().noteStarted(queue, i, mode);
        } else {
            state().markLoaded(queue, i, mode == MODE_SHUFFLE);
        }
        prepared = false;
        releasePlayer();
        try {
            softTried = soft;
            final AudioEngine e = Engines.create(soft);
            final boolean startNow = autoStart;
            final int token = ++prepareToken;
            e.setListener(new AudioEngine.Listener() {
                @Override
                public void onPrepared() {
                    if (token != prepareToken) {
                        try {
                            e.release();
                        } catch (Exception ex) {
                            Logs.b("play: stale engine release failed");
                        }
                        return;
                    }
                    prepared = true;
                    consecutiveErrors = 0;
                    // A track prepared while the system is ducking us must come up quiet rather
                    // than at full volume for the length of the prompt.
                    if (ducked) applyDuck(true);
                    if (startNow) {
                        // A refused focus request means the system is playing something more
                        // important (a call, navigation); starting anyway would leak audio.
                        if (!acquireFocus()) {
                            playing = false;
                        } else {
                            try {
                                e.start();
                                playing = true;
                                PlayService.ensure(Pl.this);
                                resumeTicker();
                                Logs.b("play: start " + (current == null ? "?" : current.file.getName()));
                            } catch (Exception ex) {
                                Logs.b("play: start failed (" + ex.getClass().getSimpleName() + ")");
                                playing = false;
                            }
                        }
                    }
                    fireSong();
                    fireState();
                }

                @Override
                public void onCompletion() {
                    onTrackEnded();
                }

                @Override
                public void onError(int what, int extra) {
                    Logs.b("play: error what=" + what + " extra=" + extra + " "
                            + (current == null ? "?" : current.file.getName()));
                    // L2 of the fallback chain: the platform decoder gave up, so try the software
                    // decoder once before bothering the user.
                    if (!softTried && Engines.softAvailable()) {
                        Logs.b("play: falling back to software decoding");
                        startAt(index, true, true);
                        return;
                    }
                    try {
                        android.content.Context c = App.get();
                        if (c != null) {
                            Ui.toast(c,
                                    "这个文件解不开：" + (current == null ? "?" : current.file.getName()));
                        }
                    } catch (Throwable t) {
                        Logs.b("play: error callback failed (" + t.getClass().getSimpleName() + ")");
                    }
                    playing = false;
                    fireState();
                    consecutiveErrors++;
                    if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                        Logs.b("play: giving up after " + consecutiveErrors + " failures");
                        try {
                            android.content.Context c = App.get();
                            if (c != null) {
                                Ui.toast(c, "连续 " + consecutiveErrors + " 首无法播放，已停止");
                            }
                        } catch (Throwable t) {
                            Logs.b("play: toast failed (" + t.getClass().getSimpleName() + ")");
                        }
                        stop();
                        return;
                    }
                    ui.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            next();
                        }
                    }, 600);
                }
            });
            mp = e;
            playing = false;
            e.open(current.file);
        } catch (Exception e) {
            Logs.e("play: prepare " + (current == null ? "?" : current.file.getName()), e);
            playing = false;
            prepared = false;
            releasePlayer();
            // A missing file (deleted while the queue was alive) must not blank the page: drop the
            // broken entry and move on, as long as something playable is left.
            if (current != null && (current.file == null || !current.file.exists()) && queue.size() > 1) {
                queue.remove(index);
                if (index >= queue.size()) index = 0;
                startAt(index, autoStart);
                return;
            }
            current = null;
        }
        fireSong();
        fireState();
        ui.removeCallbacks(ticker);
        ui.post(ticker);
    }

    /**
     * Restarts the progress ticker. {@link #startAt} posts it before the asynchronous prepare has
     * completed, so the ticker stops itself when it sees playing == false; whoever flips playing to
     * true later must post it again, otherwise the seek bar never advances.
     */
    private void resumeTicker() {
        ui.removeCallbacks(ticker);
        ui.post(ticker);
    }

    public void toggle() {
        // An explicit press is the user's answer to "连续 N 首无法播放" — allow another attempt.
        consecutiveErrors = 0;
        if (mp == null) {
            if (current != null) startAt(index);
            return;
        }
        try {
            if (mp.isPlaying()) {
                mp.pause();
                playing = false;
                // Focus tier A follows 开发指令 §3.1: a pause is final, the phone call ending must
                // not start the music again behind the user's back.
            } else {
                if (acquireFocus()) {
                    mp.start();
                    playing = true;
                    PlayService.ensure(this);
                    resumeTicker();
                    Logs.b("play: resume by user");
                } else {
                    playing = false;
                }
            }
        } catch (Exception e) {
            Logs.b("play: toggle failed (" + e.getClass().getSimpleName() + ")");
        }
        fireState();
    }

    public void next() {
        if (pending != null) {
            // The user picked another playlist while this track was still running: pressing next
            // means "go there now", so honour the pending context instead of the stale queue.
            Playlist target = pending;
            pending = null;
            playFrom(target, 0);
            return;
        }
        refreshQueueFromLib();
        if (!nextUp.isEmpty()) {
            Song s = nextUp.remove(0);
            queue.add(index + 1, s);
            startAt(index + 1);
            return;
        }
        if (queue.isEmpty()) return;
        if (currentGone()) {
            // The song being played was deleted from disk. Do not turn the page into "no music":
            // drop it from the queue and continue with whatever now sits at the current slot.
            pruneMissing();
            if (queue.isEmpty()) {
                keepOrClear();
                return;
            }
            startAt(Math.min(index, queue.size() - 1));
            return;
        }
        if (queue.size() > 1) {
            // After prev(), next returns along the forward stack to the track we just left,
            // whatever the play mode; only an exhausted stack falls back to the mode's rule.
            int fwd = state().pickForward(queue, mode == MODE_SHUFFLE);
            if (fwd >= 0) {
                startFromHistory(fwd);
                return;
            }
        }
        int next;
        if (mode == MODE_SHUFFLE && queue.size() > 1) {
            // Only songs the current cycle has not played yet; reshuffles once every song is done.
            next = state().pickShuffle(queue, index, rnd);
            if (next < 0) next = index;
        } else {
            next = index + 1;
            if (next >= queue.size()) next = 0;
        }
        startAt(next);
    }

    public void prev() {
        if (pending != null) {
            Playlist target = pending;
            pending = null;
            int last = target.ordered().size() - 1;
            playFrom(target, last < 0 ? 0 : last);
            return;
        }
        refreshQueueFromLib();
        if (queue.isEmpty()) return;
        if (currentGone()) {
            // Same as next(): the current entry is a dangling reference, just move forward.
            pruneMissing();
            if (queue.isEmpty()) {
                keepOrClear();
                return;
            }
            startAt(Math.min(index, queue.size() - 1));
            return;
        }
        // History-based previous in every mode: shuffle uses it as the real back stack, list and
        // single modes match it for sequential playback while still wrapping correctly when the
        // history is empty. The track we leave goes onto the forward stack for next().
        if (state().trackable()) {
            int prev = state().pickPrevious(queue, mode == MODE_SHUFFLE);
            if (prev >= 0) {
                startFromHistory(prev);
                return;
            }
        }
        // Untracked (a queue above MAX_ORDER): plain queue order still has to work.
        int prev = index - 1;
        if (prev < 0) prev = queue.size() - 1;
        startAt(prev);
    }

    /** True when the song currently loaded no longer exists on disk (deleted while playing). */
    private boolean currentGone() {
        return current != null && (current.file == null || !current.file.exists());
    }

    /**
     * Called when the queue ran empty after pruning dangling entries. If a track is still being
     * decoded from an open descriptor we keep it on screen (the user asked to never fall back to
     * the "no music" page just because the file vanished); otherwise the page clears as usual.
     */
    private void keepOrClear() {
        if (mp != null && prepared) {
            fireSong();
            fireState();
            return;
        }
        current = null;
        fireSong();
        fireState();
    }

    /**
     * Removes queue entries whose file disappeared, keeping {@link #index} pointing at the same
     * logical song. A file can vanish because the user deleted it from a playlist while the
     * player kept its descriptor open.
     */
    private void pruneMissing() {
        for (int k = queue.size() - 1; k >= 0; k--) {
            Song s = queue.get(k);
            if (s != null && s.file != null && s.file.exists()) continue;
            queue.remove(k);
            if (k < index) index--;
        }
        if (index < 0) index = 0;
        if (index >= queue.size()) index = Math.max(0, queue.size() - 1);
        for (int k = nextUp.size() - 1; k >= 0; k--) {
            Song s = nextUp.get(k);
            if (s == null || s.file == null || !s.file.exists()) nextUp.remove(k);
        }
    }

    public void seek(long ms) {
        try {
            if (mp != null && prepared) mp.seekTo(Math.max(0, ms));
        } catch (Exception e) {
            probeFailed("seek", e);
        }
        fireProgress();
    }

    public void queueNext(Song s) {
        if (s == null) return;
        nextUp.add(s);
        fireState();
    }

    public void stop() {
        playing = false;
        releaseFocus();
        releasePlayer();
        prepared = false;
        ui.removeCallbacks(ticker);
        PlayService.shutdown();
        fireState();
    }

    private void releasePlayer() {
        try {
            if (mp != null) {
                mp.reset();
                mp.release();
            }
        } catch (Exception e) {
            Logs.b("play: release failed (" + e.getClass().getSimpleName() + ")");
        }
        mp = null;
    }

    /**
     * Rebuilds the queue from the live library while keeping the same logical song playing.
     *
     * The queue holds Song snapshots taken when playback started. Deleting every playlist and
     * importing again makes the library build brand new Song objects, so the old queue points at
     * files that no longer exist; next()/prev() then stall and the user has to walk back into the
     * playlist and tap a row again. Re-reading by playlist key and relocating the current song by
     * entry/rel keeps the transport working.
     */
    public void refreshQueueFromLib() {
        if (current == null) return;
        App app;
        try {
            app = App.get();
        } catch (Throwable t) {
            return;
        }
        if (app == null) return;
        Lib lib = Lib.get(app);
        Playlist p = playlistKey == null ? null : lib.byKey(playlistKey);
        if (p == null) {
            // The playlist that started playback is gone: find whoever owns the current song now.
            for (Playlist x : lib.playlists()) {
                for (Song s : x.ordered()) {
                    if (sameSong(s, current)) {
                        p = x;
                        break;
                    }
                }
                if (p != null) break;
            }
            if (p == null) return;
            playlistKey = p.key;
            playlistName = p.name;
        }
        List<Song> songs = p.ordered();
        if (songs.isEmpty()) return;
        int at = -1;
        for (int i = 0; i < songs.size(); i++) {
            if (sameSong(songs.get(i), current)) {
                at = i;
                break;
            }
        }
        queue.clear();
        queue.addAll(songs);
        if (at >= 0) {
            index = at;
            current = songs.get(at);
        } else if (index >= songs.size()) {
            index = songs.size() - 1;
        } else if (index < 0) {
            index = 0;
        }
        // Positions may have shifted with the rescan; rebuild them from the recorded keys.
        state().reindex(queue, PlayState.key(current));
        state().markLoaded(queue, index, mode == MODE_SHUFFLE);
    }

    /** Same track across library rescans: rel and entry survive, object identity does not. */
    public static boolean sameSong(Song a, Song b) {
        if (a == null || b == null) return false;
        if (a.rel != null && a.rel.equals(b.rel)) return true;
        if (a.entry != null && a.entry.equals(b.entry)) return true;
        return a.file != null && b.file != null && a.file.equals(b.file);
    }

    public void switchContext(Playlist p) {
        if (p == null) return;
        if (current == null || queue.isEmpty()) {
            playFrom(p, 0);
            return;
        }
        List<Song> songs = p.ordered();
        for (int i = 0; i < songs.size(); i++) {
            if (sameSong(songs.get(i), current)) {
                queue.clear();
                queue.addAll(songs);
                index = i;
                playlistKey = p.key;
                playlistName = p.name;
                state().bind(p.key, queue);
                state().markLoaded(queue, i, mode == MODE_SHUFFLE);
                pending = null;
                fireState();
                return;
            }
        }
        // Current song is not part of that playlist: switch once it finishes.
        pending = p;
        fireState();
    }

    public String pendingPlaylistName() {
        return pending == null ? null : pending.name;
    }

    private void onTrackEnded() {
        if (sleepAfterTrack || stopPending) {
            stopPending = false;
            playing = false;
            releaseFocus();
            releasePlayer();
            fireState();
            if (sleepExitApp && exitHook != null) exitHook.run();
            return;
        }
        if (pending != null) {
            Playlist target = pending;
            pending = null;
            if (target.ordered().isEmpty()) {
                // The queue the user asked for emptied out before the switch landed; keep playing.
                Logs.b("switch dropped: " + target.name + " is empty");
            } else {
                playFrom(target, 0);
                return;
            }
        }
        if (!nextUp.isEmpty()) {
            Song s = nextUp.remove(0);
            queue.add(index + 1, s);
            startAt(index + 1);
            return;
        }
        if (mode == MODE_SINGLE) {
            startAt(index);
            return;
        }
        next();
    }

    // ------------------------------------------------------------------ audio focus / routing

    /** Set by {@link #probeFailed}: the probe helpers run on every tick, one log line is enough. */
    private boolean probeLogged;

    private void probeFailed(String what, Exception e) {
        if (probeLogged) return;
        probeLogged = true;
        Logs.b("play: probe " + what + " failed (" + e.getClass().getSimpleName() + ")");
    }

    /**
     * Lazily builds the focus owner. {@link App#get()} is null very early in process start and in
     * unit-test stand-ins, so a missing context simply means "play without focus" instead of a
     * crash on the first tap.
     */
    private Focus focus() {
        if (focus == null) {
            android.content.Context c = App.get();
            if (c == null) return null;
            focus = new Focus(c, new Focus.Sink() {
                @Override
                public void onFocusLost() {
                    Logs.b("focus: lost");
                    if (ducked) {
                        ducked = false;
                        applyDuck(false);
                    }
                    pauseForSystem("focus lost");
                }

                @Override
                public void onFocusTransientLoss() {
                    Logs.b("focus: transient loss");
                    // Tier A: the interruption wins. Playback stays paused after the call ends;
                    // resuming is the user's decision, not the phone's.
                    pauseForSystem("focus transient");
                }

                @Override
                public void onFocusDuck() {
                    Logs.b("focus: duck");
                    ducked = true;
                    applyDuck(true);
                }

                @Override
                public void onFocusGain() {
                    Logs.b("focus: gain");
                    // Gain only lifts the duck; a pause caused by a call or another player stays a
                    // pause until the user presses play again (开发指令 §3.1 档位 A).
                    if (ducked) {
                        ducked = false;
                        applyDuck(false);
                    }
                }
            }, ui);
        }
        return focus;
    }

    /**
     * Whether focus is requested at all — the user can opt out from 设置 → 音频焦点. A missing
     * preference counts as exclusive, which is what every earlier build did.
     */
    public boolean focusEnabled() {
        try {
            String mode = Paths.prefs().getString(PREF_FOCUS_MODE, FOCUS_EXCLUSIVE);
            return !FOCUS_NONE.equals(mode);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Switches the focus mode. Turning it off has to surrender a focus we already hold, otherwise
     * the next app would duck itself for a player that is not even listening for the loss.
     */
    public void setFocusEnabled(boolean on) {
        try {
            Paths.prefs().edit()
                    .putString(PREF_FOCUS_MODE, on ? FOCUS_EXCLUSIVE : FOCUS_NONE)
                    .apply();
        } catch (Throwable t) {
            Logs.b("focus: setting not saved (" + t.getClass().getSimpleName() + ")");
        }
        Logs.b("focus: mode -> " + (on ? FOCUS_EXCLUSIVE : FOCUS_NONE));
        if (on) {
            if (isPlaying()) acquireFocus();
        } else {
            releaseFocus();
        }
    }

    /**
     * Requests focus before a start.
     *
     * @return false only when focus was actually requested and the system refused it; playback must
     *         then stay paused, otherwise the next track would play over an ongoing call.
     */
    private boolean acquireFocus() {
        if (!focusEnabled()) {
            Logs.b("focus: skipped by setting");
            return true;
        }
        Focus f = focus();
        if (f == null) return true;                  // no context yet: nothing to request against
        boolean granted = f.request();
        if (!granted) Logs.b("focus: request refused, start cancelled");
        return granted;
    }

    private void releaseFocus() {
        if (focus != null) focus.abandon();
        if (ducked) {
            ducked = false;
            applyDuck(false);
        }
    }

    /** Pause caused by the system, not by the user: keeps {@link #current} and the queue intact. */
    private void pauseForSystem(String why) {
        boolean wasAudible = false;
        try {
            if (mp != null && prepared && mp.isPlaying()) {
                mp.pause();
                wasAudible = true;
            }
        } catch (Exception e) {
            Logs.b("play: pause failed (" + why + ": " + e.getClass().getSimpleName() + ")");
        }
        if (playing || wasAudible) {
            playing = false;
            Logs.b("play: paused by system (" + why + ")");
            fireState();
        }
    }

    /** MediaPlayer volume, re-applied to every new instance while {@link #ducked} is set. */
    private void applyDuck(boolean on) {
        float v = on ? DUCK_VOLUME : 1f;
        try {
            if (mp != null) mp.setVolume(v);
        } catch (Exception e) {
            Logs.b("focus: duck failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    /**
     * The output route vanished: headphones unplugged, Bluetooth headset disconnected, USB DAC
     * removed. Android broadcasts {@code ACTION_AUDIO_BECOMING_NOISY} for exactly this, but the
     * broadcast can arrive before the system has finished re-routing, so the decision is made a
     * moment later on whatever output is really active then (开发指令 §3.2 档位 A).
     */
    public void onAudioRouteLost() {
        if (routeMode() == ROUTE_NEVER) {
            Logs.b("route lost: never mode, keep playing");
            return;
        }
        final Song at = current;
        final int token = ++routeToken;
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                // A newer route event or a user action supersedes this check.
                if (token != routeToken) return;
                if (current != at || !isPlaying()) return;
                if (speakerTakesOver()) {
                    Logs.b("route lost: output fell back to the speaker, pausing");
                    pauseForSystem("route lost");
                } else {
                    Logs.b("route lost: another external output, keep playing");
                }
            }
        }, 450);
    }

    /**
     * True when nothing but the phone's own speaker is left as an output. The loudspeaker and the
     * earpiece are both "our" outputs; any headset, Bluetooth, USB or HDMI sink means the sound is
     * still going somewhere private, so playback may continue.
     */
    private boolean speakerTakesOver() {
        try {
            App app = App.get();
            if (app == null) return true;
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return true;
            AudioDeviceInfo[] outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            boolean speaker = false;
            for (AudioDeviceInfo d : outs) {
                if (d == null) continue;
                int type = d.getType();
                if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    speaker = true;
                } else if (type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    return false;
                }
            }
            return speaker;
        } catch (Throwable t) {
            Logs.b("route: output query failed (" + t.getClass().getSimpleName() + ")");
            return true;
        }
    }

    /** Reads the route setting, migrating the old pause_on_unplug boolean on first use. */
    public int routeMode() {
        try {
            android.content.SharedPreferences p = Paths.prefs();
            if (!p.contains(PREF_ROUTE_MODE)) {
                int migrated = p.getBoolean(PREF_PAUSE_ON_UNPLUG, true) ? ROUTE_SPEAKER : ROUTE_NEVER;
                p.edit().putInt(PREF_ROUTE_MODE, migrated).apply();
                Logs.b("route: migrated pause_on_unplug -> " + migrated);
                return migrated;
            }
            return p.getInt(PREF_ROUTE_MODE, ROUTE_SPEAKER);
        } catch (Throwable t) {
            return ROUTE_SPEAKER;
        }
    }

    public void setRouteMode(int mode) {
        try {
            Paths.prefs().edit().putInt(PREF_ROUTE_MODE, mode).apply();
        } catch (Throwable t) {
            Logs.b("route: setting not saved (" + t.getClass().getSimpleName() + ")");
        }
        Logs.b("route: mode -> " + (mode == ROUTE_NEVER ? "never" : "speaker-only"));
    }

    // ------------------------------------------------------------------ sleep timer

    public boolean hasSleepTimer() { return sleepAfterTrack || sleepDeadline > 0; }

    /** True when the timer is "stop once this track ends" instead of a countdown. */
    public boolean isSleepAfterTrack() { return sleepAfterTrack; }

    public long sleepRemaining() {
        if (sleepDeadline <= 0) return 0;
        return Math.max(0, sleepDeadline - System.currentTimeMillis());
    }

    public void setSleepAfterTrack(boolean finishCurrent, boolean exitApp) {
        clearSleepTimer();
        sleepAfterTrack = true;
        sleepFinishCurrent = finishCurrent;
        sleepExitApp = exitApp;
        fireState();
    }

    public void setSleepMinutes(int minutes, boolean finishCurrent, boolean exitApp) {
        clearSleepTimer();
        sleepDeadline = System.currentTimeMillis() + minutes * 60_000L;
        sleepFinishCurrent = finishCurrent;
        sleepExitApp = exitApp;
        ui.removeCallbacks(sleepRunnable);
        ui.postDelayed(sleepRunnable, minutes * 60_000L);
        fireState();
    }

    public void clearSleepTimer() {
        ui.removeCallbacks(sleepRunnable);
        sleepDeadline = 0;
        sleepAfterTrack = false;
        sleepFinishCurrent = false;
        sleepExitApp = false;
        stopPending = false;
        fireState();
    }

    private final Runnable sleepRunnable = new Runnable() {
        @Override
        public void run() {
            sleepDeadline = 0;
            if (sleepFinishCurrent) {
                stopPending = true;
                fireState();
            } else {
                stop();
                if (sleepExitApp && exitHook != null) exitHook.run();
            }
        }
    };
}
