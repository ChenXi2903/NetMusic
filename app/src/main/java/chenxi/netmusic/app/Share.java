package chenxi.netmusic.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Sharing entry points: a single song goes out as its original file, a playlist is packed into a
 * zip first (the source files stay where they are; nothing is copied into the playlist tree).
 */
public final class Share {

    private Share() { }

    /** Shares one song file through the system sheet. */
    public static void song(Activity host, Song s) {
        if (host == null || s == null || s.file == null || !s.file.isFile()) {
            if (host != null) Ui.toast(host, "源文件不存在，无法分享");
            return;
        }
        try {
            Uri uri = ShareProvider.uriFor(s.file);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(ShareProvider.mimeOf(s.file));
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, s.displayTitle());
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            host.startActivity(Intent.createChooser(i, "分享歌曲"));
            Logs.b("share song: " + s.file.getName());
        } catch (Exception e) {
            Logs.e("share song: " + s.file.getName(), e);
            Ui.toast(host, "分享失败：" + e.getClass().getSimpleName());
        }
    }

    /** Zips every distinct source file of {@code p} and shares the archive. */
    public static void playlist(final Activity host, final Playlist p) {
        if (host == null || p == null) return;
        final List<Song> songs = p.ordered();
        if (songs.isEmpty()) {
            Ui.toast(host, "歌单里还没有歌曲");
            return;
        }
        // Zipping a playlist copies the audio, so tell the user how much disk and time this will
        // take before anything starts.
        long bytes = 0;
        Set<String> counted = new HashSet<>();
        for (Song s : songs) {
            if (s.file == null || !s.file.isFile()) continue;
            if (!counted.add(s.rel)) continue;
            bytes += s.file.length();
        }
        String size = bytes >= (1L << 30)
                ? String.format(Locale.US, "%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
                : String.format(Locale.US, "%.0f MB", bytes / 1024.0 / 1024.0);
        Sheets.confirm(host, "分享歌单",
                "会把 " + counted.size() + " 个文件（约 " + size + "）打包成 zip 再分享。",
                new Runnable() {
                    @Override
                    public void run() {
                        startPlaylistZip(host, p, songs);
                    }
                });
    }

    private static void startPlaylistZip(final Activity host, final Playlist p,
                                         final List<Song> songs) {
        Tasks.begin(host.getApplicationContext(), "正在打包歌单");
        new Thread(new Runnable() {
            @Override
            public void run() {
                File zip = null;
                String error = null;
                try {
                    zip = zipSongs(p, songs);
                } catch (Exception e) {
                    Logs.e("share playlist: " + p.key, e);
                    error = e.getClass().getSimpleName();
                }
                final File made = zip;
                final String err = error;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Tasks.finish(made == null ? "failed" : made.getName());
                        if (made == null) {
                            Ui.toast(host, "打包失败" + (err == null ? "" : "：" + err));
                            return;
                        }
                        sendZip(host, made);
                    }
                });
            }
        }, "share-playlist").start();
    }

    private static File zipSongs(Playlist p, List<Song> songs) throws Exception {
        File dir = Backup.exportDir();
        Paths.mk(dir);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String base = Paths.sanitizeFileName(p.name);
        File zip = new File(dir, base + "-songs-" + stamp + ".zip");
        ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip));
        Set<String> used = new HashSet<>();
        Set<String> seen = new HashSet<>();
        int done = 0;
        try {
            for (Song s : songs) {
                done++;
                if (s == null || s.file == null || !s.file.isFile()) continue;
                String path = s.file.getAbsolutePath();
                if (!seen.add(path)) continue;
                String name = uniqueEntryName(s.file.getName(), used);
                Tasks.progress("正在打包 " + done + "/" + songs.size() + " · " + name,
                        done, songs.size());
                out.putNextEntry(new ZipEntry(name));
                InputStream in = new FileInputStream(s.file);
                try {
                    byte[] buf = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    try {
                        in.close();
                    } catch (Exception e) {
                        Logs.b("share: close source failed (" + e.getClass().getSimpleName() + ")");
                    }
                }
                out.closeEntry();
            }
        } finally {
            try {
                out.close();
            } catch (Exception e) {
                Logs.b("share: close zip failed (" + e.getClass().getSimpleName() + ")");
            }
        }
        if (zip.length() == 0) {
            zip.delete();
            throw new Exception("empty zip");
        }
        Logs.b("share playlist: " + zip.getName() + " " + zip.length() + " B from " + songs.size()
                + " song(s)");
        return zip;
    }

    private static String uniqueEntryName(String name, Set<String> used) {
        String candidate = name;
        int n = 1;
        while (!used.add(candidate)) {
            int dot = name.lastIndexOf('.');
            String stem = dot > 0 ? name.substring(0, dot) : name;
            String ext = dot > 0 ? name.substring(dot) : "";
            candidate = stem + " (" + n + ")" + ext;
            n++;
        }
        return candidate;
    }

    private static void sendZip(Activity host, File zip) {
        try {
            Uri uri = ExportProvider.uriFor(zip.getName());
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            host.startActivity(Intent.createChooser(i, "分享歌单"));
        } catch (Exception e) {
            Logs.e("share playlist: send", e);
            Ui.toast(host, "无法打开分享面板");
        }
    }
}
