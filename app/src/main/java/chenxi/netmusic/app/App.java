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
        Theme.load(this);
        Paths.ensureLayout();
        Logs.init(this);
        installCrashHandler();
        Logs.b("app start");
        Lib.get(this);
    }

    /**
     * Records an otherwise uncaught crash in the log before the system handler kills the process.
     * The previous handler is always re-invoked: swallowing the exception would turn a visible crash
     * into a silently dead app.
     */
    private void installCrashHandler() {
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    Logs.crash("uncaught in " + (t == null ? "?" : t.getName()), e);
                } catch (Throwable ignored) {
                    // logging itself must not mask the original crash
                }
                if (previous != null) previous.uncaughtException(t, e);
            }
        });
    }
}
