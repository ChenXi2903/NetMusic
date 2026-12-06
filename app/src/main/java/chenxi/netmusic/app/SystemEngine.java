package chenxi.netmusic.app;

import android.media.AudioAttributes;
import android.media.MediaPlayer;

import java.io.File;

/**
 * Thin adapter over {@link MediaPlayer}. Every behaviour of the old inline code lives here
 * unchanged: same attributes, same listener wiring, same failure modes.
 */
final class SystemEngine implements AudioEngine {

    private MediaPlayer mp;
    private Listener listener;

    @Override
    public void setListener(Listener l) {
        listener = l;
    }

    @Override
    public void open(File file) throws Exception {
        MediaPlayer p = new MediaPlayer();
        p.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer m) {
                if (listener != null) listener.onCompletion();
            }
        });
        p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer m, int what, int extra) {
                if (listener != null) listener.onError(what, extra);
                return true;
            }
        });
        p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer m) {
                if (listener != null) listener.onPrepared();
            }
        });
        mp = p;
        p.setDataSource(file.getAbsolutePath());
        p.prepareAsync();
    }

    @Override
    public void start() throws Exception {
        if (mp != null) mp.start();
    }

    @Override
    public void pause() throws Exception {
        if (mp != null) mp.pause();
    }

    @Override
    public void seekTo(long ms) throws Exception {
        if (mp != null) mp.seekTo((int) Math.max(0, ms));
    }

    @Override
    public void setVolume(float v) throws Exception {
        if (mp != null) mp.setVolume(v, v);
    }

    @Override
    public boolean isPlaying() {
        try {
            return mp != null && mp.isPlaying();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    @Override
    public long position() {
        try {
            return mp == null ? 0 : mp.getCurrentPosition();
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    @Override
    public long duration() {
        try {
            return mp == null ? 0 : mp.getDuration();
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    @Override
    public void reset() {
        try {
            if (mp != null) mp.reset();
        } catch (IllegalStateException e) {
            Logs.b("engine: reset failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    @Override
    public void release() {
        try {
            if (mp != null) mp.release();
        } catch (Exception e) {
            Logs.b("engine: release failed (" + e.getClass().getSimpleName() + ")");
        } finally {
            mp = null;
        }
    }
}
