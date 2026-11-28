package chenxi.netmusic.app;

import android.util.Base64;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * NetEase Cloud Music .ncm -> plain audio.
 *
 * Layout: "CTENFDAM" | 2 | keyLen(LE) | key | metaLen(LE) | meta | crc(4) | ver(1) | imageSize(4) | cover | audio
 *
 * The payload is not XORed with the raw key: NetEase derives a 256 byte S-box from the key with an
 * RC4 style key schedule and decrypts byte i with a value looked up through that box. Getting this
 * wrong still produces a file of the right size, it just will not decode, so the offset is validated
 * by walking real frame headers after decryption instead of by trusting a magic at a guessed offset.
 */
public final class Ncm {

    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final byte[] CORE_KEY = "hzHRAmso5kInbaxW".getBytes(ASCII);
    private static final byte[] META_KEY = hex("2331346C6A6B5F215C5D2630553C2728");

    private Ncm() { }

    public static File decrypt(File src, File dir, String baseName) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(src, "r");
            byte[] magic = new byte[8];
            raf.readFully(magic);
            if (!"CTENFDAM".equals(new String(magic, ASCII))) return null;
            raf.seek(10);
            int keyLen = readIntLE(raf);
            if (keyLen <= 0 || keyLen > (1 << 20)) return null;
            byte[] keyData = new byte[keyLen];
            raf.readFully(keyData);
            for (int i = 0; i < keyLen; i++) keyData[i] ^= 0x64;
            byte[] realKey = aes(keyData, CORE_KEY);
            if (realKey == null || realKey.length <= 17) return null;
            byte[] key = Arrays.copyOfRange(realKey, 17, realKey.length);

            String title = null;
            String artist = null;
            long pos = raf.getFilePointer();
            if (pos + 4 <= raf.length()) {
                int metaLen = readIntLE(raf);
                if (metaLen > 0 && metaLen < (1 << 22) && raf.getFilePointer() + metaLen <= raf.length()) {
                    byte[] meta = new byte[metaLen];
                    raf.readFully(meta);
                    for (int i = 0; i < metaLen; i++) meta[i] ^= 0x63;
                    // Real rippers wrap the base64 in newlines/spaces; both Android's decoder and
                    // this one differ on whitespace tolerance, so strip everything that is not
                    // part of the alphabet before decoding.
                    // The block is the literal marker "163 key(Don't modify):" followed by base64.
                    // The marker's own letters and digits survive any base64 filter, so it has to be
                    // cut off as text first — decoding the whole thing shifts every byte by 22.
                    String metaText = new String(meta, ASCII);
                    int mark = metaText.indexOf("163 key");
                    if (mark >= 0) {
                        int colon = metaText.indexOf(':', mark);
                        if (colon > 0) metaText = metaText.substring(colon + 1);
                    }
                    byte[] raw = Base64.decode(onlyBase64(metaText), Base64.DEFAULT);
                    byte[] plain = aes(raw, META_KEY);
                    if (plain != null) {
                        String s = new String(plain, UTF8);
                        int p = s.indexOf("music:");
                        if (p >= 0) s = s.substring(p + 6);
                        title = jsonField(s, "musicName");
                        artist = jsonField(s, "artist");
                        Logs.v("ncm: meta title=" + (title == null ? "-" : title)
                                + " artist=" + (artist == null ? "-" : artist));
                    }
                }
            }

            long afterMeta = raf.getFilePointer();
            Keyed pick = resolveAudio(raf, key);
            if (pick == null || pick.start < 0) return null;
            long audioStart = pick.start;
            byte[] box = pick.box;
            raf.seek(audioStart);
            String ext = detectExt(raf, box);
            raf.seek(audioStart);

