package chenxi.netmusic.app;

import java.io.File;
import java.io.RandomAccessFile;
import java.security.MessageDigest;

/**
 * Content identity for audio files.
 *
 * <p>Two imports of the same song must not become two songs: the library stores every file once,
 * and a re-import has to land on the copy that is already there. Comparing names is not enough
 * (users rename files, and our own duplicate naming adds " (n)" suffixes), so we hash the head and
 * tail of the payload together with its exact length. Head and tail are where a decoder actually
 * reads from, so identical (length, head, tail) means identical audio for our purposes without
 * paying for a full-file hash on 80 MB flac files.
 */
public final class Content {

    private static final int HEAD = 256 * 1024;
    private static final int TAIL = 64 * 1024;

    private Content() { }

    /** Stable identity of the file content, or null when it cannot be read. */
    public static String fingerprint(File f) {
        if (f == null || !f.isFile()) return null;
        long len = f.length();
        RandomAccessFile raf = null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            raf = new RandomAccessFile(f, "r");
            int headLen = (int) Math.min(len, HEAD);
            if (headLen > 0) {
                byte[] head = new byte[headLen];
                raf.readFully(head, 0, headLen);
                md.update(head, 0, headLen);
            }
            if (len > headLen) {
                int tailLen = (int) Math.min(len - headLen, TAIL);
                raf.seek(len - tailLen);
                byte[] tail = new byte[tailLen];
                raf.readFully(tail, 0, tailLen);
                md.update(tail, 0, tailLen);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(Long.toString(len)).append(':');
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            Logs.b("content: unreadable " + f.getName() + " (" + e.getClass().getSimpleName() + ")");
            return null;
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Exception ignored) { }
            }
        }
    }
}
