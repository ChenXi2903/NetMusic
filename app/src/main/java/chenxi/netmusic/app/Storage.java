package chenxi.netmusic.app;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Moves the whole music library between the app's private directory and a user chosen directory.
 *
 * <p>Layout inside the chosen directory is {@code <chosen>/NetMusic+/playlists} plus
 * {@code <chosen>/NetMusic+/cache} (scan database, play order, playlist covers), so a backup of that
 * one folder is a backup of the library.
 *
 * <p>Order matters: copy -> verify (file count and byte total) -> switch the preference -> only then
 * delete the old copy. A failure before the switch leaves the old library untouched.
 */
public final class Storage {

    /** Result callback, always invoked on the main thread. */
    public interface Done {
        void on(boolean ok, String message);
    }

    private Storage() { }

    /** Directory that would be used for {@code chosen} (without touching the preference). */
    public static File baseFor(File chosen) {
        return new File(chosen, Paths.DIR_BASE);
    }

    /** Where the library lives right now, for the settings row. */
    public static String currentLocation() {
        if (!Paths.isExternalStorage()) return "应用私有目录";
        File base = Paths.storageBase();
        File parent = base == null ? null : base.getParentFile();
        return parent == null ? base.getAbsolutePath() : parent.getAbsolutePath();
    }

    /** Moves the library into {@code chosen}/NetMusic+. */
    public static void moveTo(Context ctx, File chosen, Done done) {
        if (chosen == null) {
            finish(done, false, "没有选择目录");
            return;
        }
        File target = baseFor(chosen);
        if (samePath(target, Paths.storageBase())) {
            finish(done, false, "已经在这个位置了");
            return;
        }
        run(ctx, target, chosen.getAbsolutePath(), "正在迁移存储位置", done);
    }

    /** Moves the library back into the private app directory. */
    public static void restore(Context ctx, Done done) {
        if (!Paths.isExternalStorage()) {
            finish(done, false, "当前已经在应用私有目录");
            return;
        }
        run(ctx, new File(Paths.ctx().getFilesDir().getAbsolutePath()), "", "正在还原到私有目录", done);
    }

