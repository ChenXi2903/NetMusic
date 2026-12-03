package chenxi.netmusic.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;

/**
 * Writes cover artwork into a FLAC file, replacing whatever picture was there.
 *
 * <p>The container keeps a chain of metadata blocks in front of the audio frames; the last one
 * carries a "last" flag. A PICTURE block (type 6) lives in that chain — that is exactly where every
 * other player reads the cover from, so the app stores the user's picture there instead of keeping
 * a side file.</p>
 */
public final class FlacArt {

    private static final int TYPE_PICTURE = 6;
    private static final int MAX_BLOCKS = 128;

    private FlacArt() { }

    /** True when {@code flac} already carries a picture block. */
    public static boolean hasPicture(File flac) {
        Chain chain = read(flac);
        return chain != null && chain.picture >= 0;
    }

    /**
     * Puts {@code art} in as the front cover, replacing an existing picture block.
     * Returns true when the file was rewritten.
     */
    public static boolean put(File flac, byte[] art, String mime) {
        if (flac == null || !flac.isFile() || art == null || art.length == 0) return false;
        Chain chain = read(flac);
        if (chain == null) return false;
        File tmp = new File(flac.getParentFile(), flac.getName() + ".arttmp");
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(flac, "r");
            FileOutputStream os = new FileOutputStream(tmp);
            try {
                os.write(new byte[] { 'f', 'L', 'a', 'C' });
                byte[] buf = new byte[64 * 1024];
                byte[] picture = pictureBlock(art, mime);
                for (int i = 0; i < chain.count; i++) {
                    if (i == chain.picture) continue; // drop the old picture
                    raf.seek(chain.start[i]);
                    byte[] h = new byte[4];
                    raf.readFully(h);
                    // The picture is appended last, so every other block loses the "last" flag;
                    // leaving it set would make decoders treat the picture as the first frame.
                    h[0] = (byte) (h[0] & 0x7F);
                    os.write(h);
                    int left = chain.len[i];
                    while (left > 0) {
                        int n = Math.min(left, buf.length);
                        raf.readFully(buf, 0, n);
                        os.write(buf, 0, n);
                        left -= n;
                    }
                }
                os.write(picture);
                raf.seek(chain.audioStart);
                int n;
                while ((n = raf.read(buf)) > 0) os.write(buf, 0, n);
            } finally {
                os.close();
            }
            raf.close();
            raf = null;
            if (tmp.length() > flac.length()) {
                // Picture replaced a smaller one; still fine, but say so when it grows a lot.
                Logs.v("flac: picture rewritten, " + tmp.length() + " B");
            }
            if (flac.delete() && tmp.renameTo(flac)) {
                Logs.b("flac: cover stored " + art.length + " B in " + flac.getName());
                return true;
            }
            Logs.b("flac: swap failed for " + flac.getName());
            return false;
        } catch (Exception e) {
            Logs.e("flac: put " + (flac == null ? "?" : flac.getName()), e);
            return false;
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception ignored) { }
            if (tmp.isFile()) {
                if (flac != null && !flac.isFile()) tmp.renameTo(flac); // never lose the audio
                else tmp.delete();
            }
        }
    }

    /** Parsed metadata chain: block offsets, lengths, picture index and where the frames start. */
    private static final class Chain {
        int count;
        long[] start = new long[MAX_BLOCKS];
        int[] len = new int[MAX_BLOCKS];
        int picture = -1;
        long audioStart = -1;
    }

    private static Chain read(File flac) {
        if (flac == null || !flac.isFile()) return null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(flac, "r");
            byte[] head = new byte[4];
            if (raf.read(head) != 4) return null;
            if (head[0] != 'f' || head[1] != 'L' || head[2] != 'a' || head[3] != 'C') return null;
            Chain c = new Chain();
            long pos = 4;
            while (c.count < MAX_BLOCKS) {
                raf.seek(pos);
                byte[] h = new byte[4];
                if (raf.read(h) != 4) return null;
                int len = ((h[1] & 0xFF) << 16) | ((h[2] & 0xFF) << 8) | (h[3] & 0xFF);
                boolean last = (h[0] & 0x80) != 0;
                int type = h[0] & 0x7F;
                if (type == TYPE_PICTURE) c.picture = c.count;
                c.start[c.count] = pos;
                c.len[c.count] = len;
                c.count++;
                pos += 4 + len;
                if (last) {
                    c.audioStart = pos;
                    return c;
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception ignored) { }
        }
    }

    /** Builds the 4 byte header + body of a PICTURE block (type 3 = front cover). */
    private static byte[] pictureBlock(byte[] art, String mime) {
        int[] wh = jpegSize(art);
        byte[] mimeBytes = (mime == null ? "image/jpeg" : mime).getBytes();
        int body = 4 + 4 + mimeBytes.length + 4 + 4 * 4 + 4 + art.length;
        byte[] out = new byte[4 + body];
        int p = 0;
        out[p++] = (byte) (0x80 | TYPE_PICTURE);
        out[p++] = (byte) ((body >> 16) & 0xFF);
        out[p++] = (byte) ((body >> 8) & 0xFF);
        out[p++] = (byte) (body & 0xFF);
        p = putInt(out, p, 3);
        p = putInt(out, p, mimeBytes.length);
        System.arraycopy(mimeBytes, 0, out, p, mimeBytes.length);
        p += mimeBytes.length;
        p = putInt(out, p, 0);
        p = putInt(out, p, wh[0]);
        p = putInt(out, p, wh[1]);
        p = putInt(out, p, 24);
        p = putInt(out, p, 0);
        p = putInt(out, p, art.length);
        System.arraycopy(art, 0, out, p, art.length);
        return out;
    }

    private static int putInt(byte[] b, int p, int v) {
        b[p] = (byte) ((v >> 24) & 0xFF);
        b[p + 1] = (byte) ((v >> 16) & 0xFF);
        b[p + 2] = (byte) ((v >> 8) & 0xFF);
        b[p + 3] = (byte) (v & 0xFF);
        return p + 4;
    }

    /** Reads width/height from a JPEG or PNG; returns {0,0} when the header is not recognised. */
    private static int[] jpegSize(byte[] b) {
        if (b.length > 24 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            // PNG: 8-byte signature, then IHDR with width/height as big-endian ints.
            int w = ((b[16] & 0xFF) << 24) | ((b[17] & 0xFF) << 16)
                    | ((b[18] & 0xFF) << 8) | (b[19] & 0xFF);
            int h = ((b[20] & 0xFF) << 24) | ((b[21] & 0xFF) << 16)
                    | ((b[22] & 0xFF) << 8) | (b[23] & 0xFF);
            return new int[] { w, h };
        }
        int i = 2;
        while (i + 9 < b.length) {
            if ((b[i] & 0xFF) != 0xFF) {
                i++;
                continue;
            }
            int marker = b[i + 1] & 0xFF;
            if (marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7)) {
                i += 2;
                continue;
            }
            int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
            boolean sof = marker >= 0xC0 && marker <= 0xCF
                    && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
            if (sof) {
                int h = ((b[i + 5] & 0xFF) << 8) | (b[i + 6] & 0xFF);
                int w = ((b[i + 7] & 0xFF) << 8) | (b[i + 8] & 0xFF);
                return new int[] { w, h };
            }
            i += 2 + len;
        }
        return new int[] { 0, 0 };
    }
}
