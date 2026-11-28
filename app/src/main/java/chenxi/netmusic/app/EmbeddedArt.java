package chenxi.netmusic.app;

import java.io.File;
import java.io.RandomAccessFile;

/**
 * Second cover source for when MediaMetadataRetriever refuses to hand out the picture.
 *
 * <p>Retriever support differs per ROM: some builds return null for flac, some for files with
 * an APIC frame it does not like. Walking the container itself is cheap (a few header reads) and
 * gives the same bytes, so it is used as a fallback only.</p>
 */
public final class EmbeddedArt {

    private static final int MAX_ART_BYTES = 8 * 1024 * 1024;

    private EmbeddedArt() { }

    /** Returns the raw picture bytes stored in the container, or null. Never throws. */
    public static byte[] bytes(File f) {
        if (f == null || !f.isFile()) return null;
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            byte[] head = new byte[12];
            int n = raf.read(head);
            if (n >= 4 && head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') {
                return fromFlac(raf);
            }
            if (n >= 3 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
                return fromId3(raf);
            }
        } catch (Exception e) {
            Logs.b("art: read " + f.getName() + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            if (raf != null) try { raf.close(); } catch (Exception ignored) { }
        }
        return null;
    }

    // ------------------------------------------------------------------ flac

    /** fLaC marker, then metadata blocks: 1 byte (last|type) + 3 bytes length. Type 6 = picture. */
    private static byte[] fromFlac(RandomAccessFile raf) throws Exception {
        raf.seek(4);
        for (int guard = 0; guard < 64; guard++) {
            int flag = raf.readUnsignedByte();
            int len = (raf.readUnsignedByte() << 16) | (raf.readUnsignedByte() << 8) | raf.readUnsignedByte();
            int type = flag & 0x7F;
            if (len < 0 || len > 64 * 1024 * 1024) return null;
            if (type == 6) {
                long start = raf.getFilePointer();
                raf.skipBytes(4);                       // picture type
                int mimeLen = readInt(raf);
                if (mimeLen < 0 || mimeLen > 1024) return null;
                raf.skipBytes(mimeLen);                 // mime
                int descLen = readInt(raf);
                if (descLen < 0 || descLen > 1024 * 1024) return null;
                raf.skipBytes(descLen);                 // description
                raf.skipBytes(16);                      // width, height, depth, colors
                int dataLen = readInt(raf);
                if (dataLen <= 0 || dataLen > MAX_ART_BYTES) return null;
                byte[] out = new byte[dataLen];
                raf.readFully(out);
                return out;
            }
            raf.seek(raf.getFilePointer() + len);
            if ((flag & 0x80) != 0) return null;
        }
        return null;
    }

    // ------------------------------------------------------------------ id3

    /** ID3v2 header: "ID3" + version(2) + flags(1) + size(4, synchsafe), then frames. */
    private static byte[] fromId3(RandomAccessFile raf) throws Exception {
        raf.seek(3);
        int major = raf.readUnsignedByte();
        raf.skipBytes(1);                               // minor
        int flags = raf.readUnsignedByte();
        int tagSize = readSynchsafe(raf);
        if (tagSize <= 0 || tagSize > 64 * 1024 * 1024) return null;
        long end = 10L + tagSize;
        if ((flags & 0x40) != 0) {                      // extended header
            long ext = major >= 4 ? readSynchsafe(raf) : readInt(raf);
            if (major == 3) ext += 4;
            raf.seek(raf.getFilePointer() + ext);
        }
        while (raf.getFilePointer() + 10 < end) {
            byte[] id = new byte[4];
            raf.readFully(id);
            String frameId = new String(id, "ISO-8859-1");
            if (frameId.charAt(0) == 0) return null;
            long size = major >= 4 ? readSynchsafe(raf) : (readInt(raf) & 0xFFFFFFFFL);
            raf.skipBytes(2);                           // flags
            if (size <= 0 || size > end) return null;
            if ("APIC".equals(frameId) || "PIC ".equals(frameId)) {
                return readApic(raf, (int) size, frameId.startsWith("PIC"));
            }
            raf.seek(raf.getFilePointer() + size);
        }
        return null;
    }

    private static byte[] readApic(RandomAccessFile raf, int size, boolean legacyPic) throws Exception {
        long stop = raf.getFilePointer() + size;
        raf.skipBytes(1);                               // text encoding
        if (legacyPic) raf.skipBytes(3);                // 3 byte image format
        else {
            // mime is a NUL terminated ISO-8859-1 string
            while (raf.getFilePointer() < stop && raf.readUnsignedByte() != 0) { /* skip */ }
        }
        raf.skipBytes(1);                               // picture type byte
        // description, NUL terminated, encoding aware enough to stop on the terminator
        while (raf.getFilePointer() < stop) {
            int b = raf.readUnsignedByte();
            if (b == 0) break;
        }
        long left = stop - raf.getFilePointer();
        if (left <= 0 || left > MAX_ART_BYTES) return null;
        byte[] out = new byte[(int) left];
        raf.readFully(out);
        return out;
    }

    private static int readInt(RandomAccessFile raf) throws Exception {
        return (raf.readUnsignedByte() << 24) | (raf.readUnsignedByte() << 16)
                | (raf.readUnsignedByte() << 8) | raf.readUnsignedByte();
    }

    private static int readSynchsafe(RandomAccessFile raf) throws Exception {
        int a = raf.readUnsignedByte();
        int b = raf.readUnsignedByte();
        int c = raf.readUnsignedByte();
        int d = raf.readUnsignedByte();
        return ((a & 0x7F) << 21) | ((b & 0x7F) << 14) | ((c & 0x7F) << 7) | (d & 0x7F);
    }
}