    private static void run(final Context ctx, final File targetBase, final String prefValue,
                            final String headline, final Done done) {
        final File sourceBase = Paths.storageBase();
        Tasks.begin(ctx.getApplicationContext(), headline);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    if (samePath(sourceBase, targetBase)) throw new Exception("目标与当前相同");
                    Paths.mk(targetBase);
                    copyTree(new File(sourceBase, "playlists"), new File(targetBase, "playlists"));
                    File srcCache = new File(sourceBase, "cache");
                    File dstCache = new File(targetBase, "cache");
                    Paths.mk(dstCache);
                    copyFileIfExists(new File(srcCache, "meta.json"), new File(dstCache, "meta.json"));
                    copyFileIfExists(new File(srcCache, "order.json"), new File(dstCache, "order.json"));
                    copyTree(new File(srcCache, "plcovers"), new File(dstCache, "plcovers"));

                    long[] src = measure(new File(sourceBase, "playlists"));
                    long[] dst = measure(new File(targetBase, "playlists"));
                    if (src[0] != dst[0] || src[1] != dst[1]) {
                        throw new Exception("校验失败：源 " + src[0] + " 个文件 / " + src[1]
                                + " B，目标 " + dst[0] + " 个文件 / " + dst[1] + " B");
                    }
                    Tasks.progress("切换存储位置…", 1, 1);

                    Paths.prefs().edit().putString(Paths.PREF_ROOT, prefValue).apply();
                    Paths.init(ctx);
                    Paths.ensureLayout();
                    Lib.get(ctx).resetForStorage();
                    Lib.get(ctx).scanBlocking();

                    if (!samePath(sourceBase, targetBase)
                            && !isInside(sourceBase, targetBase)
                            && !isInside(targetBase, sourceBase)) {
                        Lib.deleteRecursive(new File(sourceBase, "playlists"));
                        Lib.deleteRecursive(new File(sourceBase, "cache"));
                    }
                } catch (Exception e) {
                    Logs.e("storage: move to " + targetBase.getAbsolutePath(), e);
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    // A half-copied target made every later attempt fail the file/byte check, so
                    // the user had to clear the folder by hand. Drop what we wrote and keep the
                    // source library exactly as it was.
                    try {
                        if (!isInside(sourceBase, targetBase) && !isInside(targetBase, sourceBase)) {
                            Lib.deleteRecursive(new File(targetBase, "playlists"));
                            Lib.deleteRecursive(new File(targetBase, "cache"));
                            Logs.b("storage: rolled back partial copy at " + targetBase);
                        }
                    } catch (Exception cleanup) {
                        Logs.e("storage: rollback " + targetBase.getAbsolutePath(), cleanup);
                    }
                }
                final String err = error;
                final boolean ok = err == null;
                Tasks.finish(ok ? targetBase.getAbsolutePath() : "failed");
                finish(done, ok, ok ? ("已迁移到 " + targetBase.getParent()) : ("迁移失败：" + err));
                if (ok) {
                    Logs.b("storage: now at " + Paths.storageBase().getAbsolutePath());
                }
            }
        }, "storage-move").start();
    }

    // ------------------------------------------------------------------ helpers

    private static void finish(final Done done, final boolean ok, final String msg) {
        if (done == null) return;
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(new Runnable() {
            @Override
            public void run() {
                done.on(ok, msg);
            }
        });
    }

    private static boolean samePath(File a, File b) {
        if (a == null || b == null) return false;
        try {
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (Exception e) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }

    /** True when {@code child} sits inside {@code parent}. */
    private static boolean isInside(File child, File parent) {
        if (child == null || parent == null) return false;
        try {
            String c = child.getCanonicalPath();
            String p = parent.getCanonicalPath();
            return c.startsWith(p + File.separator);
        } catch (Exception e) {
            return false;
        }
    }

    /** Recursively copies {@code src} into {@code dst}, reporting byte progress. */
    private static void copyTree(File src, File dst) throws Exception {
        if (src == null || !src.isDirectory()) return;
        Paths.mk(dst);
        long[] total = measure(src);
        long[] done = new long[] { 0, 0 };
        copyInto(src, dst, total, done);
    }

    private static void copyInto(File src, File dst, long[] total, long[] done) throws Exception {
        File[] items = src.listFiles();
        if (items == null) return;
        for (File f : items) {
            if (Thread.currentThread().isInterrupted()) throw new Exception("已取消");
            File out = new File(dst, f.getName());
            if (f.isDirectory()) {
                Paths.mk(out);
                copyInto(f, out, total, done);
            } else {
                copyOne(f, out);
                done[0]++;
                done[1] += f.length();
                if (total[1] > 0) {
                    Tasks.progress("已复制 " + done[0] + "/" + total[0] + " 个文件",
                            (int) Math.min(Integer.MAX_VALUE, done[1] / 1024),
                            (int) Math.min(Integer.MAX_VALUE, total[1] / 1024));
                }
            }
        }
    }

    private static void copyOne(File src, File dst) throws Exception {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try {
                in.close();
            } catch (Exception e) {
                Logs.b("storage: close source failed (" + e.getClass().getSimpleName() + ")");
            }
            try {
                out.close();
            } catch (Exception e) {
                Logs.b("storage: close target failed (" + e.getClass().getSimpleName() + ")");
            }
        }
        if (dst.length() != src.length()) throw new Exception("写入不完整：" + src.getName());
    }

    private static void copyFileIfExists(File src, File dst) throws Exception {
        if (src != null && src.isFile()) copyOne(src, dst);
    }

    /** @return {file count, byte total} */
    private static long[] measure(File dir) {
        long[] acc = new long[] { 0, 0 };
        List<File> stack = new ArrayList<>();
        if (dir != null && dir.isDirectory()) stack.add(dir);
        while (!stack.isEmpty()) {
            File d = stack.remove(stack.size() - 1);
            File[] items = d.listFiles();
            if (items == null) continue;
            for (File f : items) {
                if (f.isDirectory()) stack.add(f);
                else {
                    acc[0]++;
                    acc[1] += f.length();
                }
            }
        }
        return acc;
    }
}
