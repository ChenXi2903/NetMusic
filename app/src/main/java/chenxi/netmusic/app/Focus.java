package chenxi.netmusic.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;

/**
 * Audio focus for the single {@link android.media.MediaPlayer} owned by {@link Pl}.
 *
 * <p>Without a focus request the app keeps playing over phone calls and voice messages, and it
 * never ducks under a navigation prompt — the system treats it as an unfriendly audio citizen.
 * Holding focus also means the system takes the output away from us when someone else needs it,
 * instead of two players mixing on top of each other.
 *
 * <p>minSdk is 27, so {@link AudioFocusRequest} (API 26) always exists and the deprecated
 * {@code requestAudioFocus(listener, streamType)} overload is not used at all.
 *
 * <p>Callbacks arrive on the main looper (the {@code Handler} handed to the builder); {@link Pl}
 * reacts by pausing, ducking or resuming. This class never touches the player itself.
 */
final class Focus implements AudioManager.OnAudioFocusChangeListener {

    /** What the player has to do when the system changes its mind about who owns the output. */
    interface Sink {
        /** Permanent loss: another app now owns audio for the foreseeable future. */
        void onFocusLost();

        /** Temporary loss (phone call, assistant): pause and come back when focus returns. */
        void onFocusTransientLoss();

        /** Duck: the system wants us quieter, not silent (navigation prompt, notification tone). */
        void onFocusDuck();

        /** Focus is ours again. */
        void onFocusGain();
    }

    private final Sink sink;
    private final AudioManager am;
    private final AudioFocusRequest request;

    /**
     * Mirrors what the system believes. A denied request and a lost focus both leave it false, so
     * {@link #request()} retries instead of assuming a grant that never happened.
     */
    private boolean holding;

    Focus(Context ctx, Sink sink, Handler main) {
        this.sink = sink;
        Object svc = ctx.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
        this.am = svc instanceof AudioManager ? (AudioManager) svc : null;
        this.request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAcceptsDelayedFocusGain(false)
                // Duck instead of pause: a two-second navigation prompt must not stop the music.
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(this, main)
                .build();
    }

    /**
     * Asks for focus. A refusal is not fatal: playback still starts, it just does not get the
     * system's cooperation, which beats refusing to play at all.
     *
     * @return true when focus is (now) held.
     */
    boolean request() {
        if (holding) return true;
        if (am == null) return false;
        int result;
        try {
            result = am.requestAudioFocus(request);
        } catch (Exception e) {
            Logs.b("focus: request threw " + e.getClass().getSimpleName());
            return false;
        }
        holding = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        Logs.b("focus: request -> " + result + (holding ? " granted" : " refused"));
        return holding;
    }

    /** Releases focus; safe to call when nothing is held. */
    void abandon() {
        if (!holding || am == null) {
            holding = false;
            return;
        }
        holding = false;
        try {
            am.abandonAudioFocusRequest(request);
        } catch (Exception e) {
            Logs.b("focus: abandon threw " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onAudioFocusChange(int change) {
        switch (change) {
            case AudioManager.AUDIOFOCUS_LOSS:
                // The system already dropped us; do not abandon again, just stop making noise.
                holding = false;
                sink.onFocusLost();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                sink.onFocusTransientLoss();
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                sink.onFocusDuck();
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                holding = true;
                sink.onFocusGain();
                break;
            default:
                Logs.b("focus: unknown change " + change);
                break;
        }
    }
}
