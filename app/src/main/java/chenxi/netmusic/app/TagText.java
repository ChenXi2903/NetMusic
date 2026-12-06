package chenxi.netmusic.app;

import java.io.File;
import java.io.RandomAccessFile;

/**
 * Reads title / artist straight out of the container.
 *
 * <p>{@code MediaMetadataRetriever} is the normal path, but several ROMs return null for flac
 * (and for ogg) while the tags are perfectly readable in the file itself. When that happens the
 * playlist shows the file name and "None" for the artist; parsing the container fixes it.
 */
public final class TagText {

    private TagText() { }

    /** Fills title / artist from the container when the retriever gave us nothing. */
    public static void fill(Song s) {
        if (s == null || s.file == null || !s.file.isFile()) return;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(s.file, "r");
            byte[] head = new byte[10];
            int n = raf.read(head);
            if (n >= 4 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') {
                flac(raf, s);
            } else if (n >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                id3(raf, s);
            }
        } catch (Exception e) {
            Logs.b("tags: unreadable " + s.file.getName() + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Exception ignored) { }
            }
        }
    }

    // ------------------------------------------------------------------ flac / ogg style

    /** FLAC allows one metadata block per tag type; anything past this is a malformed stream. */
    private static final int MAX_FLAC_BLOCKS = 64;

    private static void flac(RandomAccessFile raf, Song s) throws Exception {
        raf.seek(4);
        for (int blocks = 0; blocks < MAX_FLAC_BLOCKS; blocks++) {
            int header = raf.readUnsignedByte();
            int type = header & 0x7F;
            boolean last = (header & 0x80) != 0;
            int len = (raf.readUnsignedByte() << 16) | (raf.readUnsignedByte() << 8) | raf.readUnsignedByte();
            if (type == 4) {           // VORBIS_COMMENT
                byte[] body = new byte[len];
                raf.readFully(body);
                vorbisComment(body, s);
                return;
            }
            raf.seek(raf.getFilePointer() + len);
            if (last) return;
        }
    }

    /** Little-endian "vendor, count, len+KEY=value…" block. */
    private static void vorbisComment(byte[] body, Song s) {
        try {
            int pos = 0;
            int vendor = le32(body, pos);
            pos += 4 + vendor;
            if (pos + 4 > body.length) return;
            int count = le32(body, pos);
            pos += 4;
            for (int i = 0; i < count && pos + 4 <= body.length; i++) {
                int len = le32(body, pos);
                pos += 4;
                if (len < 0 || pos + len > body.length) return;
                String entry = new String(body, pos, len, "UTF-8");
                pos += len;
                int eq = entry.indexOf('=');
                if (eq <= 0) continue;
                String key = entry.substring(0, eq).toUpperCase();
                String value = entry.substring(eq + 1).trim();
                if (value.length() == 0) continue;
                if (s.title == null && (key.equals("TITLE") || key.equals("SONGNAME"))) s.title = value;
                else if (s.artist == null && (key.equals("ARTIST") || key.equals("ALBUMARTIST")
                        || key.equals("ALBUM ARTIST") || key.equals("PERFORMER"))) s.artist = value;
            }
        } catch (Exception e) {
            Logs.b("tags: vorbis comment failed");
        }
    }

    private static int le32(byte[] b, int p) {
        if (p + 4 > b.length) return 0;
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8) | ((b[p + 2] & 0xFF) << 16) | ((b[p + 3] & 0xFF) << 24);
    }

    // ------------------------------------------------------------------ id3 style

    private static void id3(RandomAccessFile raf, Song s) throws Exception {
        raf.seek(3);
        int major = raf.readUnsignedByte();
        raf.readUnsignedByte();          // revision
        int flags = raf.readUnsignedByte();
        int size = syncsafe(raf);
        long end = 10 + size;
        if ((flags & 0x40) != 0) {       // extended header
            int ext = (major >= 4) ? syncsafe(raf) : ((raf.readUnsignedByte() << 24) | (raf.readUnsignedByte() << 16)
                    | (raf.readUnsignedByte() << 8) | raf.readUnsignedByte()) + 4;
            raf.seek(raf.getFilePointer() + ext);
        }
        while (raf.getFilePointer() + 10 <= end) {
            byte[] id = new byte[4];
            raf.readFully(id);
            String name = new String(id, "US-ASCII");
            if (name.charAt(0) == 0) return;
            int frameSize = (major >= 4) ? syncsafe(raf)
                    : ((raf.readUnsignedByte() << 24) | (raf.readUnsignedByte() << 16)
                    | (raf.readUnsignedByte() << 8) | raf.readUnsignedByte());
            raf.readUnsignedByte();
            raf.readUnsignedByte();
            if (frameSize <= 0) return;
            long next = raf.getFilePointer() + frameSize;
            if (name.equals("TIT2") || name.equals("TPE1")) {
                byte[] body = new byte[Math.min(frameSize, 4096)];
                raf.readFully(body);
                String text = text(body);
                if (text != null && text.length() > 0) {
                    if (name.equals("TIT2")) {
                        if (s.title == null) s.title = text;
                    } else if (s.artist == null) {
                        s.artist = text;
                    }
                }
            }
            raf.seek(next);
        }
    }

    private static int syncsafe(RandomAccessFile raf) throws Exception {
        int a = raf.readUnsignedByte();
        int b = raf.readUnsignedByte();
        int c = raf.readUnsignedByte();
        int d = raf.readUnsignedByte();
        return (a << 21) | (b << 14) | (c << 7) | d;
    }

    /** Decodes an ID3 text frame body, honouring its encoding byte. */
    private static String text(byte[] body) {
        if (body.length < 2) return null;
        int enc = body[0] & 0xFF;
        try {
            String raw;
            if (enc == 1 || enc == 2) {
                raw = new String(body, 1, body.length - 1, enc == 1 ? "UTF-16" : "UTF-16BE");
            } else if (enc == 3) {
                raw = new String(body, 1, body.length - 1, "UTF-8");
            } else {
                raw = new String(body, 1, body.length - 1, "ISO-8859-1");
            }
            int nul = raw.indexOf('\u0000');
            if (nul >= 0) raw = raw.substring(0, nul);
            return raw.trim();
        } catch (Exception e) {
            return null;
        }
    }
}
