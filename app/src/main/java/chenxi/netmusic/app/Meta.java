package chenxi.netmusic.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;

/**
 * Reads tags from media files.
 *
 * <p>Cover art is NOT extracted here: artwork stays inside the audio container and is decoded on
 * demand by {@link Art}, so the app never keeps a second copy of a picture.</p>
 */
public final class Meta {

    /** Longest side kept when the user picks a playlist cover. */
    public static final int COVER_MAX = 600;

    private Meta() { }

    /** Fills title / artist / duration for the given song. Never throws. */
    public static void read(Song s) {
        if (s == null || s.file == null || !s.file.isFile()) return;
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(s.file.getAbsolutePath());
            String t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String a = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (a == null || a.trim().length() == 0) a = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            s.title = t == null || t.trim().length() == 0 ? null : t.trim();
            s.artist = a == null || a.trim().length() == 0 ? null : a.trim();
            if (d != null) {
                try { s.durationMs = Long.parseLong(d.trim()); } catch (NumberFormatException ignored) { }
            }
            if (s.durationMs <= 0) Logs.b("meta: no duration " + s.file.getName());
            // Some ROMs answer null for flac / ogg tags; read them out of the container instead of
            // showing the file name and "None" forever.
            if (s.title == null || s.artist == null) TagText.fill(s);
            // Still nothing? NetEase-style names ("作曲者1 作曲者2 - 歌名") carry both fields, so use
            // the name instead of leaving "None" in the list.
            if (s.title == null || s.artist == null) {
                String[] split = Paths.splitArtistTitle(Paths.baseOf(s.file.getName()));
                if (split != null) {
                    if (s.title == null) s.title = split[1];
                    if (s.artist == null) s.artist = split[0];
                }
            }
        } catch (Exception e) {
            // Unreadable / unsupported file: fall back to file name, no cover.
            Logs.b("meta: unreadable " + s.file.getName() + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    public static String sha1(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] b = md.digest(text.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(text.hashCode());
        }
    }

    /** Crops the middle square of the bitmap, scales it down to max and writes jpeg. */
    public static boolean saveSquare(Bitmap src, File out, int max) {
        if (src == null) return false;
        try {
            int w = src.getWidth();
            int h = src.getHeight();
            int side = Math.min(w, h);
            int x = (w - side) / 2;
            int y = (h - side) / 2;
            Bitmap square = Bitmap.createBitmap(src, x, y, side, side);
            int target = Math.min(max, side);
            if (side != target) {
                square = Bitmap.createScaledBitmap(square, target, target, true);
            }
            File dir = out.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            FileOutputStream fos = new FileOutputStream(out);
            try {
                square.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            } finally {
                fos.close();
            }
            return out.length() > 0;
        } catch (IOException | OutOfMemoryError e) {
            return false;
        }
    }

    public static Bitmap load(String path, int max) {
        if (path == null) return null;
        try {
            if (!new File(path).isFile()) return null;
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, probe);
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sampleSize(probe.outWidth, probe.outHeight, max);
            return BitmapFactory.decodeFile(path, opt);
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
}
