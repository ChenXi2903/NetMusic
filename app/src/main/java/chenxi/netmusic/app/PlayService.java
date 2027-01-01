package chenxi.netmusic.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.IBinder;

/**
 * Foreground service that publishes playback through a {@link MediaSession}.
 *
 * <p>Every control the user sees comes from Android's own media pipeline: the system renders the
 * transport buttons from the session's {@link PlaybackState}, so notification, lockscreen, Bluetooth
 * headset, Wear and Assistant all stay in sync without us drawing or wiring anything. We only
 * report state and answer transport callbacks.
 */
public class PlayService extends Service {

    private static final String CHANNEL = "playback";
    private static final int NOTIF_ID = 40;
    private static PlayService inst;

    private MediaSession session;

    /**
     * {@code ACTION_AUDIO_BECOMING_NOISY} arrives when the output route disappears mid-track
     * (headphones unplugged, Bluetooth headset switched off, USB DAC removed). The service is the
     * right owner for it: it lives exactly as long as playback does, so no receiver leaks.
     */
    private BroadcastReceiver noisyReceiver;

    /** Cover of {@link #artSong}, kept only while that song is the one the system shows. */
    private android.graphics.Bitmap artBitmap;
    private java.io.File artSong;
    private boolean artLoading;

    /** Playback events that change what the system shows; progress ticks are too noisy to forward. */
    private final Pl.Listener listener = new Pl.Listener() {
        @Override
        public void onSong(Song song) {
            sync();
        }

        @Override
        public void onState() {
            sync();
        }

        @Override
        public void onProgress() {
        }
    };

    public static void ensure(Pl player) {
        Context c = Paths.ctx();
        if (c == null) return;
        Intent i = new Intent(c, PlayService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            // A background start can be refused; playback itself keeps working in-process.
            Logs.b("service: start refused (" + e.getClass().getSimpleName() + ")");
        }
    }

    public static void shutdown() {
        PlayService s = inst;
        if (s != null) {
            try {
                s.stopForeground(true);
            } catch (Exception e) {
                Logs.b("service: stopForeground failed (" + e.getClass().getSimpleName() + ")");
            }
            s.stopSelf();
        }
        inst = null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        createChannel();
        setupSession();
        registerNoisyReceiver();
        Pl.get().addListener(listener);
        startForeground(NOTIF_ID, build());
        sync();
    }

