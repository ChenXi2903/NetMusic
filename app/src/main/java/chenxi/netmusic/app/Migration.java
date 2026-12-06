package chenxi.netmusic.app;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Brings data written by older builds in line with the "audio once, pointers elsewhere" model.
 *
 * <p>Older versions copied the audio file into every playlist that received it, so the same song
 * could exist as {@code 歌名.mp3}, {@code 歌名 (1).mp3}, {@code 歌名 (2).mp3} … one per import or
 * per heart click. This pass
 * <ol>
 *   <li>collapses duplicate audio inside "已导入歌曲" (same content hash),</li>
 *   <li>moves audio files that still live inside a user playlist into "已导入歌曲",</li>
 *   <li>replaces each of them with a {@code .nmink} pointer,</li>
 *   <li>drops pointers inside one playlist that reference the same song.</li>
 * </ol>
 * It only ever deletes files whose content already exists elsewhere, so no song can be lost.
 */
public final class Migration {

    private Migration() { }

    /**
     * Cheap pre-check: is there anything for {@link #run()} to do?
     *
     * <p>{@code run()} hashes every audio file to find duplicates, which costs hundreds of MB of
     * reads on a large library. Every cold start used to pay that even when the data had been
     * migrated long ago, so the caller asks this first. It only looks at names and directory
     * entries — no file content is read.
     */
    public static boolean needed() {
        File[] kids = Paths.playlistsDir().listFiles();
        if (kids == null) return false;
        for (File dir : kids) {
            if (!dir.isDirectory() || dir.getName().startsWith(".")) continue;
            if (Paths.isSystemDir(dir.getName())) {
                // The library itself may still hold legacy "<song>.cover.jpg" sidecars, or copies
                // made by the old copy-on-import logic ("歌名 (1).flac").
                File[] lib = dir.listFiles();
                if (Paths.DIR_IMPORTED.equals(dir.getName()) && lib != null) {
                    for (File f : lib) {
                        if (isSidecar(f) || looksCopied(f)) return true;
                    }
                }
                continue;
            }
            if (hasAudio(dir, 0)) return true;
        }
        File covers = Paths.coversDir();
        File[] old = covers.isDirectory() ? covers.listFiles() : null;
        return old != null && old.length > 0;
    }

    private static boolean isSidecar(File f) {
        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
        return f.isFile() && (n.endsWith(".cover.jpg") || n.endsWith(".cover.png"));
    }

    /** "歌名 (3).flac" — the naming the old copy-per-import code produced. */
    private static boolean looksCopied(File f) {
        if (!f.isFile() || !Paths.isPlayable(f)) return false;
        return f.getName().matches(".* \\(\\d+\\)\\.[A-Za-z0-9]+$");
    }

