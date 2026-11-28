package chenxi.netmusic.app;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;

/** Turns an incoming file into something the player can use (NCM -> mp3, video -> audio only). */
public final class Converter {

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
            if (ext.startsWith("qmc") || "mflac".equals(ext) || "mgg".equals(ext)) {
                return Qmc.decrypt(tmp, dir, Paths.baseOf(wanted.getName()));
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
        moveSidecar(raw, target);
        if (raw.renameTo(target)) return target;
        Lib.copyFile(raw, target);
        raw.delete();
        return target;
    }

    /** Keeps the cover that the decryptor wrote beside the audio in sync with the final name. */
    private static void moveSidecar(File raw, File target) {
        String rawName = raw.getName();
        int dot = rawName.lastIndexOf('.');
        String rawBase = dot > 0 ? rawName.substring(0, dot) : rawName;
        String targetBase = Paths.baseOf(target.getName());
        for (String ext : new String[] { ".cover.jpg", ".cover.png" }) {
            File from = new File(raw.getParentFile(), rawBase + ext);
            if (!from.isFile()) continue;
            File to = new File(target.getParentFile(), targetBase + ext);
            if (!from.renameTo(to)) {
                try {
                    Lib.copyFile(from, to);
                    from.delete();
                } catch (Exception e) {
                    Logs.b("convert: cover move failed (" + e.getClass().getSimpleName() + ")");
                }
            }
        }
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
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                info.offset = 0;
                info.size = size;
                info.presentationTimeUs = ex.getSampleTime();
                info.flags = ex.getSampleFlags();
                mux.writeSampleData(outTrack, buf, info);
                ex.advance();
            }
            return dst.length() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            try { if (mux != null) { mux.stop(); mux.release(); } } catch (Exception ignored) { }
            try { ex.release(); } catch (Exception ignored) { }
        }
    }
}