    private void registerNoisyReceiver() {
        noisyReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                if (!AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) return;
                Logs.b("service: audio route lost");
                Pl.get().onAudioRouteLost();
            }
        };
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Target 34 requires an explicit export flag; this is a protected system
                // broadcast, so NOT_EXPORTED is both correct and accepted.
                registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(noisyReceiver, filter);
            }
        } catch (Exception e) {
            // Playback must survive a refused registration; the user just keeps hearing the
            // speaker when the headphones come out.
            Logs.b("service: noisy receiver not registered (" + e.getClass().getSimpleName() + ")");
            noisyReceiver = null;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String a = intent.getAction();
            Pl p = Pl.get();
            if (MediaButtonReceiver.ACT_PLAY_PAUSE.equals(a)) p.toggle();
            else if (MediaButtonReceiver.ACT_NEXT.equals(a)) p.next();
            else if (MediaButtonReceiver.ACT_PREV.equals(a)) p.prev();
            else if (MediaButtonReceiver.ACT_STOP.equals(a)) p.stop();
            else if (Intent.ACTION_MEDIA_BUTTON.equals(a)) p.toggle();
        }
        sync();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Pl.get().removeListener(listener);
        if (noisyReceiver != null) {
            try {
                unregisterReceiver(noisyReceiver);
            } catch (Exception e) {
                Logs.b("service: unregister noisy receiver failed (" + e.getClass().getSimpleName() + ")");
            }
            noisyReceiver = null;
        }
        if (session != null) {
            session.setActive(false);
            session.release();
            session = null;
        }
        inst = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void setupSession() {
        session = new MediaSession(this, "NetMusic+");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setSessionActivity(openIntent());
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (!Pl.get().isPlaying()) Pl.get().toggle();
            }

            @Override
            public void onPause() {
                if (Pl.get().isPlaying()) Pl.get().toggle();
            }

            @Override
            public void onSkipToNext() {
                Pl.get().next();
            }

            @Override
            public void onSkipToPrevious() {
                Pl.get().prev();
            }

            @Override
            public void onSeekTo(long pos) {
                Pl.get().seek(pos);
            }

            @Override
            public void onStop() {
                Pl.get().stop();
            }
        });
        session.setActive(true);
    }

    /** Pushes the current song and transport state to the system, then refreshes the notification. */
    private void sync() {
        if (session == null) return;
        Pl p = Pl.get();
        boolean playing = p.isPlaying();
        long pos = p.position();
        long dur = p.duration();

        PlaybackState.Builder sb = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY
                        | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT
                        | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_SEEK_TO
                        | PlaybackState.ACTION_STOP)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        Math.max(0, pos), playing ? 1f : 0f);
        session.setPlaybackState(sb.build());

        Song s = p.current();
        if (s != null) {
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, s.displayTitle())
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, s.displayArtist())
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, p.playlistName());
            if (dur > 0) mb.putLong(MediaMetadata.METADATA_KEY_DURATION, dur);

            // The system pulls artwork from the session metadata, so the cover has to be reported
            // here — reading it in our own UI is not enough for the notification or the lockscreen.
            boolean haveArt = artSong != null && artSong.equals(s.file);
            if (!haveArt && !artLoading) loadArt(s.file);
            if (haveArt && artBitmap != null) {
                mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBitmap);
                mb.putBitmap(MediaMetadata.METADATA_KEY_ART, artBitmap);
                mb.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, artBitmap);
            }
            session.setMetadata(mb.build());
        }

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIF_ID, build());
            } catch (Exception e) {
                Logs.b("service: notify failed (" + e.getClass().getSimpleName() + ")");
            }
        }
    }

    /**
     * Loads the cover of {@code audio} off the main thread, then republishes the metadata with it.
     * A null result is remembered too, so a song without artwork is not retried on every tick.
     */
    private void loadArt(final java.io.File audio) {
        artLoading = true;
        Art.loadAsync(audio, 512, new Art.Callback() {
            @Override
            public void onArt(java.io.File who, android.graphics.Bitmap bitmap) {
                artLoading = false;
                if (who == null) return;
                artSong = who;
                artBitmap = bitmap;
                sync();
            }
        });
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "播放控制",
                        NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("系统媒体会话驱动的播放状态与传输控制");
                ch.setShowBadge(false);
                ch.setSound(null, null);
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private PendingIntent openIntent() {
        // SINGLE_TOP without CLEAR_TOP: the player opens as a navigation layer on top of whatever
        // page is showing, so back returns there instead of destroying the saved page states.
        Intent open = new Intent(this, Main.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("tab", Main.TAB_PLAY);
        return PendingIntent.getActivity(this, 0, open, pendingFlags());
    }

    private Notification build() {
        Pl p = Pl.get();
        Song s = p.current();
        String title = s == null ? "NetMusic+" : s.displayTitle();
        String sub = s == null ? "未在播放" : s.displayArtist();
        boolean playing = p.isPlaying();

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) b = new Notification.Builder(this, CHANNEL);
        else b = new Notification.Builder(this);

        b.setContentTitle(title)
                .setContentText(sub)
                .setSmallIcon(R.drawable.ic_music)
                .setColor(Ui.ACCENT)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setContentIntent(openIntent())
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);

        // The large icon is what the collapsed notification and the lockscreen draw as the cover.
        if (artSong != null && artBitmap != null) b.setLargeIcon(artBitmap);

        // System media icons: always present, correctly themed and invisible-icon-proof, unlike a
        // null icon which leaves the action buttons blank while staying clickable.
        b.addAction(action(android.R.drawable.ic_media_previous, "上一曲",
                MediaButtonReceiver.ACT_PREV, 1));
        b.addAction(action(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? "暂停" : "播放", MediaButtonReceiver.ACT_PLAY_PAUSE, 2));
        b.addAction(action(android.R.drawable.ic_media_next, "下一曲",
                MediaButtonReceiver.ACT_NEXT, 3));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Notification.MediaStyle style = new Notification.MediaStyle();
            style.setShowActionsInCompactView(0, 1, 2);
            if (session != null) style.setMediaSession(session.getSessionToken());
            b.setStyle(style);
        }
        return b.build();
    }

    private Notification.Action action(int iconRes, String title, String act, int req) {
        Intent i = new Intent(this, MediaButtonReceiver.class);
        i.setAction(act);
        PendingIntent pi = PendingIntent.getBroadcast(this, req, i, pendingFlags());
        Icon icon = Icon.createWithResource(this, iconRes);
        return new Notification.Action.Builder(icon, title, pi).build();
    }

    private static int pendingFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.FLAG_UPDATE_CURRENT;
    }
}
