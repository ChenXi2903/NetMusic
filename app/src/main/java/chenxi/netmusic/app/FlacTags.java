package chenxi.netmusic.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Vorbis-comment (type 4) writer for FLAC: fixes TITLE / ARTIST in place, keeps every other block
 * (STREAMINFO, SEEKTABLE, PICTURE …) byte for byte.
 *
 * <p>Without this, renaming a FLAC only changed the file name while the list kept showing the old
 * tag, because {@link Meta#read} prefers the Vorbis comment over the file name.
 */
public final class FlacTags {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int TYPE_VORBIS = 4;
    private static final int MAX_BLOCKS = 128;

    private FlacTags() { }

    public static boolean canWrite(File f) {
        return "flac".equals(Paths.extOf(f.getName()));
    }

    /** Rewrites TITLE / ARTIST; returns false on anything unexpected (file left untouched). */
    public static boolean write(File f, String title, String artist) {
        if (!canWrite(f)) return false;
        File tmp = new File(f.getParentFile(), f.getName() + ".flactmp");
        RandomAccessFile in = null;
        FileOutputStream out = null;
        try {
            in = new RandomAccessFile(f, "r");
            byte[] magic = new byte[4];
            if (in.read(magic) != 4 || magic[0] != 'f' || magic[1] != 'L'
                    || magic[2] != 'a' || magic[3] != 'C') {
                return false;
            }
            int count = 0;
            long[] start = new long[MAX_BLOCKS];
            int[] len = new int[MAX_BLOCKS];
            boolean[] last = new boolean[MAX_BLOCKS];
            int[] type = new int[MAX_BLOCKS];
            long pos = 4;
            boolean sawLast = false;
            while (count < MAX_BLOCKS) {
                in.seek(pos);
                int b0 = in.read();
                if (b0 < 0) return false;
                byte[] l3 = new byte[3];
                if (in.read(l3) != 3) return false;
                int size = ((l3[0] & 0xFF) << 16) | ((l3[1] & 0xFF) << 8) | (l3[2] & 0xFF);
                start[count] = pos;
                len[count] = size;
                type[count] = b0 & 0x7F;
                last[count] = (b0 & 0x80) != 0;
                count++;
                pos += 4L + size;
                if (last[count - 1]) {
                    sawLast = true;
                    break;
                }
            }
            if (!sawLast) return false;
            long audioStart = pos;

            List<String> comments = new ArrayList<>();
            byte[] vendor = "NetMusic".getBytes(UTF8);
            for (int i = 0; i < count; i++) {
                if (type[i] != TYPE_VORBIS) continue;
                byte[] body = new byte[len[i]];
                in.seek(start[i] + 4);
                in.readFully(body);
                byte[] v = parse(body, comments);
                if (v != null && v.length > 0) vendor = v;
                break;
            }
            put(comments, "TITLE", title);
            put(comments, "ARTIST", artist);
            byte[] vc = build(vendor, comments);

            out = new FileOutputStream(tmp);
            out.write(new byte[]{'f', 'L', 'a', 'C'});
            for (int i = 0; i < count; i++) {
                if (type[i] == TYPE_VORBIS) continue;
                byte[] body = new byte[len[i]];
                in.seek(start[i] + 4);
                in.readFully(body);
                out.write(header(type[i], body.length, false));
                out.write(body);
            }
            out.write(header(TYPE_VORBIS, vc.length, true));
            out.write(vc);
            in.seek(audioStart);
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            if (f.delete() && tmp.renameTo(f)) return true;
            if (tmp.exists()) tmp.renameTo(f);   // last resort: put something back
            return false;
        } catch (Exception e) {
            Logs.e("flac tags: " + f.getName(), e);
            return false;
        } finally {
            try { if (out != null) out.close(); } catch (Exception ignored) { }
            try { if (in != null) in.close(); } catch (Exception ignored) { }
            if (tmp.exists()) tmp.delete();
        }
    }

    private static byte[] header(int type, int size, boolean isLast) {
        return new byte[]{
                (byte) ((isLast ? 0x80 : 0) | (type & 0x7F)),
                (byte) ((size >> 16) & 0xFF),
                (byte) ((size >> 8) & 0xFF),
                (byte) (size & 0xFF)
        };
    }

    /** Reads vendor + comments; returns the vendor string bytes, or null when malformed. */
    private static byte[] parse(byte[] body, List<String> out) {
        int at = 0;
        if (body.length < 8) return null;
        int vendorLen = le32(body, at);
        at += 4;
        if (vendorLen < 0 || at + vendorLen + 4 > body.length) return null;
        byte[] vendor = new byte[vendorLen];
        System.arraycopy(body, at, vendor, 0, vendorLen);
        at += vendorLen;
        int n = le32(body, at);
        at += 4;
        if (n < 0) return vendor;
        for (int i = 0; i < n && at + 4 <= body.length; i++) {
            int l = le32(body, at);
            at += 4;
            if (l < 0 || at + l > body.length) return vendor;
            String s = new String(body, at, l, UTF8);
            at += l;
            if (s.indexOf('=') <= 0) continue;
            out.add(s);
        }
        return vendor;
    }

    /** Replaces an existing KEY=… comment, or appends one. */
    private static void put(List<String> comments, String key, String value) {
        if (value == null) return;
        String prefix = key.toUpperCase(Locale.ROOT) + "=";
        int at = -1;
        for (int i = 0; i < comments.size(); i++) {
            String c = comments.get(i);
            int eq = c.indexOf('=');
            if (eq > 0 && c.substring(0, eq).toUpperCase(Locale.ROOT).equals(key.toUpperCase(Locale.ROOT))) {
                at = i;
                break;
            }
        }
        if (value.length() == 0) {
            if (at >= 0) comments.remove(at);
            return;
        }
        if (at >= 0) comments.set(at, prefix + value);
        else comments.add(prefix + value);
    }

    private static byte[] build(byte[] vendor, List<String> comments) {
        int size = 4 + vendor.length + 4;
        List<byte[]> items = new ArrayList<>();
        for (String c : comments) {
            byte[] b = c.getBytes(UTF8);
            items.add(b);
            size += 4 + b.length;
        }
        byte[] out = new byte[size];
        int at = 0;
        at = putLe32(out, at, vendor.length);
        System.arraycopy(vendor, 0, out, at, vendor.length);
        at += vendor.length;
        at = putLe32(out, at, items.size());
        for (byte[] b : items) {
            at = putLe32(out, at, b.length);
            System.arraycopy(b, 0, out, at, b.length);
            at += b.length;
        }
        return out;
    }

    private static int le32(byte[] b, int at) {
        if (at + 4 > b.length) return -1;
        return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8)
                | ((b[at + 2] & 0xFF) << 16) | ((b[at + 3] & 0xFF) << 24);
    }

    private static int putLe32(byte[] b, int at, int v) {
        b[at] = (byte) (v & 0xFF);
        b[at + 1] = (byte) ((v >> 8) & 0xFF);
        b[at + 2] = (byte) ((v >> 16) & 0xFF);
        b[at + 3] = (byte) ((v >> 24) & 0xFF);
        return at + 4;
    }
}
