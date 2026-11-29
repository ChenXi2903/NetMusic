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

    /** Runs the whole migration; safe to call on every scan, it does nothing once clean. */
    public static void run() {
        File lib = Paths.dirOf(Paths.DIR_IMPORTED);
        Paths.mk(lib);

        Map<String, File> byPrint = new HashMap<>();
        Map<String, String> movedFrom = new LinkedHashMap<>();

        // 1. Duplicate audio inside the library itself.
        File[] libraryFiles = lib.listFiles();
        if (libraryFiles != null) {
            for (File f : libraryFiles) {
                if (!f.isFile() || !Paths.isPlayable(f)) continue;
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

        // 5. Cover copies produced by older builds: artwork now lives inside the audio container,
        //    so these files are pure waste (and were the reason the app appeared to duplicate art).
        purgeCopiedArt(lib, dirs);
    }

    /** Deletes "<name>.cover.jpg|png" sidecars and the old files/cache/covers directory. */
    private static void purgeCopiedArt(File lib, java.util.List<File> dirs) {
        int removed = 0;
        java.util.List<File> all = new java.util.ArrayList<File>(dirs);
        all.add(lib);
        for (File dir : all) {
            java.util.List<File> hits = new java.util.ArrayList<File>();
            collectSidecars(dir, hits);
            for (File f : hits) {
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
