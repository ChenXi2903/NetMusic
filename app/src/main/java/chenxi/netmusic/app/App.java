package chenxi.netmusic.app;

import android.app.Application;

/** Process-wide singleton holder. */
public class App extends Application {

    private static App inst;

    public static App get() {
        return inst;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        Paths.init(this);
        Paths.ensureLayout();
        Logs.init(this);
        Logs.b("app start");
        Lib.get(this);
    }
}
