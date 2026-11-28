package chenxi.netmusic.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.PorterDuff;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** SAF based import: folder tree or a multi-file selection, with live progress feedback. */
public final class ImportFlow {

    public static final int REQ_TREE = 9001;
    public static final int REQ_FILES = 9002;
    public static final int REQ_DIR = 9003;

    private static String pendingPlaylistKey;

    private ImportFlow() { }

    // ------------------------------------------------------------------ progress dialog

    private static Activity progHost;
    private static AlertDialog dlg;
    private static TextView dlgDetail;
    private static ProgressBar dlgBar;
    private static long lastPaint;
    private static String lastText;

    static void showProgress(Activity host, String title) {
        dismissProgress();
        progHost = host;
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(20);
        box.setPadding(pad, pad, pad, pad);

        TextView head = Ui.bold(host, title, 17, Ui.TEXT);
        box.addView(head);

        dlgDetail = Ui.text(host, "准备中…", 13, Ui.DIM);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dp.topMargin = Ui.dp(10);
        box.addView(dlgDetail, dp);

        dlgBar = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        if (dlgBar.getIndeterminateDrawable() != null) {
            dlgBar.getIndeterminateDrawable().setColorFilter(Ui.ACCENT, PorterDuff.Mode.SRC_IN);
        }
        if (dlgBar.getProgressDrawable() != null) {
            dlgBar.getProgressDrawable().setColorFilter(Ui.ACCENT, PorterDuff.Mode.SRC_IN);
        }
        dlgBar.setIndeterminate(true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(6));
        bp.topMargin = Ui.dp(14);
        box.addView(dlgBar, bp);

        AlertDialog.Builder b = new AlertDialog.Builder(host);
        b.setView(box);
        b.setCancelable(false);
        dlg = b.create();
        try {
            dlg.show();
        } catch (Exception e) {
            dlg = null;
        }
    }