            File out = new File(dir, baseName + "." + ext);
            OutputStream os = new BufferedOutputStream(new FileOutputStream(out), 128 * 1024);
            try {
                Logs.v("ncm: audio start=" + audioStart + " ext=" + ext + " metaAt=" + pos
                        + " box=" + (box == null ? 0 : box.length)
                        + " head=" + hexHead(raf, audioStart, box)
                        + " title=" + (title == null ? "-" : title));
                byte[] buf = new byte[64 * 1024];
                int n;
                long idx = 0;
                while ((n = raf.read(buf)) > 0) {
                    sboxDecrypt(buf, n, idx, box);
                    idx += n;
                    os.write(buf, 0, n);
                }
            } finally {
                os.close();
            }
            if (out.length() < 2048) {
                out.delete();
                return null;
            }
            // The cover lives in the container, right in front of the audio, and would otherwise be
            // lost by the conversion: write it next to the audio so the UI still has artwork.
            byte[] cover = readCover(raf, afterMeta, audioStart);
            if (cover != null) {
                String cext = (cover[0] & 0xFF) == 0x89 ? ".png" : ".jpg";
                boolean embedded = false;
                if ("flac".equals(ext)) {
                    String mime = cext.equals(".png") ? "image/png" : "image/jpeg";
                    embedded = FlacArt.insert(out, cover, mime);
                }
                // FLAC gets a real PICTURE block so every player shows the cover; anything else
                // (or a failed rewrite) keeps a sidecar file that Meta picks up.
                if (!embedded) {
                    File side = new File(dir, baseName + ".cover" + cext);
                    try {
                        OutputStream cos = new FileOutputStream(side);
                        try { cos.write(cover); } finally { cos.close(); }
                        Logs.v("ncm: cover " + cover.length + " B -> " + side.getName());
                    } catch (Exception e) {
                        Logs.b("ncm: cover write failed (" + e.getClass().getSimpleName() + ")");
                    }
                }
            }
            return out;
        } catch (Exception e) {
            Logs.e("ncm: decrypt " + src.getName(), e);
            return null;
        } finally {
            if (raf != null) {
                try { raf.close(); } catch (Exception ignored) { }
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Picks both the payload offset and the S-box by scoring: a real MPEG/FLAC payload keeps
     * producing valid headers, while the wrong offset or a wrong key degenerates into noise.
     */
    private static Keyed resolveAudio(RandomAccessFile raf, byte[] key) throws Exception {
        long p0 = raf.getFilePointer();
        long len = raf.length();
        byte[][] boxes = new byte[][] { sbox(key), sbox(concat17(key)), null };

        // Layout after the metadata block (all lengths little endian):
        //   crc32(4) version(1) imageSize(4) cover(imageSize) audio
        // Some rippers emit crc(4) + imageSize(4) with no gap, and a few keep a 13 byte header,
        // so every plausible field position is tried instead of assuming one.
        long[] starts = new long[] {
                audioAfterImage(raf, p0 + 9, len, false),
                audioAfterImage(raf, p0 + 9, len, true),
                audioAfterImage(raf, p0 + 13, len, false),
                audioAfterImage(raf, p0 + 13, len, true),
                audioAfterImage(raf, p0 + 5, len, false),
                audioAfterImage(raf, p0 + 5, len, true),
                audioAfterImage(raf, p0 + 4, len, false),
                audioAfterImage(raf, p0 + 4, len, true),
                p0 + 13,
                p0 + 9,
                p0 + 5,
                p0 + 4
        };

        Keyed best = null;
        for (byte[] box : boxes) {
            long found = -1;
            for (long c : starts) {
                if (c > 0 && c < len && looksLikeAudio(raf, c, box)) { found = c; break; }
            }
            if (found < 0) found = scanDecrypted(raf, p0, box);
            if (found < 0) continue;
            int score = chainScore(raf, found, box);
            Logs.v("ncm: candidate start=" + found + " box=" + (box == null ? 0 : box.length)
                    + " score=" + score);
            if (best == null || score > best.score) best = new Keyed(box, found, score);
            if (score >= 24) break;
        }
        if (best == null) Logs.b("ncm: no candidate from " + p0);
        return best;
    }

    /** Re-adds the 17 byte marker so the "ripper keeps the prefix" variant can be tried too. */
    private static byte[] concat17(byte[] k) {
        byte[] out = new byte[k.length + 17];
        System.arraycopy("neteasecloudmusic".getBytes(ASCII), 0, out, 0, 17);
        System.arraycopy(k, 0, out, 17, k.length);
        return out;
    }

    /**
     * RC4 style key schedule over 256 subst slots; the payload byte i is decrypted with
     * {@code box[box[j] + box[box[j] + j]]} where {@code j = (i + 1) & 0xFF}.
     */
    private static byte[] sbox(byte[] key) {
        if (key == null || key.length == 0) return null;
        byte[] box = new byte[256];
        for (int i = 0; i < 256; i++) box[i] = (byte) i;
        int c = 0, last = 0, off = 0;
        for (int i = 0; i < 256; i++) {
            byte swap = box[i];
            c = ((swap & 0xFF) + last + (key[off] & 0xFF)) & 0xFF;
            off++;
            if (off >= key.length) off = 0;
            box[i] = box[c];
            box[c] = swap;
            last = c;
        }
        return box;
    }

    /** @param index stream offset of {@code data[0]} inside the audio payload. */
    private static void sboxDecrypt(byte[] data, int len, long index, byte[] box) {
        if (box == null) return;
        for (int i = 0; i < len; i++) {
            int j = (int) ((index + i + 1) & 0xFF);
            data[i] ^= box[(box[j] + box[(box[j] + j) & 0xFF]) & 0xFF];
        }
    }

    /**
     * Decrypts the first few KB and walks MPEG frame headers, following each frame length to the
     * next sync word. Real audio chains for dozens of frames; a false sync dies after one or two,
     * so this is what separates a true payload offset from a random byte pattern in the cover art.
     */
    private static int chainScore(RandomAccessFile raf, long start, byte[] box) throws Exception {
        if (start < 0) return -1;
        raf.seek(start);
        int want = 8192;
        byte[] buf = new byte[want];
        int n = 0;
        while (n < want) {
            int r = raf.read(buf, n, want - n);
            if (r <= 0) break;
            n += r;
        }
        if (n < 128) return -1;
        sboxDecrypt(buf, n, 0, box);

        if (buf[0] == 0x66 && buf[1] == 0x4C && buf[2] == 0x61 && buf[3] == 0x43) {
            return (buf[4] == 0x00 && buf[5] == 0x00 && buf[6] == 0x00 && buf[7] == 0x22) ? 100 : 5;
        }
        if (buf[0] == 0x4F && buf[1] == 0x67 && buf[2] == 0x67 && buf[3] == 0x53) return 100;

        int at = 0;
        if (buf[0] == 0x49 && buf[1] == 0x44 && buf[2] == 0x33) {
            at = 10 + (((buf[6] & 0x7F) << 21) | ((buf[7] & 0x7F) << 14)
                    | ((buf[8] & 0x7F) << 7) | (buf[9] & 0x7F));
            if (at < 10 || at >= n - 4) return -1;
        }
        int frames = 0;
        while (at + 4 <= n && frames < 40) {
            if (!isMp3Frame(buf, at)) break;
            int step = mp3FrameLength(buf, at);
            if (step <= 0) break;
            frames++;
            at += step;
        }
        return frames;
    }

    /** Frame size in bytes derived from the bitrate/samplerate fields, or -1 if the header is bad. */
    private static int mp3FrameLength(byte[] b, int i) {
        int b1 = b[i + 1] & 0xFF;
        int b2 = b[i + 2] & 0xFF;
        int version = (b1 >> 3) & 0x03;      // 3 = MPEG1, 2 = MPEG2, 0 = MPEG2.5
        int layer = (b1 >> 1) & 0x03;        // 3 = I, 2 = II, 1 = III
        int bitrateIdx = (b2 >> 4) & 0x0F;
        int rateIdx = (b2 >> 2) & 0x03;
        int padding = (b2 >> 1) & 0x01;
        if (layer == 0 || bitrateIdx == 0 || bitrateIdx == 15 || rateIdx == 3) return -1;

        int[][] table;
        if (version == 3) {
            if (layer == 3) table = MPEG1_L1;
            else if (layer == 2) table = MPEG1_L2;
            else table = MPEG1_L3;
        } else {
            if (layer == 3) table = MPEG2_L1;
            else if (layer == 2) table = MPEG2_L2;
            else table = MPEG2_L3;
        }
        int bitrate = table[bitrateIdx][0];
        int rate;
        if (version == 3) rate = SAMPLE_RATES_1[rateIdx];
        else if (version == 2) rate = SAMPLE_RATES_2[rateIdx];
        else rate = SAMPLE_RATES_25[rateIdx];
        if (bitrate <= 0 || rate <= 0) return -1;

        int factor;
        if (layer == 3) factor = 12;
        else if (layer == 2) factor = 144;
        else factor = (version == 3) ? 144 : 72;
        return factor * bitrate * 1000 / rate + padding;
    }

    private static final int[][] MPEG1_L1 = {
            {0,0},{32,0},{64,0},{96,0},{128,0},{160,0},{192,0},{224,0},
            {256,0},{288,0},{320,0},{352,0},{384,0},{416,0},{448,0},{0,0}};
    private static final int[][] MPEG1_L2 = {
            {0,0},{32,0},{48,0},{56,0},{64,0},{80,0},{96,0},{112,0},
            {128,0},{160,0},{192,0},{224,0},{256,0},{320,0},{384,0},{0,0}};
    private static final int[][] MPEG1_L3 = {
            {0,0},{32,0},{40,0},{48,0},{56,0},{64,0},{80,0},{96,0},
            {112,0},{128,0},{160,0},{192,0},{224,0},{256,0},{320,0},{0,0}};
    private static final int[][] MPEG2_L1 = {
            {0,0},{32,0},{48,0},{56,0},{64,0},{80,0},{96,0},{112,0},
            {128,0},{144,0},{160,0},{176,0},{192,0},{224,0},{256,0},{0,0}};
    private static final int[][] MPEG2_L2 = {
            {0,0},{8,0},{16,0},{24,0},{32,0},{40,0},{48,0},{56,0},
            {64,0},{80,0},{96,0},{112,0},{128,0},{144,0},{160,0},{0,0}};
    private static final int[][] MPEG2_L3 = {
            {0,0},{8,0},{16,0},{24,0},{32,0},{40,0},{48,0},{56,0},
            {64,0},{80,0},{96,0},{112,0},{128,0},{144,0},{160,0},{0,0}};
    private static final int[] SAMPLE_RATES_1 = { 44100, 48000, 32000, 0 };
    private static final int[] SAMPLE_RATES_2 = { 22050, 24000, 16000, 0 };
    private static final int[] SAMPLE_RATES_25 = { 11025, 12000, 8000, 0 };

    private static final class Keyed {
        final byte[] box;
        final long start;
        final int score;
        Keyed(byte[] box, long start, int score) {
            this.box = box;
            this.start = start;
            this.score = score;
        }
    }

    /**
     * Pulls the embedded picture out of the container. Its position is only implicit (the audio
     * offset is what we really know), so every header layout that is shorter than the audio start
     * is tried and the one whose size matches exactly wins.
     */
    private static byte[] readCover(RandomAccessFile raf, long p0, long audioStart) {
        int[] fields = new int[] { 9, 13, 5, 4 };
        for (int off : fields) {
            long fieldPos = p0 + off;
            long start = fieldPos + 4;
            if (start >= audioStart) continue;
            try {
                raf.seek(fieldPos);
                byte[] b = new byte[4];
                raf.readFully(b);
                long size = ((b[3] & 0xFFL) << 24) | ((b[2] & 0xFFL) << 16)
                        | ((b[1] & 0xFFL) << 8) | (b[0] & 0xFFL);
                if (size <= 0 || size > (1 << 24) || start + size != audioStart) continue;
                raf.seek(start);
                byte[] img = new byte[(int) size];
                raf.readFully(img);
                if (isPicture(img)) return img;
            } catch (Exception e) {
                Logs.b("ncm: cover probe " + off + " (" + e.getClass().getSimpleName() + ")");
            }
        }
        return null;
    }

    private static boolean isPicture(byte[] b) {
        if (b == null || b.length < 4) return false;
        boolean jpeg = (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8;
        boolean png = (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
        return jpeg || png;
    }

    /** imageSize lives at {@code fieldPos}; audio starts right after the image bytes. */
    private static long audioAfterImage(RandomAccessFile raf, long fieldPos, long len, boolean bigEndian)
            throws Exception {
        if (fieldPos < 0 || fieldPos + 4 > len) return -1;
        raf.seek(fieldPos);
        byte[] b = new byte[4];
        raf.readFully(b);
        int imageSize = bigEndian
                ? ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) | ((b[2] & 0xFF) << 8) | (b[3] & 0xFF)
                : ((b[3] & 0xFF) << 24) | ((b[2] & 0xFF) << 16) | ((b[1] & 0xFF) << 8) | (b[0] & 0xFF);
        if (imageSize < 0 || imageSize > (1 << 24)) return -1;
        long pos = fieldPos + 4 + imageSize;
        return (pos > fieldPos && pos < len) ? pos : -1;
    }

    /** The payload is encrypted, so the container magic is only visible after the S-box pass. */
    private static boolean looksLikeAudio(RandomAccessFile raf, long pos, byte[] box) throws Exception {
        if (pos < 0 || pos + 16 > raf.length()) return false;
        raf.seek(pos);
        byte[] h = new byte[16];
        raf.readFully(h);
        sboxDecrypt(h, h.length, 0, box);
        return isAudioMagic(h);
    }

    /** Header bytes after decryption; the first four decide the container. */
    private static boolean isAudioMagic(byte[] h) {
        if (h.length < 4) return false;
        // flac: "fLaC" followed by a STREAMINFO metadata block header (type 0, length 34)
        if (h[0] == 0x66 && h[1] == 0x4C && h[2] == 0x61 && h[3] == 0x43) {
            if (h.length < 8) return true;
            return (h[4] & 0x7F) == 0;
        }
        // ogg: "OggS" + stream structure version 0
        if (h[0] == 0x4F && h[1] == 0x67 && h[2] == 0x67 && h[3] == 0x53) {
            return h.length < 5 || h[4] == 0;
        }
        // wav: "RIFF" + 4 size bytes + "WAVE"
        if (h[0] == 0x52 && h[1] == 0x49 && h[2] == 0x46 && h[3] == 0x46) {
            if (h.length < 12) return true;
            return h[8] == 0x57 && h[9] == 0x41 && h[10] == 0x56 && h[11] == 0x45;
        }
        if (h[0] == 0x49 && h[1] == 0x44 && h[2] == 0x33 && (h[3] & 0xFF) < 0x20) return true;
        return isMp3Frame(h, 0);
    }

    /** Validates an MPEG audio frame header: version/layer/bitrate/samplerate must all be legal. */
    private static boolean isMp3Frame(byte[] b, int i) {
        if (i + 4 > b.length) return false;
        if ((b[i] & 0xFF) != 0xFF) return false;
        int b1 = b[i + 1] & 0xFF;
        int b2 = b[i + 2] & 0xFF;
        if ((b1 & 0xE0) != 0xE0) return false;
        int version = (b1 >> 3) & 0x03;   // 0=2.5, 2=2, 3=1 -> 1 is reserved
        int layer = (b1 >> 1) & 0x03;     // 0 is reserved
        if (version == 1 || layer == 0) return false;
        int bitrate = (b2 >> 4) & 0x0F;   // 0 free, 15 bad
        int rate = (b2 >> 2) & 0x03;      // 3 reserved
        return bitrate != 0 && bitrate != 15 && rate != 3;
    }

    /**
     * Fallback when no fixed offset validates: walk the first megabyte and test positions whose
     * first four decrypted bytes look like a container header. The cheap pre-filter keeps this to
     * one lookup per position; only the few survivors pay for a windowed frame walk.
     */
    private static long scanDecrypted(RandomAccessFile raf, long from, byte[] box) throws Exception {
        long len = raf.length();
        long end = Math.min(len - 128, from + 512 * 1024);
        byte[] win = new byte[128 * 1024];
        long base = Math.max(0, from);
        while (base < end) {
            raf.seek(base);
            int n = raf.read(win);
            if (n < 128) return -1;
            int limit = (int) Math.min(n, end - base);
            byte[] head = new byte[limit];
            System.arraycopy(win, 0, head, 0, limit);
            sboxDecrypt(head, limit, 0, box);
            for (int i = 0; i + 4 <= limit; i++) {
                int b0 = head[i] & 0xFF;
                int b1 = head[i + 1] & 0xFF;
                int b2 = head[i + 2] & 0xFF;
                boolean maybe = (b0 == 0x66 && b1 == 0x4C) || (b0 == 0x4F && b1 == 0x67)
                        || (b0 == 0x49 && b1 == 0x44 && b2 == 0x33) || (b0 == 0xFF && (b1 & 0xE0) == 0xE0);
                if (!maybe) continue;
                long pos = base + i;
                if (chainScore(raf, pos, box) >= 3) return pos;
            }
            int advance = limit - 3;
            if (advance <= 0) return -1;
            base += advance;
        }
        return -1;
    }

    /** First 12 decrypted payload bytes as hex; enough to tell mp3/flac/ogg from noise at a glance. */
    private static String hexHead(RandomAccessFile raf, long start, byte[] box) {
        try {
            long save = raf.getFilePointer();
            raf.seek(start);
            byte[] h = new byte[12];
            int n = raf.read(h);
            raf.seek(save);
            if (n <= 0) return "-";
            sboxDecrypt(h, n, 0, box);
            StringBuilder sb = new StringBuilder(n * 2);
            for (int i = 0; i < n; i++) sb.append(String.format("%02X", h[i] & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return "-";
        }
    }

    private static String detectExt(RandomAccessFile raf, byte[] box) throws Exception {
        byte[] h = new byte[12];
        int n = raf.read(h);
        if (n >= 4) {
            sboxDecrypt(h, n, 0, box);
            if (h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C') return "flac";
            if (h[0] == 'O' && h[1] == 'g' && h[2] == 'g' && h[3] == 'S') return "ogg";
            if (h[0] == 'R' && h[1] == 'I') return "wav";
            if (h[0] == 'I' && h[1] == 'D' && h[2] == '3') return "mp3";
            if ((h[0] & 0xFF) == 0xFF) return "mp3";
        }
        return "mp3";
    }

    private static byte[] aes(byte[] data, byte[] key) {
        try {
            Cipher c = Cipher.getInstance("AES/ECB/PKCS5Padding");
            SecretKeySpec k = new SecretKeySpec(key, "AES");
            c.init(Cipher.DECRYPT_MODE, k);
            return c.doFinal(data);
        } catch (Exception e) {
            try {
                Cipher c = Cipher.getInstance("AES/ECB/NoPadding");
                SecretKeySpec k = new SecretKeySpec(key, "AES");
                c.init(Cipher.DECRYPT_MODE, k);
                byte[] out = c.doFinal(data);
                int len = out.length;
                int pad = out[len - 1] & 0xFF;
                if (pad > 0 && pad <= 16 && pad <= len) len -= pad;
                return Arrays.copyOf(out, len);
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    /** Keeps only A-Z a-z 0-9 + / = so stray whitespace cannot break the meta block. */
    private static String onlyBase64(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '+' || c == '/' || c == '=') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int readIntLE(RandomAccessFile raf) throws Exception {
        int b0 = raf.read();
        int b1 = raf.read();
        int b2 = raf.read();
        int b3 = raf.read();
        if ((b0 | b1 | b2 | b3) < 0) throw new java.io.EOFException();
        return b0 | (b1 << 8) | (b2 << 16) | (b3 << 24);
    }

    private static String jsonField(String json, String key) {
        if (json == null) return null;
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) return null;
        int colon = json.indexOf(':', i + needle.length());
        if (colon < 0) return null;
        int q = json.indexOf('"', colon + 1);
        if (q < 0) {
            int arr = json.indexOf('[', colon + 1);
            if (arr < 0) return null;
            int q2 = json.indexOf('"', arr + 1);
            if (q2 < 0) return null;
            int e = json.indexOf('"', q2 + 1);
            if (e < 0) return null;
            return json.substring(q2 + 1, e);
        }
        int e = q + 1;
        StringBuilder sb = new StringBuilder();
        while (e < json.length()) {
            char ch = json.charAt(e);
            if (ch == '\\' && e + 1 < json.length()) {
                sb.append(json.charAt(e + 1));
                e += 2;
                continue;
            }
            if (ch == '"') break;
            sb.append(ch);
            e++;
        }
        String v = sb.toString().trim();
        return v.length() == 0 ? null : v;
    }

    private static byte[] hex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }
}
