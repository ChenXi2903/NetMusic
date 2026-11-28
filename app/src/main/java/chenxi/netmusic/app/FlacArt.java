package chenxi.netmusic.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;

/**
 * Writes cover art into a FLAC file so every player sees it, not just this app.
 *
 * <p>The container keeps a chain of metadata blocks in front of the frames; the last one has a
 * flag bit set. A PICTURE block (type 6) is appended at the end of that chain, right before the
 * first audio frame, and the old last block loses its flag.</p>
 */
public final class FlacArt {

    private static final int TYPE_PICTURE = 6;
    private static final int MAX_BLOCKS = 64;

    private FlacArt() { }

    /** Inserts {@code art} as the front cover. Returns true when the file was rewritten. */
    public static boolean insert(File flac, byte[] art, String mime) {
        if (flac == null || !flac.isFile() || art == null || art.length == 0) return false;
        File tmp = null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(flac, "r");
            byte[] head = new byte[4];
            raf.readFully(head);
            if (head[0] != 'f' || head[1] != 'L' || head[2] != 'a' || head[3] != 'C') return false;

            // Walk the block chain and remember each header so the last flag can be cleared.
            long[] blockStart = new long[MAX_BLOCKS];
            int[] blockLen = new int[MAX_BLOCKS];
            boolean[] blockLast = new boolean[MAX_BLOCKS];
            int count = 0;
            long pos = 4;
            long audioStart = -1;
            while (count < MAX_BLOCKS) {
                raf.seek(pos);
                byte[] h = new byte[4];
                if (raf.read(h) != 4) break;
                int len = ((h[1] & 0xFF) << 16) | ((h[2] & 0xFF) << 8) | (h[3] & 0xFF);
                boolean last = (h[0] & 0x80) != 0;
                int type = h[0] & 0x7F;
                if (type == TYPE_PICTURE) {
                    Logs.v("flac: picture already present in " + flac.getName());
                    return false;
                }
                blockStart[count] = pos;
                blockLen[count] = len;
                blockLast[count] = last;
                count++;
                pos += 4 + len;
                if (last) {
                    audioStart = pos;
                    break;
                }
            }
            if (audioStart < 0 || count == 0) return false;

            byte[] picture = pictureBlock(art, mime);
            tmp = new File(flac.getParentFile(), flac.getName() + ".arttmp");
            FileOutputStream os = new FileOutputStream(tmp);
            try {
                os.write(head);
                byte[] buf = new byte[64 * 1024];
                for (int i = 0; i < count; i++) {
                    raf.seek(blockStart[i]);
                    int total = 4 + blockLen[i];
                    int type = blockLen[i];
                    // header
                    byte[] bh = new byte[4];
                    raf.readFully(bh);
                    // the old last block must stop pretending it is last
                    bh[0] = (byte) (bh[0] & 0x7F);
                    os.write(bh);
                    int left = type;
                    while (left > 0) {
                        int n = Math.min(left, buf.length);
                        raf.readFully(buf, 0, n);
                        os.write(buf, 0, n);
                        left -= n;
                    }
                    if (total < 0) return false;
                }
                os.write(picture);
                // audio frames, straight copy
                raf.seek(audioStart);
                int n;
                while ((n = raf.read(buf)) > 0) os.write(buf, 0, n);
            } finally {
                os.close();
            }

            raf.close();
            raf = null;
            if (flac.delete()) {
                if (tmp.renameTo(flac)) {
                    Logs.v("flac: cover embedded " + art.length + " B in " + flac.getName());
                    return true;
                }
                Logs.b("flac: rename failed after embed " + flac.getName());
            } else {
                Logs.b("flac: delete failed before embed " + flac.getName());
            }
            return false;
        } catch (Exception e) {
            Logs.e("flac: embed " + (flac == null ? "?" : flac.getName()), e);
            return false;
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception ignored) { }
            if (tmp != null && tmp.isFile()) {
                boolean ok = flac != null && flac.isFile();
                if (!ok) {
                    // The original is gone: keep the rewritten file rather than losing audio.
                    tmp.renameTo(flac);
                } else {
                    tmp.delete();
                }
            }
        }
    }

    /** Builds the 4 byte header + body of a PICTURE block (type 3 = front cover). */
    private static byte[] pictureBlock(byte[] art, String mime) {
        int[] wh = jpegSize(art);
        byte[] mimeBytes = (mime == null ? "image/jpeg" : mime).getBytes();
        int body = 4 + 4 + mimeBytes.length + 4 + 4 * 4 + 4 + art.length;
        byte[] out = new byte[4 + body];
        int p = 0;
        out[p++] = (byte) (0x80 | TYPE_PICTURE); // last block
        out[p++] = (byte) ((body >> 16) & 0xFF);
        out[p++] = (byte) ((body >> 8) & 0xFF);
        out[p++] = (byte) (body & 0xFF);
        p = putInt(out, p, 3);                       // picture type: front cover
        p = putInt(out, p, mimeBytes.length);
        System.arraycopy(mimeBytes, 0, out, p, mimeBytes.length);
        p += mimeBytes.length;
        p = putInt(out, p, 0);                       // description length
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

    /** Reads width/height out of a JPEG; returns {0,0} when the markers are not recognised. */
    private static int[] jpegSize(byte[] b) {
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