    /** Thread safe: repaint at most every 100 ms so copying stays fast. */
    static void paint(final String text, final int done, final int total) {
        final Activity host = progHost;
        if (host == null) return;
        long now = System.currentTimeMillis();
        if (now - lastPaint < 100) return;
        lastPaint = now;
        lastText = text;
        host.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (dlgDetail == null || dlgBar == null) return;
                if (text != null) dlgDetail.setText(text);
                if (total > 0) {
                    if (dlgBar.isIndeterminate()) dlgBar.setIndeterminate(false);
                    dlgBar.setMax(total);
                    dlgBar.setProgress(done);
                }
            }
        });
    }

    static void dismissProgress() {
        if (dlg != null) {
            try {
                dlg.dismiss();
            } catch (Exception ignored) {
            }
        }
        dlg = null;
        dlgDetail = null;
        dlgBar = null;
        lastText = null;
        lastPaint = 0;
        progHost = null;
    }

    // ------------------------------------------------------------------ entry points

    public static void pickFolder(Main host) {
        // With full storage access the built-in browser is both faster and more precise than the
        // system picker: it starts at the shared volume instead of "recent" and cannot hand back a
        // tree the app is later unable to read.
        if (Perms.hasAllFiles()) {
            pickDir(host);
            return;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            host.startActivityForResult(i, REQ_TREE);
        } catch (Exception e) {
            host.toast("系统不支持目录选择");
        }
    }

    /** Opens the in-app browser rooted at shared storage; only valid with MANAGE_EXTERNAL_STORAGE. */
    public static void pickDir(Main host) {
        Intent i = new Intent(host, DirPick.class);
        try {
            String start = android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
            i.putExtra(DirPick.EXTRA_START, start);
        } catch (Exception e) {
            Logs.b("pick dir: no shared storage root");
        }
        try {
            host.startActivityForResult(i, REQ_DIR);
        } catch (Exception e) {
            Logs.e("pick dir", e);
            host.toast("无法打开文件浏览");
        }
    }

    public static void importFilesInto(Main host, Playlist p) {
        pendingPlaylistKey = p == null ? null : p.key;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            host.startActivityForResult(i, REQ_FILES);
        } catch (Exception e) {
            host.toast("系统不支持文件选择");
        }
    }

    public static void handle(final Main host, int reqCode, int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null) return;
        if (reqCode == REQ_TREE) {
            final Uri tree = data.getData();
            if (tree == null) return;
            try {
                host.getContentResolver().takePersistableUriPermission(
                        tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception e) {
                Logs.b("import: persist permission refused (" + e.getClass().getSimpleName() + ")");
            }
            String guess = displayName(host.getContentResolver(), tree);
            Sheets.prompt(host, "歌单名称", guess, false, new Sheets.OnText() {
                @Override
                public void on(String text) {
                    // The playlist has to exist in memory right now, not after the next scan.
                    final Playlist p = Lib.get(host).openOrCreate(text);
                    if (p == null) {
                        host.toast("无法创建歌单：名称不合法、重名或已达数量上限");
                        return;
                    }
                    Logs.b("import tree: target=" + p.key + " tree=" + tree);
                    showProgress(host, "正在导入歌单");
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            int count = 0;
                            String error = null;
                            try {
                                count = importTree(host.getContentResolver(), tree, p);
                            } catch (Exception e) {
                                Logs.e("import tree", e);
                                error = e.getClass().getSimpleName();
                            } finally {
                                final int done = count;
                                final String err = error;
                                host.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        dismissProgress();
                                        if (err != null) {
                                            host.toast("导入中断：" + err + "，已加入 " + done + " 首");
                                        } else if (done == 0) {
                                            host.toast("没有找到可导入的音频");
                                        } else {
                                            host.toast("导入完成，共 " + done + " 首");
                                        }
                                        host.rescan(null);
                                    }
                                });
                            }
                        }
                    }, "import-tree").start();
                }
            });
        } else if (reqCode == REQ_DIR) {
            final String path = data.getStringExtra(DirPick.EXTRA_PATH);
            if (path == null || path.length() == 0) return;
            final File root = new File(path);
            if (!root.isDirectory()) {
                host.toast("这个目录已经不存在了");
                return;
            }
            Sheets.prompt(host, "歌单名称", root.getName(), false, new Sheets.OnText() {
                @Override
                public void on(String text) {
                    final Playlist p = Lib.get(host).openOrCreate(text);
                    if (p == null) {
                        host.toast("无法创建歌单：名称不合法、重名或已达数量上限");
                        return;
                    }
                    Logs.b("import dir: target=" + p.key + " root=" + root.getAbsolutePath());
                    showProgress(host, "正在导入歌单");
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            int count = 0;
                            String error = null;
                            try {
                                count = importDir(root, p);
                            } catch (Exception e) {
                                Logs.e("import dir", e);
                                error = e.getClass().getSimpleName();
                            } finally {
                                final int done = count;
                                final String err = error;
                                host.runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        dismissProgress();
                                        if (err != null) {
                                            host.toast("导入中断：" + err + "，已加入 " + done + " 首");
                                        } else if (done == 0) {
                                            host.toast("没有找到可导入的音频");
                                        } else {
                                            host.toast("导入完成，共 " + done + " 首");
                                        }
                                        host.rescan(null);
                                    }
                                });
                            }
                        }
                    }, "import-dir").start();
                }
            });
        } else if (reqCode == REQ_FILES) {
            Playlist p = pendingPlaylistKey == null ? null : Lib.get(host).byKey(pendingPlaylistKey);
            if (p == null) return;
            final List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (uris.isEmpty()) return;
            final Playlist target = p;
            importUris(host, target.dir, uris, new Runnable() {
                @Override
                public void run() {
                    host.rescan(null);
                }
            });
        }
    }

    /** Imports a list of content uris into dir, with a progress dialog and a completion callback. */
    static void importUris(final Activity host, final File dir, final List<Uri> uris, final Runnable after) {
        if (uris == null || uris.isEmpty()) {
            if (after != null) after.run();
            return;
        }
        final ContentResolver cr = host.getContentResolver();
        Paths.mk(dir);
        showProgress(host, "正在加入歌单");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                int skip = 0;
                int i = 0;
                String error = null;
                try {
                for (Uri u : uris) {
                    i++;
                    String label = displayName(cr, u);
                    if (label == null) {
                        skip++;
                        Logs.v("import: skip unknown uri " + u);
                        continue;
                    }
                    paint("正在处理 " + i + "/" + uris.size() + " · " + label, i - 1, uris.size());
                    String got = copyInto(cr, u, dir);
                    if (got != null) {
                        ok++;
                        Logs.v("import: " + label + " -> " + got);
                    } else {
                        skip++;
                        Logs.b("import: failed " + label);
                    }
                    paint("已加入 " + ok + " 首 · " + i + "/" + uris.size(), i, uris.size());
                }
                } catch (Exception e) {
                    Logs.e("import uris", e);
                    error = e.getClass().getSimpleName();
                }
                final int count = ok;
                final String err = error;
                final int failed = skip;
                Logs.b("import done: ok=" + count + " failed=" + failed + " -> " + dir.getName());
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        dismissProgress();
                        if (err != null) {
                            Ui.toast(host, "导入中断：" + err + "，已加入 " + count + " 首");
                        } else if (count == 0) {
                            Ui.toast(host, "没有可导入的文件");
                        } else {
                            Ui.toast(host, "已加入歌单，共 " + count + " 首");
                        }
                        if (after != null) after.run();
                        if (count > 0) Lib.get(host).scanAsync((Runnable) null);
                    }
                });
            }
        }, "import-uris").start();
    }

    /**
     * Publishes a freshly imported file: the audio lands in the library, then every playlist that
     * asked for it gets a pointer. Without this the list only updates after the next full scan.
     */
    private static void live(File dir, File produced) {
        try {
            android.app.Application app = App.get();
            if (app == null || produced == null) return;
            Lib lib = Lib.get(app);
            Song s = lib.addLive(Paths.DIR_IMPORTED, produced);
            if (s == null) s = lib.findByRel(relOf(produced));
            if (s == null || dir == null) return;
            Playlist target = playlistOf(app, lib, dir);
            if (target == null || target.isImported()) return;
            String cluster = clusterInside(dir, target.dir);
            lib.addSongTo(target, s, cluster);
        } catch (Exception e) {
            Logs.e("live add", e);
        }
    }

    /** Playlist that owns {@code dir}, which may be the playlist itself or one of its clusters. */
    private static Playlist playlistOf(android.content.Context ctx, Lib lib, File dir) {
        String key = dir.getName();
        File parent = dir.getParentFile();
        if (parent != null && !parent.equals(Paths.playlistsDir())) key = parent.getName();
        Playlist p = lib.byKey(key);
        if (p != null) return p;
        for (Playlist x : lib.playlists()) {
            if (dir.getAbsolutePath().startsWith(x.dir.getAbsolutePath())) return x;
        }
        return null;
    }

    /** Cluster directory name when {@code dir} is nested one level below the playlist. */
    private static String clusterInside(File dir, File playlistDir) {
        if (dir == null || playlistDir == null) return null;
        if (dir.getAbsolutePath().equals(playlistDir.getAbsolutePath())) return null;
        File parent = dir.getParentFile();
        if (parent != null && parent.getAbsolutePath().equals(playlistDir.getAbsolutePath())) {
            return dir.getName();
        }
        return null;
    }

    /** Path of {@code f} relative to the playlists root, '/'-separated. */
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

    // ------------------------------------------------------------------ tree import

    private static int importTree(ContentResolver cr, Uri tree, Playlist p) {
        if (p == null) return 0;
        Paths.mk(p.dir);
        paint("正在查找音乐文件…", -1, -1);
        scanDirs = 0;
        Logs.b("import tree: root children=" + children(cr, tree).size() + " uri=" + tree);
        Doc source = findFirstMusicDir(cr, tree, 0);
        Logs.b("import tree: scanned " + scanDirs + " dir(s), source=" + (source == null ? "none" : source.name));
        if (source == null) {
            if (scanDirs >= MAX_SCAN_DIRS) {
                paint("目录太多，已扫描 " + scanDirs + " 个目录仍未找到音乐，请直接选择歌曲所在文件夹", -1, -1);
            }
            // The name based search found nothing: a provider may hide extensions or report a
            // generic mime type, so fall back to opening files and sniffing their first bytes.
            int[] fallback = new int[] { 0 };
            Logs.b("import tree: name search found nothing, sniffing content instead");
            sniffTree(cr, tree, p.dir, 0, fallback, new int[] { MAX_SNIFF_FILES });
            return fallback[0];
        }
        int[] counter = new int[] { 0 };
        List<Doc> kids = children(cr, source.uri);
        List<Doc> subdirs = new ArrayList<>();
        for (Doc d : kids) {
            if (d.dir) {
                subdirs.add(d);
            } else if (d.looksLikeMedia()) {
                if (copyInto(cr, d.uri, p.dir) != null) counter[0]++;
                report(counter[0], d.name);
            }
        }
        if (!subdirs.isEmpty()) {
            Doc first = subdirs.get(0);
            File clusterDir = new File(p.dir, Paths.sanitizeFileName(Paths.baseOf(first.name)));
            Paths.mk(clusterDir);
            copyTree(cr, first, clusterDir, 0, counter);
            for (int i = 1; i < subdirs.size(); i++) {
                copyTree(cr, subdirs.get(i), clusterDir, 0, counter);
            }
        }
        return counter[0];
    }

    private static void report(int copied, String name) {
        paint("已导入 " + copied + " 首 · 当前：" + (name == null ? "" : name), -1, -1);
    }

    // ------------------------------------------------------------------ native directory import

    /** Imports a folder straight off the file system; only used with MANAGE_EXTERNAL_STORAGE. */
    private static int importDir(File root, Playlist p) {
        if (p == null || root == null) return 0;
        Paths.mk(p.dir);
        paint("正在查找音乐文件…", -1, -1);
        scanDirs = 0;
        File source = firstMusicDir(root, 0);
        Logs.b("import dir: source=" + (source == null ? "none" : source.getAbsolutePath())
                + " scanned=" + scanDirs);
        int[] counter = new int[] { 0 };
        if (source == null) {
            Logs.b("import dir: nothing by name, sniffing content");
            sniffDir(root, p.dir, 0, counter, new int[] { MAX_SNIFF_FILES });
            return counter[0];
        }
        List<File> subdirs = new ArrayList<>();
        File[] kids = source.listFiles();
        if (kids != null) {
            Arrays.sort(kids, BY_NAME);
            for (File k : kids) {
                if (k.isDirectory()) {
                    subdirs.add(k);
                } else if (Paths.isSupportedName(k.getName())) {
                    if (copyFromFile(k, p.dir) != null) counter[0]++;
                    report(counter[0], k.getName());
                }
            }
        }
        if (!subdirs.isEmpty()) {
            // Same rule as the SAF import: the first sub folder becomes the cluster, the rest join it.
            File clusterDir = new File(p.dir,
                    Paths.sanitizeFileName(Paths.baseOf(subdirs.get(0).getName())));
            Paths.mk(clusterDir);
            for (File sub : subdirs) copyDir(sub, clusterDir, 0, counter);
        }
        return counter[0];
    }

    /** First directory that directly holds a supported file, depth first, breadth capped. */
    private static File firstMusicDir(File dir, int depth) {
        if (dir == null || depth > MAX_SCAN_DEPTH || scanDirs >= MAX_SCAN_DIRS) return null;
        scanDirs++;
        if (scanDirs % 20 == 0) {
            paint("正在查找音乐文件 · 已扫描 " + scanDirs + " 个目录", -1, -1);
        }
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        Arrays.sort(kids, BY_NAME);
        for (File k : kids) {
            if (k.isFile() && Paths.isSupportedName(k.getName())) return dir;
        }
        for (File k : kids) {
            if (!k.isDirectory() || k.getName().startsWith(".")) continue;
            File hit = firstMusicDir(k, depth + 1);
            if (hit != null) return hit;
            if (scanDirs >= MAX_SCAN_DIRS) return null;
        }
        return null;
    }

    private static void copyDir(File dir, File out, int depth, int[] counter) {
        if (dir == null || depth > MAX_SCAN_DEPTH) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        Arrays.sort(kids, BY_NAME);
        for (File k : kids) {
            if (k.isDirectory()) {
                copyDir(k, out, depth + 1, counter);
            } else if (Paths.isSupportedName(k.getName())) {
                if (copyFromFile(k, out) != null) counter[0]++;
                report(counter[0], k.getName());
            }
        }
    }

    private static void sniffDir(File dir, File out, int depth, int[] counter, int[] budget) {
        if (dir == null || depth > MAX_SCAN_DEPTH || budget[0] <= 0) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        Arrays.sort(kids, BY_NAME);
        for (File k : kids) {
            if (budget[0] <= 0) return;
            if (k.isDirectory()) {
                sniffDir(k, out, depth + 1, counter, budget);
            } else {
                budget[0]--;
                if (copyFromFile(k, out) != null) {
                    counter[0]++;
                    report(counter[0], k.getName());
                }
            }
        }
    }

    /** Copies one file system file through conversion into the library and drops a pointer. */
    public static String copyFromFile(File src, File dir) {
        if (src == null || !src.isFile() || !src.canRead()) return null;
        String base = Paths.sanitizeFileName(Paths.baseOf(src.getName()));
        File tmp = new File(Paths.workDir(), "incoming.bin");
        try {
            Paths.mk(Paths.workDir());
            Lib.copyFile(src, tmp);
            String ext = Paths.sniffExt(tmp);
            if (ext == null) ext = Paths.extOf(src.getName());
            if (ext == null) {
                Logs.b("import: unknown content " + src.getName());
                return null;
            }
            File named = new File(Paths.workDir(), "incoming." + ext);
            if (!tmp.renameTo(named)) {
                Lib.copyFile(tmp, named);
                tmp.delete();
            }
            File lib = Paths.dirOf(Paths.DIR_IMPORTED);
            Paths.mk(lib);
            File produced = Converter.process(named, lib, new File(lib, base + "." + ext));
            named.delete();
            if (produced == null) {
                Logs.b("import: convert failed " + src.getName());
                return null;
            }
            File canon = Lib.get(App.get()).canonicalFile(produced);
            File real = canon != null ? canon : produced;
            live(dir, real);
            return real.getName();
        } catch (Exception e) {
            Logs.e("import: file " + src.getName(), e);
            return null;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static final Comparator<File> BY_NAME = new Comparator<File>() {
        @Override
        public int compare(File a, File b) {
            return a.getName().compareToIgnoreCase(b.getName());
        }
    };

    /** Last resort: walk the tree and let copyInto decide by content, with a hard budget. */
    private static final int MAX_SNIFF_FILES = 600;

    private static void sniffTree(ContentResolver cr, Uri dir, File out,
                                  int depth, int[] counter, int[] budget) {
        if (depth > MAX_SCAN_DEPTH || budget[0] <= 0) return;
        for (Doc d : children(cr, dir)) {
            if (budget[0] <= 0) return;
            if (d.dir) {
                sniffTree(cr, d.uri, out, depth + 1, counter, budget);
            } else {
                budget[0]--;
                if (copyInto(cr, d.uri, out) != null) {
                    counter[0]++;
                    report(counter[0], d.name);
                }
            }
        }
    }

    private static void copyTree(ContentResolver cr, Doc d, File dir, int depth, int[] counter) {
        if (depth > 8) return;
        if (d.dir) {
            for (Doc kid : children(cr, d.uri)) copyTree(cr, kid, dir, depth + 1, counter);
        } else if (d.looksLikeMedia()) {
            if (copyInto(cr, d.uri, dir) != null) counter[0]++;
            report(counter[0], d.name);
        }
    }

    /** Directory queries are capped so a huge tree can never look like a freeze. */
    private static final int MAX_SCAN_DIRS = 4000;
    private static final int MAX_SCAN_DEPTH = 8;
    private static int scanDirs;

    /** Depth first search for the first directory that directly contains a music file. */
    private static Doc findFirstMusicDir(ContentResolver cr, Uri tree, int depth) {
        if (depth > MAX_SCAN_DEPTH || scanDirs >= MAX_SCAN_DIRS) return null;
        scanDirs++;
        if (scanDirs % 20 == 0) {
            paint("正在查找音乐文件 · 已扫描 " + scanDirs + " 个目录", -1, -1);
        }
        List<Doc> kids = children(cr, tree);
        for (Doc d : kids) {
            if (d.looksLikeMedia()) {
                return new Doc(tree, "", true);
            }
        }
        for (Doc d : kids) {
            if (!d.dir) continue;
            Doc hit = findFirstMusicDir(cr, d.uri, depth + 1);
            if (hit != null) return hit;
            if (scanDirs >= MAX_SCAN_DIRS) return null;
        }
        return null;
    }

    // ------------------------------------------------------------------ copy helpers

    /**
     * Copies a content uri into the library and, when {@code dir} is a user playlist, drops a
     * pointer there.
     *
     * <p>Audio is stored exactly once, in "已导入歌曲". Everything else only references it, so an
     * import into five playlists costs one file plus five tiny text files.
     */
    public static String copyInto(ContentResolver cr, Uri uri, File dir) {
        String name = displayName(cr, uri);
        if (name == null || name.length() == 0) name = "audio_" + System.currentTimeMillis();
        String base = Paths.sanitizeFileName(Paths.baseOf(name));
        File tmp = new File(Paths.workDir(), "incoming.bin");
        try {
            InputStream in = cr.openInputStream(uri);
            if (in == null) return null;
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[128 * 1024];
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                out.flush();
            } finally {
                out.close();
                in.close();
            }
            // The extension comes from the bytes, not from the name: a provider may hand out a
            // name without one, and users rename files. Falling back to the name keeps working
            // for formats whose header we cannot recognise but the player still might.
            String ext = Paths.sniffExt(tmp);
            if (ext == null) ext = Paths.extOf(name);
            if (ext.length() == 0) {
                Logs.b("import: unknown content " + name + " (" + tmp.length() + " B)");
                return null;
            }
            File named = new File(Paths.workDir(), "incoming." + ext);
            if (!tmp.renameTo(named)) {
                Lib.copyFile(tmp, named);
                tmp.delete();
            }
            File libDir = Paths.dirOf(Paths.DIR_IMPORTED);
            Paths.mk(libDir);
            File produced = Converter.process(named, libDir, new File(libDir, base + "." + ext));
            if (produced == null) return null;
            // Importing the same song twice must not create a second copy: if the library already
            // holds this content, keep that file and point at it.
            android.app.Application app = App.get();
            if (app != null) produced = Lib.get(app).canonicalFile(produced);
            live(dir, produced);
            return produced.getName();
        } catch (Exception e) {
            Logs.e("import: copy " + name, e);
            return null;
        } finally {
            if (tmp.exists()) tmp.delete();
            File stale = new File(Paths.workDir(), "incoming." + Paths.extOf(name));
            if (stale.exists()) stale.delete();
        }
    }

    public static String displayName(ContentResolver cr, Uri uri) {
        Cursor c = null;
        try {
            if ("file".equals(uri.getScheme())) {
                String path = uri.getPath();
                return path == null ? null : new File(path).getName();
            }
            c = cr.query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
            if (c != null && c.moveToFirst()) {
                String shown = c.getString(0);
                if (shown != null && shown.trim().length() > 0) return shown.trim();
            }
        } catch (Exception e) {
            Logs.b("saf name " + uri + " (" + e.getClass().getSimpleName() + ")");
        } finally {
            if (c != null) c.close();
        }
        // Tree uris often refuse the OpenableColumns query; their document id still carries the
        // folder name after the storage prefix, e.g. "primary:Music/MyList".
        String id = null;
        try {
            id = DocumentsContract.getTreeDocumentId(uri);
        } catch (Exception ignored) {
        }
        if (id != null) {
            int colon = id.indexOf(':');
            String tail = colon >= 0 ? id.substring(colon + 1) : id;
            int slash = tail.lastIndexOf('/');
            String last = slash >= 0 ? tail.substring(slash + 1) : tail;
            if (last.length() > 0) return last;
        }
        String seg = uri.getLastPathSegment();
        return seg == null ? null : seg;
    }

    private static List<Doc> children(ContentResolver cr, Uri tree) {
        List<Doc> out = new ArrayList<>();
        String docId;
        try {
            docId = DocumentsContract.getDocumentId(tree);
        } catch (Exception e) {
            docId = DocumentsContract.getTreeDocumentId(tree);
        }
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        Cursor c = null;
        try {
            c = cr.query(kids, new String[] {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE }, null, null, null);
            while (c != null && c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                out.add(new Doc(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, isDir, mime));
            }
            if (out.isEmpty()) {
                Logs.b("saf children empty for " + docId);
            }
        } catch (Exception e) {
            // A provider that refuses this particular query must not look like an empty folder.
            Logs.e("saf children " + docId, e);
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    private static final class Doc {
        final Uri uri;
        final String name;
        final boolean dir;
        final String mime;

        Doc(Uri uri, String name, boolean dir) {
            this(uri, name, dir, null);
        }

        Doc(Uri uri, String name, boolean dir, String mime) {
            this.uri = uri;
            this.name = name;
            this.dir = dir;
            this.mime = mime;
        }

        /**
         * A provider may hide the extension or report a generic one, so the declared mime type is
         * an equally valid reason to try opening a document.
         */
        boolean looksLikeMedia() {
            if (dir) return false;
            if (Paths.isSupportedName(name)) return true;
            if (mime == null) return false;
            return mime.startsWith("audio/") || mime.startsWith("video/");
        }
    }
}
