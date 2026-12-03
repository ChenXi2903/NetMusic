package chenxi.netmusic.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;

import java.io.ByteArrayOutputStream;
import java.io.File;

/**
 * Embedded artwork, decoded straight out of the audio container.
 *
 * <p>Every mainstream player reads the picture from the FLAC PICTURE block or the ID3 APIC frame,
 * so this app does the same: nothing is copied to disk, nothing is cached between runs. The only
 * copy that exists is a bitmap in memory, evicted by {@code LruCache} under memory pressure.</p>
 */
public final class Art {

    /** Cap for the bitmap cache: an eighth of the heap, never more than 48 MB. */
    private static final int CACHE_BYTES =
            (int) Math.min(Runtime.getRuntime().maxMemory() / 8, 48L * 1024 * 1024);

    private static final android.util.LruCache<String, Bitmap> CACHE =
            new android.util.LruCache<String, Bitmap>(CACHE_BYTES) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value == null ? 0 : value.getAllocationByteCount();
                }
            };

    /** Files known to carry no artwork, so repeated scrolls do not re-read the container. */
    private static final android.util.LruCache<String, Boolean> MISSING =
            new android.util.LruCache<String, Boolean>(512);

    /** Two workers are enough: a cover decode is a few milliseconds of JPEG work. */
    private static final java.util.concurrent.ExecutorService POOL =
            java.util.concurrent.Executors.newFixedThreadPool(2);

    private static final android.os.Handler UI =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private Art() { }

    /** Returns the cover of {@code audio} scaled to about {@code max} px, or null when it has none. */
    public static Bitmap load(File audio, int max) {
        if (audio == null || !audio.isFile()) return null;
        String key = key(audio, max);
        Bitmap hit = CACHE.get(key);
        if (hit != null && !hit.isRecycled()) return hit;
        if (Boolean.TRUE.equals(MISSING.get(key))) return null;
        byte[] raw = bytes(audio);
        Bitmap bmp = decode(raw, max);
        if (bmp == null) {
            MISSING.put(key, Boolean.TRUE);
            return null;
        }
        CACHE.put(key, bmp);
        return bmp;
    }

    /**
     * Fills {@code view} with the cover of {@code audio} without touching the caller's thread.
     *
     * <p>The placeholder is shown immediately and replaced once the decode finishes. List rows get
     * recycled while the decode is still running, so the view is tagged with the request and the
     * late result is dropped when the row already points at another file.</p>
     */
    public static void loadInto(android.widget.ImageView view, File audio, int max, int placeholder) {
        if (view == null) return;
        String tag = audio == null ? "" : audio.getAbsolutePath() + "@" + audio.lastModified();
        view.setTag(tag);
        view.setImageResource(placeholder);
        view.setColorFilter(Ui.DIM);
        if (audio == null || tag.length() == 0) return;
        Bitmap hit = CACHE.get(key(audio, max));
        if (hit != null && !hit.isRecycled()) {
            apply(view, tag, hit);
            return;
        }
        if (Boolean.TRUE.equals(MISSING.get(key(audio, max)))) return;
        final File file = audio;
        final String want = tag;
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = load(file, max);
                if (bmp == null) return;
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        apply(view, want, bmp);
                    }
                });
            }
        });
    }

    private static void apply(android.widget.ImageView view, String tag, Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return;
        Object current = view.getTag();
        if (!tag.equals(current)) return;          // row was recycled for another song
        view.setImageBitmap(bmp);
        view.setColorFilter(0);
    }

    /** Callback for {@link #loadAsync}; invoked on the main thread, possibly with null. */
    public interface Callback {
        void onArt(File audio, Bitmap bitmap);
    }

    /**
     * Decodes {@code audio}'s cover on a worker thread and hands the bitmap back on the main
     * thread. The caller compares {@code audio} against its current song, so a stale result for a
     * song that already finished playing is simply dropped.
     */
    public static void loadAsync(final File audio, final int max, final Callback cb) {
        if (cb == null) return;
        if (audio == null) {
            UI.post(new Runnable() {
                @Override
                public void run() {
                    cb.onArt(null, null);
                }
            });
            return;
        }
        Bitmap hit = CACHE.get(key(audio, max));
        if (hit != null && !hit.isRecycled()) {
            cb.onArt(audio, hit);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = load(audio, max);
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onArt(audio, bmp);
                    }
                });
            }
        });
    }

    /** Drops cached bitmaps for one file (rename / cover replaced). */
    public static void invalidate(File audio) {
        if (audio == null) return;
        String prefix = audio.getAbsolutePath() + "@";
        for (String k : new java.util.ArrayList<String>(snapshotKeys())) {
            if (k.startsWith(prefix)) CACHE.remove(k);
        }
        for (String k : new java.util.ArrayList<String>(snapshotMisses())) {
            if (k.startsWith(prefix)) MISSING.remove(k);
        }
    }

    /** Raw picture bytes: container first (no MediaMetadataRetriever), retriever as a fallback. */
    public static byte[] bytes(File audio) {
        if (audio == null || !audio.isFile()) return null;
        byte[] raw = EmbeddedArt.bytes(audio);
        if (raw != null && raw.length > 0) return raw;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(audio.getAbsolutePath());
            byte[] pic = r.getEmbeddedPicture();
            if (pic != null && pic.length > 0) return pic;
        } catch (Exception e) {
            Logs.v("art: retriever " + audio.getName() + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
        return null;
    }

    /** Encoded cover bytes plus the MIME type they must be stored under. */
    public static final class Encoded {
        public final byte[] data;
        public final String mime;

        Encoded(byte[] data, String mime) {
            this.data = data;
            this.mime = mime;
        }
    }

    /**
     * Re-encodes a bitmap for embedding, downscaled so a 4000 px photo does not bloat the file.
     *
     * <p>Alpha is preserved by writing PNG; forcing everything through JPEG turned transparent
     * covers into black rectangles and re-compressed lossless art for no reason.
     */
    public static Encoded encode(Bitmap bmp, int max) {
        if (bmp == null) return null;
        try {
            int w = bmp.getWidth();
            int h = bmp.getHeight();
            int side = Math.min(w, h);
            int x = (w - side) / 2;
            int y = (h - side) / 2;
            Bitmap square = Bitmap.createBitmap(bmp, x, y, side, side);
            int target = Math.min(max, side);
            if (side != target) square = Bitmap.createScaledBitmap(square, target, target, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            boolean alpha = square.hasAlpha();
            if (alpha) {
                square.compress(Bitmap.CompressFormat.PNG, 100, out);
                return new Encoded(out.toByteArray(), "image/png");
            }
            square.compress(Bitmap.CompressFormat.JPEG, 92, out);
            return new Encoded(out.toByteArray(), "image/jpeg");
        } catch (Exception e) {
            Logs.b("art: encode failed (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }

    public static Bitmap decode(byte[] raw, int max) {
        if (raw == null || raw.length == 0) return null;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, probe);
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return null;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sampleSize(probe.outWidth, probe.outHeight, max);
            return BitmapFactory.decodeByteArray(raw, 0, raw.length, opt);
        } catch (OutOfMemoryError e) {
            Logs.b("art: out of memory decoding cover");
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static int sampleSize(int w, int h, int max) {
        int s = 1;
        int longest = Math.max(w, h);
        while (longest / s > max * 2) s *= 2;
        return s;
    }

    private static String key(File audio, int max) {
        return audio.getAbsolutePath() + "@" + audio.lastModified() + "#" + max;
    }

    private static java.util.List<String> snapshotKeys() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (java.util.Map.Entry<String, Bitmap> e : CACHE.snapshot().entrySet()) out.add(e.getKey());
        return out;
    }

    private static java.util.List<String> snapshotMisses() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (java.util.Map.Entry<String, Boolean> e : MISSING.snapshot().entrySet()) out.add(e.getKey());
        return out;
    }
}
