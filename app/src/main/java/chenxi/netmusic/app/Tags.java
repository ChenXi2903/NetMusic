package chenxi.netmusic.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;

/** Minimal ID3v2.3 writer used when the user renames a song or edits its artist. */
public final class Tags {

    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final Charset UTF16 = Charset.forName("UTF-16LE");

    private Tags() { }

    public static boolean canWrite(File f) {
        return "mp3".equals(Paths.extOf(f.getName()));
    }

    /** Rewrites the whole ID3v2 tag of an mp3 with the given title / artist (null keeps nothing). */
    public static boolean write(File f, String title, String artist) {
        if (!canWrite(f)) return false;
        File tmp = new File(f.getParentFile(), f.getName() + ".tagtmp");
        RandomAccessFile raf = null;
        FileOutputStream out = null;
        try {
            raf = new RandomAccessFile(f, "r");
            byte[] head = new byte[10];
            long audioStart = 0;
            int n = raf.read(head);
            if (n == 10 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                int size = ((head[6] & 0x7F) << 21) | ((head[7] & 0x7F) << 14)
                        | ((head[8] & 0x7F) << 7) | (head[9] & 0x7F);
                audioStart = 10 + size + (head[5] == 1 ? 10 : 0);
            }
            byte[] tag = tag(title, artist);
            out = new FileOutputStream(tmp);
            out.write(tag);
            raf.seek(audioStart);
            byte[] buf = new byte[128 * 1024];
            int r;
            while ((r = raf.read(buf)) > 0) out.write(buf, 0, r);
            out.flush();
            out.close();
            out = null;
            raf.close();
            raf = null;
            if (f.delete() && tmp.renameTo(f)) return true;
            return false;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) { }
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
            if (tmp.exists()) tmp.delete();
        }
    }

    private static byte[] tag(String title, String artist) {
        byte[] t = frame("TIT2", title);
        byte[] a = frame("TPE1", artist);
        int size = t.length + a.length;
        byte[] out = new byte[10 + size];
        out[0] = 'I'; out[1] = 'D'; out[2] = '3';
        out[3] = 3; out[4] = 0; out[5] = 0;
        out[6] = (byte) ((size >> 21) & 0x7F);
        out[7] = (byte) ((size >> 14) & 0x7F);
        out[8] = (byte) ((size >> 7) & 0x7F);
        out[9] = (byte) (size & 0x7F);
        System.arraycopy(t, 0, out, 10, t.length);
        System.arraycopy(a, 0, out, 10 + t.length, a.length);
        return out;
    }

    private static byte[] frame(String id, String value) {
        if (value == null || value.length() == 0) return new byte[0];
        byte[] text = value.getBytes(UTF16);
        int len = 1 + 2 + text.length;
        byte[] f = new byte[10 + len];
        byte[] idb = id.getBytes(ASCII);
        System.arraycopy(idb, 0, f, 0, 4);
        f[4] = (byte) ((len >> 24) & 0xFF);
        f[5] = (byte) ((len >> 16) & 0xFF);
        f[6] = (byte) ((len >> 8) & 0xFF);
        f[7] = (byte) (len & 0xFF);
        f[8] = 0;
        f[9] = 0;
        f[10] = 1;
        f[11] = (byte) 0xFF;
        f[12] = (byte) 0xFE;
        System.arraycopy(text, 0, f, 13, text.length);
        return f;
    }
}
