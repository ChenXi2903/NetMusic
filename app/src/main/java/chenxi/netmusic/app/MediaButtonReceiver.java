package chenxi.netmusic.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Receives media-notification button presses. */
public class MediaButtonReceiver extends BroadcastReceiver {

    public static final String ACT_PLAY_PAUSE = "chenxi.netmusic.app.ACTION.PLAY_PAUSE";
    public static final String ACT_NEXT = "chenxi.netmusic.app.ACTION.NEXT";
    public static final String ACT_PREV = "chenxi.netmusic.app.ACTION.PREV";
    public static final String ACT_STOP = "chenxi.netmusic.app.ACTION.STOP";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String a = intent.getAction();
        Pl p = Pl.get();
        if (ACT_PLAY_PAUSE.equals(a)) p.toggle();
        else if (ACT_NEXT.equals(a)) p.next();
        else if (ACT_PREV.equals(a)) p.prev();
        else if (ACT_STOP.equals(a)) p.stop();
    }
}
