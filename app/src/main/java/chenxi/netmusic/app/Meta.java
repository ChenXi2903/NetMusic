package chenxi.netmusic.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;

/** Reads tags / cover art from media files and keeps a small on-disk cover cache. */
public final class Meta {

    public static final int COVER_MAX = 600;

    private Meta() { }

    /** Fills title / artist / duration / cover for the given song. Never throws. */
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
            File cover = coverFile(s.rel);
            if (!cover.isFile() || cover.length() == 0) {
                // A converted file (ncm -> flac) has no embedded picture: the decryptor wrote the
                // artwork from the container beside the audio instead, so look there first.
                byte[] art = sidecarCover(s.file);
                if (art == null || art.length == 0) art = r.getEmbeddedPicture();
                if (art == null || art.length == 0) {
                    // Some ROM builds hand back null for flac / for tags they dislike; reading
                    // the container ourselves gives the same picture without the retriever.
                    art = EmbeddedArt.bytes(s.file);
                }
                if (art != null && art.length > 0) {
                    if (writeCover(art, cover)) s.cover = cover.getAbsolutePath();
                }
            } else {
                s.cover = cover.getAbsolutePath();
            }
        } catch (Exception e) {
            // Unreadable / unsupported file: fall back to file name, no cover.
            Logs.b("meta: unreadable " + s.file.getName() + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            try { r.release(); } catch (Exception ignored) { }
        }
    }

    /** Reads "<name>.cover.jpg" / ".cover.png" written next to the audio by the decryptor. */
    private static byte[] sidecarCover(File audio) {
        if (audio == null) return null;
        File dir = audio.getParentFile();
        if (dir == null) return null;
        String base = Paths.baseOf(audio.getName());
        for (String ext : new String[] { ".cover.jpg", ".cover.png" }) {
            File f = new File(dir, base + ext);
            if (!f.isFile() || f.length() == 0) continue;
            try {
                byte[] b = new byte[(int) f.length()];
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                try {
                    int off = 0;
                    while (off < b.length) {
                        int n = in.read(b, off, b.length - off);
                        if (n <= 0) break;
                        off += n;
                    }
                } finally {
                    in.close();
                }
                if (b.length > 0) {
                    Logs.v("meta: cover sidecar " + f.getName() + " " + b.length + " B");
                    return b;
                }
            } catch (Exception e) {
                Logs.b("meta: sidecar " + f.getName() + " (" + e.getClass().getSimpleName() + ")");
            }
        }
        return null;
    }

    public static File coverFile(String rel) {
        return new File(Paths.coversDir(), sha1(rel) + ".jpg");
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

    public static boolean writeCover(byte[] data, File out) {
        if (data == null || data.length == 0) return false;
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, probe);
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return false;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sampleSize(probe.outWidth, probe.outHeight, COVER_MAX);
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
            return saveSquare(bmp, out, COVER_MAX);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean writeCoverFromFile(File src, File out, int max) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(src.getAbsolutePath(), probe);
            if (probe.outWidth <= 0 || probe.outHeight <= 0) return false;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sampleSize(probe.outWidth, probe.outHeight, max);
            Bitmap bmp = BitmapFactory.decodeFile(src.getAbsolutePath(), opt);
            return saveSquare(bmp, out, max);
        } catch (Exception e) {
            return false;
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
