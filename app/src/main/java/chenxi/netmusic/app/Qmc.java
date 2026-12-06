package chenxi.netmusic.app;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * QQ Music private containers.
 *
 * <p>Two families exist and only one can be decoded without a desktop client:
 * <ul>
 *   <li><b>QMCv1</b> ({@code .qmc0 .qmc2 .qmc3 .qmc6 .qmcflac .qmcogg}) XORs the stream with a fixed
 *       256 byte table; there is no key, so this is fully portable. Implemented here.</li>
 *   <li><b>QMCv2</b> ({@code .mflac .mgg .mflac0 .mgg1} and the KuGou equivalent) encrypts the
 *       stream with a per-file key that can only be recovered from a running desktop player
 *       (Frida hook on {@code QQMusicCommon.dll}, KuGou's {@code KGMusicV3.db}). Those are only
 *       recognised here and reported as unsupported by {@link #decrypt(File, File, String)}.</li>
 * </ul>
 *
 * <p>Because a wrong table still produces output that "plays" as noise, nothing is published unless
 * the decrypted head looks like a real container and the file is big enough to be audio.
 */
public final class Qmc {

    /** Fixed QMCv1 mask table. */
    private static final int[] BOX = {
            0x77, 0x48, 0x32, 0x73, 0xDE, 0xF2, 0xC0, 0xC8, 0x95, 0xEC, 0x30, 0xB2, 0x51, 0xC3, 0xE1, 0xA0,
            0x9E, 0xE6, 0x9D, 0xCF, 0xFA, 0x7F, 0x14, 0xD1, 0xCE, 0xB8, 0xDC, 0xC3, 0x4A, 0x67, 0x93, 0xD6,
            0x28, 0xC2, 0x91, 0x70, 0xCA, 0x8D, 0xA2, 0xA4, 0xF0, 0x08, 0x61, 0x90, 0x7E, 0x6F, 0xA2, 0xE0,
            0xEB, 0xAE, 0x3E, 0xB6, 0x67, 0xC7, 0x92, 0xF4, 0x91, 0xB5, 0xF6, 0x6C, 0x5E, 0x84, 0x40, 0xF7,
            0xF3, 0x1B, 0x02, 0x7F, 0xD5, 0xAB, 0x41, 0x89, 0x28, 0xF4, 0x25, 0xCC, 0x52, 0x11, 0xAD, 0x43,
            0x68, 0xA6, 0x41, 0x8B, 0x84, 0xB5, 0xFF, 0x2C, 0x92, 0x4A, 0x26, 0xD8, 0x47, 0x6A, 0x7C, 0x95,
            0x61, 0xCC, 0xE6, 0xCB, 0xBB, 0x3F, 0x47, 0x58, 0x89, 0x75, 0xC3, 0x75, 0xA1, 0xD9, 0xAF, 0xCC,
            0x08, 0x73, 0x17, 0xDC, 0xAA, 0x9A, 0xA2, 0x16, 0x41, 0xD8, 0xA2, 0x06, 0xC6, 0x8B, 0xFC, 0x66,
            0x34, 0x9F, 0xCF, 0x18, 0x23, 0xA0, 0x0A, 0x74, 0xE7, 0x2B, 0x27, 0x70, 0x92, 0xE9, 0xAF, 0x37,
            0xE6, 0x8C, 0xA7, 0xBC, 0x62, 0x65, 0x9C, 0xC2, 0x08, 0xC9, 0x88, 0xB3, 0xF3, 0x43, 0xAC, 0x74,
            0x2C, 0x0F, 0xD4, 0xAF, 0xA1, 0xC3, 0x01, 0x64, 0x95, 0x4E, 0x48, 0x9F, 0xF4, 0x35, 0x78, 0x95,
            0x7A, 0x39, 0xD6, 0x6A, 0xA0, 0x6D, 0x40, 0xE8, 0x4F, 0xA8, 0xEF, 0x11, 0x1D, 0xF3, 0x1B, 0x3F,
            0x3F, 0x07, 0xDD, 0x6F, 0x5B, 0x19, 0x30, 0x19, 0xFB, 0xEF, 0x0E, 0x37, 0xF0, 0x0E, 0xCD, 0x16,
            0x49, 0xFE, 0x53, 0x47, 0x13, 0x1A, 0xBD, 0xA4, 0xF1, 0x40, 0x19, 0x60, 0x0E, 0xED, 0x68, 0x09,
            0x06, 0x5F, 0x4D, 0xCF, 0x3D, 0x1A, 0xFE, 0x20, 0x77, 0xE4, 0xD9, 0xDA, 0xF9, 0xA4, 0x2B, 0x76,
            0x1C, 0x71, 0xDB, 0x00, 0xBC, 0xFD, 0x0C, 0x6C, 0xA5, 0x47, 0xF7, 0xF6, 0x00, 0x79, 0x4A, 0x11,
    };

    /** QMCv1 containers we can decode without any key. */
    private static final String[] STATIC_EXT = {
            "qmc0", "qmc2", "qmc3", "qmc6", "qmcflac", "qmcogg",
    };

    /** Containers that need a desktop player to recover the key. */
    private static final String[] KEYED_EXT = {
            "mflac", "mflac0", "mgg", "mgg0", "mgg1", "mggl", "mflach",
            "kgm", "kgma", "kgmflac", "kgg", "vpr", "kwm",
    };

    private static final int CHUNK = 256 * 1024;
    private static final long MIN_BYTES = 2048;

    private Qmc() { }

    /** Extensions handled by this class at all (decodable or not). */
    public static boolean isStatic(String ext) {
        String e = norm(ext);
        for (String s : STATIC_EXT) if (s.equals(e)) return true;
        return false;
    }

    /** True when the container is known to require a key we cannot obtain on-device. */
    public static boolean isKeyed(String ext) {
        String e = norm(ext);
        for (String s : KEYED_EXT) if (s.equals(e)) return true;
        return false;
    }

    /**
     * Decrypts a QMCv1 container into {@code dir}. NCM is handled by {@link Ncm}; keyed containers
     * return null so the caller can report "not supported" instead of writing broken audio.
     *
     * @return the produced file, or null when the input cannot be converted
     */
    public static File decrypt(File src, File dir, String baseName) {
        if (src == null || !src.isFile()) return null;
        String ext = norm(Paths.extOf(src.getName()));
        if (isKeyed(ext)) {
            Logs.b("qmc: <" + ext + "> needs a desktop key, skipped " + src.getName());
            return null;
        }
        if (!isStatic(ext)) return null;

        File out = new File(dir, baseName + ".bin");
        InputStream in = null;
        OutputStream os = null;
        try {
            in = new FileInputStream(src);
            os = new FileOutputStream(out);
            byte[] buf = new byte[CHUNK];
            long offset = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                for (int i = 0; i < n; i++) {
                    long pos = offset + i;
                    if (pos > 0x7FFF) pos %= 0x7FFF;
                    int idx = (int) ((pos * pos + 27) & 0xFF);
                    buf[i] = (byte) (buf[i] ^ BOX[idx]);
                }
                os.write(buf, 0, n);
                offset += n;
            }
            os.flush();
        } catch (Exception e) {
            Logs.e("qmc: decrypt " + src.getName(), e);
            closeQuietly(in);
            closeQuietly(os);
            out.delete();
            return null;
        } finally {
            closeQuietly(in);
            closeQuietly(os);
        }

        if (out.length() < MIN_BYTES) {
            Logs.b("qmc: output too small (" + out.length() + " B) " + src.getName());
            out.delete();
            return null;
        }
        String real = detectExt(out);
        if (real == null) {
            Logs.b("qmc: unknown container after decrypt " + src.getName());
            out.delete();
            return null;
        }
        File target = new File(dir, baseName + "." + real);
        int n = 1;
        while (target.exists()) {
            target = new File(dir, baseName + " (" + n + ")." + real);
            n++;
        }
        if (!out.renameTo(target)) {
            try {
                Lib.copyFile(out, target);
            } catch (Exception e) {
                Logs.e("qmc: rename " + src.getName(), e);
            }
            out.delete();
        }
        if (!target.isFile() || target.length() < MIN_BYTES) {
            target.delete();
            return null;
        }
        Logs.b("qmc: " + src.getName() + " -> " + target.getName()
                + " (" + target.length() + " B)");
        return target;
    }

    /** Guesses the container from the first bytes of the decrypted stream. */
    static String detectExt(File f) {
        byte[] head = new byte[64];
        int n = 0;
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            n = in.read(head);
        } catch (Exception e) {
            return null;
        } finally {
            closeQuietly(in);
        }
        if (n < 12) return null;
        if (head[0] == 'f' && head[1] == 'L' && head[2] == 'a' && head[3] == 'C') return "flac";
        if (head[0] == 'O' && head[1] == 'g' && head[2] == 'g' && head[3] == 'S') return "ogg";
        if (head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F') return "wav";
        if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') return "mp3";
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0) return "mp3";
        for (int i = 0; i + 4 <= n; i++) {
            if (head[i] == 'f' && head[i + 1] == 't' && head[i + 2] == 'y' && head[i + 3] == 'p') {
                return "m4a";
            }
        }
        return null;
    }

    private static String norm(String ext) {
        return ext == null ? "" : ext.toLowerCase(Locale.US);
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (Exception e) {
            Logs.b("qmc: close failed (" + e.getClass().getSimpleName() + ")");
        }
    }
}