    private static boolean hasAudio(File dir, int depth) {
        if (depth > 6) return false;
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File f : kids) {
            if (isSidecar(f)) return true;
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".") && hasAudio(f, depth + 1)) return true;
            } else if (Paths.isPlayable(f)) {
                return true;
            }
        }
        return false;
    }

    /** Runs the whole migration; safe to call on every scan, it does nothing once clean. */
    public static void run() {
        File lib = Paths.dirOf(Paths.DIR_IMPORTED);
        Paths.mk(lib);
        // This walks and hashes the whole library, so it reports in the shade like other long jobs.
        Tasks.begin(App.get(), "正在整理歌曲库");
        try {
            runInner(lib);
        } finally {
            Tasks.finish("done");
        }
    }

    private static void runInner(File lib) {

        Map<String, File> byPrint = new HashMap<>();
        Map<String, String> movedFrom = new LinkedHashMap<>();

        // 1. Duplicate audio inside the library itself.
        File[] libraryFiles = lib.listFiles();
        if (libraryFiles != null) {
            int seen = 0;
            for (File f : libraryFiles) {
                if (!f.isFile() || !Paths.isPlayable(f)) continue;
                Tasks.progress("检查重复 " + (++seen) + "/" + libraryFiles.length, seen, libraryFiles.length);
                String print = Content.fingerprint(f);
                if (print == null) continue;
                File keep = byPrint.get(print);
                if (keep == null) {
                    byPrint.put(print, f);
                    continue;
                }
                if (f.delete()) {
                    movedFrom.put(relOf(f), relOf(keep));
                    Logs.b("migrate: duplicate audio " + f.getName() + " -> " + keep.getName());
                }
            }
        }

        // 2. Audio that still sits inside a user playlist.
        List<File> dirs = new ArrayList<>();
        File[] kids = Paths.playlistsDir().listFiles();
        if (kids != null) {
            for (File d : kids) {
                if (d.isDirectory() && !d.getName().startsWith(".")) dirs.add(d);
            }
        }
        for (File dir : dirs) {
            if (dir.getName().equals(Paths.DIR_IMPORTED)) continue;
            List<File> audio = new ArrayList<>();
            collectAudio(dir, audio);
            for (File a : audio) {
                File target = adopt(a, lib, byPrint);
                if (target == null) continue;
                String rel = relOf(target);
                if (!rel.equals(relOf(a))) movedFrom.put(relOf(a), rel);
                File pointer = new File(a.getParentFile(), pointerName(target));
                Song stub = new Song();
                stub.file = target;
                stub.rel = rel;
                stub.size = target.length();
                stub.mtime = target.lastModified();
                if (Link.write(pointer, stub)) {
                    Logs.b("migrate: " + a.getName() + " -> pointer @" + rel);
                }
            }
        }

        // 3. Pointers that referenced a removed duplicate now point at the survivor.
        if (!movedFrom.isEmpty()) repoint(movedFrom);

        // 4. Two pointers inside one playlist for the same song.
        for (File dir : dirs) dedupePointers(dir);

        // 5. Cover copies produced by older builds. Artwork now lives inside the audio container, so
        //    these files are waste — but a song written by an even older build has no artwork in its
        //    container at all, and the sidecar is the only copy left. Absorb those into the audio
        //    file first, then delete the sidecar, so old libraries gain covers instead of losing them.
        absorbCopiedArt(lib, dirs);
    }

    /**
     * Moves "<name>.cover.jpg|png" sidecars into the matching audio container when it has no
     * artwork yet, then deletes every sidecar and the old {@code files/cache/covers} directory.
     */
    private static void absorbCopiedArt(File lib, java.util.List<File> dirs) {
        int removed = 0;
        int absorbed = 0;
        java.util.List<File> all = new java.util.ArrayList<File>(dirs);
        all.add(lib);
        for (File dir : all) {
            java.util.List<File> hits = new java.util.ArrayList<File>();
            collectSidecars(dir, hits);
            for (File f : hits) {
                if (absorbInto(f)) absorbed++;
                if (f.delete()) removed++;
            }
        }
        File legacy = Paths.coversDir();
        if (legacy.isDirectory()) {
            File[] kids = legacy.listFiles();
            if (kids != null) {
                for (File f : kids) {
                    if (f.isFile() && f.delete()) removed++;
                }
            }
        }
        if (removed > 0) Logs.b("migrate: dropped " + removed + " copied cover file(s)");
        if (absorbed > 0) Logs.b("migrate: moved " + absorbed + " sidecar cover(s) into audio files");
    }

    /**
     * Embeds {@code sidecar} into the audio file that shares its base name, when that file has no
     * artwork yet. Returns true when something was written.
     */
    private static boolean absorbInto(File sidecar) {
        String name = sidecar.getName();
        String stem;
        String mime;
        if (name.endsWith(".cover.jpg")) {
            stem = name.substring(0, name.length() - ".cover.jpg".length());
            mime = "image/jpeg";
        } else if (name.endsWith(".cover.png")) {
            stem = name.substring(0, name.length() - ".cover.png".length());
            mime = "image/png";
        } else {
            return false;
        }
        File dir = sidecar.getParentFile();
        File[] kids = dir == null ? null : dir.listFiles();
        if (kids == null) return false;
        byte[] art = readAll(sidecar);
        if (art == null || art.length == 0) return false;
        for (File k : kids) {
            if (!k.isFile()) continue;
            String n = k.getName();
            int dot = n.lastIndexOf('.');
            if (dot <= 0 || !n.substring(0, dot).equals(stem)) continue;
            if (!Paths.isPlayable(k)) continue;
            if (EmbeddedArt.bytes(k) != null) continue;      // already has artwork
            String ext = Paths.extOf(n);
            boolean ok;
            if ("flac".equals(ext)) {
                ok = FlacArt.put(k, art, mime);
            } else if ("mp3".equals(ext)) {
                Song probe = new Song();
                probe.file = k;
                TagText.fill(probe);
                ok = Tags.writeFull(k, probe.title, probe.artist, art, mime);
            } else {
                continue;                                    // format cannot carry artwork
            }
            if (ok) {
                try {
                    Art.invalidate(k);
                } catch (Throwable ignored) {
                    // A stale bitmap would only show the previous picture until the next launch.
                }
                Logs.b("migrate: sidecar cover absorbed into " + n);
                return true;
            }
        }
        return false;
    }

    private static byte[] readAll(File f) {
        java.io.RandomAccessFile raf = null;
        try {
            raf = new java.io.RandomAccessFile(f, "r");
            long len = raf.length();
            if (len <= 0 || len > 8L * 1024 * 1024) return null;
            byte[] buf = new byte[(int) len];
            raf.readFully(buf);
            return buf;
        } catch (Exception e) {
            Logs.e("migrate: read sidecar " + f.getName(), e);
            return null;
        } finally {
            try { if (raf != null) raf.close(); } catch (Exception ignored) { }
        }
    }

    private static void collectSidecars(File dir, java.util.List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) {
                if (!k.getName().startsWith(".")) collectSidecars(k, out);
            } else if (k.getName().endsWith(".cover.jpg") || k.getName().endsWith(".cover.png")) {
                out.add(k);
            }
        }
    }

    /** Moves {@code src} into the library (or reuses an identical file already there). */
    private static File adopt(File src, File lib, Map<String, File> byPrint) {
        String print = Content.fingerprint(src);
        if (print != null) {
            File keep = byPrint.get(print);
            if (keep != null && keep.isFile()) {
                src.delete();
                return keep;
            }
        }
        File target = new File(lib, src.getName());
        String base = Paths.baseOf(src.getName());
        String ext = Paths.extOf(src.getName());
        int n = 1;
        while (target.exists()) {
            target = new File(lib, base + " (" + (n++) + ")" + (ext.length() == 0 ? "" : "." + ext));
        }
        if (!src.renameTo(target)) {
            try {
                Lib.copyFile(src, target);
            } catch (Exception e) {
                Logs.e("migrate: move " + src.getName(), e);
                return null;
            }
            src.delete();
        }
        if (print != null) byPrint.put(print, target);
        return target;
    }
    private static void collectAudio(File dir, List<File> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) {
                collectAudio(k, out);
            } else if (Paths.isPlayable(k)) {
                out.add(k);
            }
        }
    }

    /** Rewrites every pointer whose target rel was replaced. */
    private static void repoint(Map<String, String> movedFrom) {
        File[] kids = Paths.playlistsDir().listFiles();
        if (kids == null) return;
        for (File dir : kids) {
            if (dir.isDirectory()) rewriteDir(dir, movedFrom);
        }
    }

    private static void rewriteDir(File dir, Map<String, String> movedFrom) {
        File[] items = dir.listFiles();
        if (items == null) return;
        for (File f : items) {
            if (f.isDirectory()) {
                rewriteDir(f, movedFrom);
                continue;
            }
            if (!Link.isLink(f)) continue;
            Link l = Link.read(f);
            if (l == null) continue;
            String to = movedFrom.get(l.rel);
            if (to == null) continue;
            File target = new File(Paths.playlistsDir(), to);
            if (!target.isFile()) continue;
            Song stub = new Song();
            stub.file = target;
            stub.rel = to;
            stub.size = target.length();
            stub.mtime = target.lastModified();
            stub.title = l.title;
            stub.artist = l.artist;
            stub.durationMs = l.durationMs;
            Link.write(f, stub);
            Logs.b("migrate: repoint " + f.getName() + " -> " + to);
        }
    }

    /** Keeps one pointer per song inside a single playlist directory tree. */
    private static void dedupePointers(File dir) {
        Set<String> seen = new HashSet<>();
        dedupePointers(dir, dir, seen);
    }

    private static void dedupePointers(File root, File dir, Set<String> seen) {
        File[] items = dir.listFiles();
        if (items == null) return;
        // Sorted so the choice is stable between runs: the plain "<name>.nmink" wins over "(1)".
        java.util.Arrays.sort(items, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (File f : items) {
            if (f.isDirectory()) {
                dedupePointers(root, f, seen);
                continue;
            }
            if (!Link.isLink(f)) continue;
            Link l = Link.read(f);
            if (l == null) continue;
            if (seen.add(l.rel)) continue;
            if (f.delete()) Logs.b("migrate: duplicate pointer " + f.getName() + " -> " + l.rel);
        }
    }

    private static String pointerName(File target) {
        String base = Paths.sanitizeFileName(Paths.baseOf(target.getName()));
        if (base.length() == 0) base = "song";
        return base + Link.EXT;
    }

    private static String relOf(File f) {
        String root = Paths.playlistsDir().getAbsolutePath();
        String abs = f.getAbsolutePath();
        if (abs.startsWith(root)) {
            String r = abs.substring(root.length());
            if (r.startsWith(File.separator)) r = r.substring(1);
            return r.replace(File.separatorChar, '/');
        }
        return f.getName();
    }
}
