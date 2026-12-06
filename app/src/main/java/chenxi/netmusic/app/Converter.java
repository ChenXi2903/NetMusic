package chenxi.netmusic.app;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;

/** Turns an incoming file into something the player can use (NCM -> mp3, video -> audio only). */
public final class Converter {

    /** ~6 hours of AAC packets; far above any real track, low enough to bound a corrupt stream. */
    private static final long MAX_SAMPLES = 20_000_000L;

    private Converter() { }

    /**
     * @param tmp     downloaded / picked temp file
     * @param dir     target playlist directory
     * @param wanted  the file name we would like to end up with
     * @return the produced file, or null when the input cannot be used
     */
    public static File process(File tmp, File dir, File wanted) {
        String ext = Paths.extOf(tmp.getName());
        try {
            if ("ncm".equals(ext)) {
                // The decryptor decides the extension from the decrypted header, so it writes into
                // the scratch dir first and the finished file is then renamed to a free name here.
                File raw = Ncm.decrypt(tmp, Paths.workDir(), "ncm-" + System.currentTimeMillis());
                if (raw == null) {
                    Logs.b("convert: ncm failed " + tmp.getName() + " (" + tmp.length() + " B)");
                    return null;
                }
                Logs.v("convert: ncm ok " + raw.getName());
                return adopt(raw, dir, Paths.baseOf(wanted.getName()));
            }
            if (Paths.isEncrypted(tmp.getName())) {
                // NCM keeps its original decoder; everything else goes through Qmc, which decodes
                // QMCv1 on device and reports QMCv2 / KuGou containers as unsupported.
                File out = Qmc.decrypt(tmp, dir, Paths.baseOf(wanted.getName()));
                if (out == null) {
                    Logs.b("convert: " + ext + " not supported " + tmp.getName());
                }
                return out;
            }
            if (Paths.isVideo(ext)) {
                File out = new File(dir, Paths.baseOf(wanted.getName()) + ".m4a");
                if (extractAudio(tmp, out)) return out;
                return null;
            }
            if (!Paths.supported().contains(ext)) return null;
            File out = new File(dir, wanted.getName());
            Lib.copyFile(tmp, out);
            return out;
        } catch (Exception e) {
            Logs.e("convert: " + ext + " " + tmp.getName(), e);
            return null;
        }
    }

    /** Moves a finished decryption result into dir under a name that does not collide. */
    private static File adopt(File raw, File dir, String base) throws Exception {
        String ext = Paths.extOf(raw.getName());
        if (base == null || base.length() == 0) base = "audio";
        File target = new File(dir, base + "." + ext);
        int n = 1;
        while (target.exists()) {
            target = new File(dir, base + " (" + (n++) + ")." + ext);
        }
        if (raw.renameTo(target)) return target;
        Lib.copyFile(raw, target);
        raw.delete();
        return target;
    }
    /** Copies the first audio track into an m4a container, no video. */
    public static boolean extractAudio(File src, File dst) {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            ex.setDataSource(src.getAbsolutePath());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (track < 0 || fmt == null) return false;
            ex.selectTrack(track);
            mux = new MediaMuxer(dst.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outTrack = mux.addTrack(fmt);
            mux.start();
            ByteBuffer buf = ByteBuffer.allocate(512 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            // A corrupt track may never report the end of stream; stop long before that hangs the import.
            long samples = 0;
            while (samples < MAX_SAMPLES) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                samples++;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = ex.getSampleFlags();
                mux.writeSampleData(outTrack, buf, info);
                ex.advance();
            }
            return dst.length() > 0;
        } catch (Exception e) {
            Logs.b("convert: audio extract failed for " + src.getName() + " (" + e.getClass().getSimpleName() + ")");
            return false;
        } finally {
            try { if (mux != null) { mux.stop(); mux.release(); } } catch (Exception ignored) { }
            try { ex.release(); } catch (Exception ignored) { }
        }
    }
}
