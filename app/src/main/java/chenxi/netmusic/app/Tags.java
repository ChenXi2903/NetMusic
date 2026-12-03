package chenxi.netmusic.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.io.UnsupportedEncodingException;

/**
 * Minimal ID3v2.3 writer: title, artist and the embedded cover (APIC frame).
 *
 * <p>The picture lives inside the mp3 itself — that is where every other player looks for it, so
 * the app never keeps a second copy on disk.</p>
 */
public final class Tags {

    private static final java.nio.charset.Charset ASCII = java.nio.charset.Charset.forName("US-ASCII");
    private static final java.nio.charset.Charset UTF16 = java.nio.charset.Charset.forName("UTF-16LE");

    private Tags() { }

    public static boolean canWrite(File f) {
        String ext = Paths.extOf(f.getName());
        return "mp3".equals(ext) || "flac".equals(ext);
    }

    /** Rewrites title / artist only, keeping the rest of the tags intact. */
    public static boolean write(File f, String title, String artist) {
        if (FlacTags.canWrite(f)) return FlacTags.write(f, title, artist);
        return writeFull(f, title, artist, null, null);
    }

    /**
     * Rewrites the whole ID3v2 tag with the given fields. {@code art} == null drops the picture;
     * pass the current bytes to keep it. mp3 only — FLAC goes through {@link FlacTags}.
     */
    public static boolean writeFull(File f, String title, String artist, byte[] art, String mime) {
        if (!"mp3".equals(Paths.extOf(f.getName()))) return false;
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
                // Only ID3v2.4 may carry a 10-byte footer past the tag; bit 0x01 of the flags byte
                // means "unsynchronisation", not "footer". Treating it as a footer cut 10 bytes of
                // audio off unsynchronised files.
                boolean footer = head[3] == 4 && (head[5] & 0x10) != 0;
                audioStart = 10 + size + (footer ? 10 : 0);
            }
            byte[] tag = tag(title, artist, art, mime);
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
            Logs.e("tags: write " + f.getName(), e);
            return false;
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) { }
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
            if (tmp.exists()) tmp.delete();
        }
    }

    private static byte[] tag(String title, String artist, byte[] art, String mime) {
        byte[] t = frame("TIT2", title);
        byte[] a = frame("TPE1", artist);
        byte[] p = art == null || art.length == 0 ? new byte[0] : apic(art, mime);
        int size = t.length + a.length + p.length;
        byte[] out = new byte[10 + size];
        out[0] = 'I'; out[1] = 'D'; out[2] = '3';
        out[3] = 3; out[4] = 0; out[5] = 0;
        out[6] = (byte) ((size >> 21) & 0x7F);
        out[7] = (byte) ((size >> 14) & 0x7F);
        out[8] = (byte) ((size >> 7) & 0x7F);
        out[9] = (byte) (size & 0x7F);
        int at = 10;
        System.arraycopy(t, 0, out, at, t.length); at += t.length;
        System.arraycopy(a, 0, out, at, a.length); at += a.length;
        System.arraycopy(p, 0, out, at, p.length);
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

    /** APIC frame: encoding(1) mime\0 pictureType(1) description\0 data. */
    private static byte[] apic(byte[] art, String mime) {
        byte[] m;
        try {
            m = (mime == null || mime.length() == 0 ? "image/jpeg" : mime).getBytes(ASCII);
        } catch (Exception e) {
            m = "image/jpeg".getBytes();
        }
        int len = 1 + m.length + 1 + 1 + 1 + art.length;
        byte[] f = new byte[10 + len];
        byte[] idb = "APIC".getBytes(ASCII);
        System.arraycopy(idb, 0, f, 0, 4);
        f[4] = (byte) ((len >> 24) & 0xFF);
        f[5] = (byte) ((len >> 16) & 0xFF);
        f[6] = (byte) ((len >> 8) & 0xFF);
        f[7] = (byte) (len & 0xFF);
        f[8] = 0;
        f[9] = 0;
        int at = 10;
        f[at++] = 0;                                  // ISO-8859-1
        System.arraycopy(m, 0, f, at, m.length); at += m.length;
        f[at++] = 0;                                  // mime terminator
        f[at++] = 3;                                  // front cover
        f[at++] = 0;                                  // empty description
        System.arraycopy(art, 0, f, at, art.length);
        return f;
    }
}
