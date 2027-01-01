package chenxi.netmusic.app;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Single activity host: bottom tab bar + the three pages. */
public class Main extends android.app.Activity {

    static final int TAB_PLAY = 0;
    private static final int TAB_LIST = 1;
    private static final int TAB_SET = 2;

    private Lib lib;
    private FrameLayout content;
    private LiquidDock dock;
    private final ImageView[] tabIcons = new ImageView[3];
    private final TextView[] tabLabels = new TextView[3];
    private final LinearLayout[] tabItems = new LinearLayout[3];

    private PlayPage playPage;
    private ListPage listPage;
    private SetPage setPage;
    private int tab = TAB_PLAY;
    private int themeGen;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lib = Lib.get(this);
        lib.addWatcher(libWatcher);
        Pl.get().loadMode();
        Pl.get().exitHook = new Runnable() {
            @Override
            public void run() {
                finish();
                System.exit(0);
            }
        };
        buildShell();
        int startTab = TAB_PLAY;
        Intent startIntent = getIntent();
        if (startIntent != null) {
            int want = startIntent.getIntExtra("tab", -1);
            if (want == TAB_PLAY || want == TAB_LIST || want == TAB_SET) startTab = want;
        }
        themeGen = Theme.generation;
        Nav.push(this, Nav.KIND_MAIN, startTab);
        applyTab(startTab);
        if (lib.scannedAt() == 0) {
            lib.scanAsync(new Lib.ScanListener() {
                @Override
                public void onScanTick() {
                    primeIfIdle();
                    refreshAll();
                }

                @Override
                public void onScanDone() {
                    primeIfIdle();
                    refreshAll();
                }
            });
        } else {
            // A player instance opened on top of another page reuses the already scanned library
            // instead of walking the whole storage tree again on every song tap.
            primeIfIdle();
            refreshAll();
        }
        askNotifications();
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                try {
                    requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 11);
                } catch (Exception e) {
                    // Not fatal: playback still works, only the media notification stays hidden.
                    Logs.b("main: notification permission request failed (" + e.getClass().getSimpleName() + ")");
                }
            }
        }
    }

    private void buildShell() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(Ui.backdrop(this));

        content = new FrameLayout(this);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        cp.bottomMargin = Ui.dp(100);
        root.addView(content, cp);

        int dockH = Ui.dp(72);
        dock = new LiquidDock(this);
        FrameLayout.LayoutParams dp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dockH, Gravity.BOTTOM);
        dp.leftMargin = Ui.dp(14);
        dp.rightMargin = Ui.dp(14);
        dp.bottomMargin = Ui.dp(12);
        root.addView(dock, dp);

        String[] names = { "播放", "歌单", "设置" };
        int[] icons = { R.drawable.ic_music, R.drawable.ic_list, R.drawable.ic_settings };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setClickable(true);
            item.setContentDescription(names[i]);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            ImageView ic = Ui.icon(this, icons[i], 25, Ui.DIM);
            TextView tv = Ui.text(this, names[i], 11.5f, Ui.DIM);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(0, Ui.dp(4), 0, 0);
            item.addView(ic);
            item.addView(tv);
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showTab(idx);
                }
            });
            Ui.pressable(item, 0.92f);
            tabIcons[i] = ic;
            tabLabels[i] = tv;
            tabItems[i] = item;
            dock.addView(item, ip);
        }

        setContentView(root);
    }

    /** User-driven tab switch: push the new tab as a navigation layer before showing it. */
    void showTab(int which) {
        if (which != TAB_PLAY && which != TAB_LIST && which != TAB_SET) return;
        if (which == tab) return;
        Nav.push(this, Nav.KIND_MAIN, which);
        applyTab(which);
    }

    /** Called by Nav when back returns to an earlier tab state of this same Activity. */
    void restoreTabFromHistory(int which) {
        if (which != TAB_PLAY && which != TAB_LIST && which != TAB_SET) return;
        applyTab(which);
    }

    private void applyTab(int which) {
        tab = which;
        content.removeAllViews();
        if (which == TAB_PLAY) {
            if (playPage == null) playPage = new PlayPage(this);
            content.addView(playPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            playPage.refresh();
        } else if (which == TAB_LIST) {
            if (listPage == null) listPage = new ListPage(this);
            content.addView(listPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            listPage.refresh();
        } else {
            if (setPage == null) setPage = new SetPage(this);
            content.addView(setPage, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setPage.refresh();
        }
        for (int i = 0; i < 3; i++) {
            boolean on = i == which;
            int color = on ? Ui.ON_ACCENT : Ui.DIM;
            tabIcons[i].setColorFilter(color);
            tabLabels[i].setTextColor(color);
            tabLabels[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (dock != null) dock.setActive(which, true);
    }

    /** Rebuilds the shell and current page in place after the theme changes. */
    void applyThemeLive() {
        String keepDetail = (tab == TAB_SET && setPage != null) ? setPage.detailId() : null;
        int keepTab = tab;
        playPage = null;
        listPage = null;
        setPage = null;
        buildShell();
        applyTab(keepTab);
        if (keepTab == TAB_SET && keepDetail != null && setPage != null) {
            setPage.openDetail(keepDetail);
        }
        themeGen = Theme.generation;
        refreshAll();
    }

    /** First launch: park a random song on the deck, paused, so the page is never empty-looking. */
    private void primeIfIdle() {
        if (Pl.get().current() != null) return;
        // Prefer the saved queue/position over a random song: the shuffle cycle and the
        // previous-track history both hang off that container.
        if (Pl.get().resumePaused()) return;
        Playlist target = null;
        Playlist imported = lib.imported();
        if (imported != null && imported.count() > 0) {
            target = imported;
        } else {
            // Songs usually live in user playlists, not in the default one; walking the list
            // keeps the deck filled instead of leaving it dead on a fresh install.
            for (Playlist p : lib.playlists()) {
                if (p != null && !p.isSystem() && p.count() > 0) {
                    target = p;
                    break;
                }
            }
        }
        if (target == null) return;
        int n = target.count();
        int pick = (int) (Math.random() * n);
        Pl.get().primePaused(target, pick);
    }

    void refreshAll() {
        if (playPage != null) playPage.refresh();
        if (listPage != null) listPage.refresh();
    }

    void openDetail(Playlist p, String highlightRel) {
        Intent i = new Intent(this, Detail.class);
        i.putExtra("key", p.key);
        if (highlightRel != null) i.putExtra("rel", highlightRel);
        startActivity(i);
    }

    void openSearch() {
        startActivity(new Intent(this, SearchAct.class));
    }

    void openHelp() {
        startActivity(new Intent(this, HelpAct.class));
    }

    /** Keeps the visible lists in sync when a song is added without a full rescan. */
    private final Runnable libWatcher = new Runnable() {
        @Override
        public void run() {
            try {
                // The library rebuilds every Song on a rescan, so the transport queue has to be
                // re-pointed at the fresh objects before the page redraws.
                Pl.get().refreshQueueFromLib();
                primeIfIdle();
                refreshAll();
            } catch (Exception e) {
                Logs.e("watcher", e);
            }
        }
    };

    private static final int REQ_PLAYLIST_COVER = 7001;
    private String coverTargetKey;

    void pickPlaylistCover(Playlist p) {
        coverTargetKey = p.key;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_PLAYLIST_COVER);
        } catch (Exception e) {
            toast("系统不支持图片选择");
        }
    }

    // ------------------------------------------------------------------ storage location

    private static final int REQ_STORAGE = 7002;

    /** Opens the in-app browser so the user can pick where the library should live. */
    void pickStorageDir() {
        if (!Perms.hasAllFiles()) {
            toast("改存储位置需要「所有文件访问权限」");
            Perms.askAllFiles(this);
            return;
        }
        Intent i = new Intent(this, DirPick.class);
        try {
            String start = Paths.isExternalStorage()
                    ? Paths.storageBase().getParent()
                    : android.os.Environment.getExternalStorageDirectory().getAbsolutePath();
            if (start != null) i.putExtra(DirPick.EXTRA_START, start);
        } catch (Exception e) {
            Logs.b("storage: no start dir");
        }
        try {
            startActivityForResult(i, REQ_STORAGE);
        } catch (Exception e) {
            Logs.e("storage: pick", e);
            toast("无法打开文件浏览");
        }
    }

    private void confirmStorage(final String path) {
        final java.io.File chosen = new java.io.File(path);
        Sheets.confirm(this, "迁移存储位置",
                "将把整个曲库迁移到\n" + path + "\n\n迁移期间会短暂显示进度通知，完成后旧位置的数据会被删除。",
                new Runnable() {
                    @Override
                    public void run() {
                        Storage.moveTo(Main.this, chosen, new Storage.Done() {
                            @Override
                            public void on(boolean ok, String message) {
                                toast(message);
                                if (setPage != null) setPage.refresh();
                                refreshAll();
                            }
                        });
                    }
                });
    }

    /** Settings-page entry point for the "还原到私有目录" row. */
    void confirmRestore() {
        confirmRestoreStorage();
    }

    private void confirmRestoreStorage() {        Sheets.confirm(this, "还原到私有目录",
                "将把曲库迁回应用私有目录，外部目录里的副本会被删除。", new Runnable() {
                    @Override
                    public void run() {
                        Storage.restore(Main.this, new Storage.Done() {
                            @Override
                            public void on(boolean ok, String message) {
                                toast(message);
                                if (setPage != null) setPage.refresh();
                                refreshAll();
                            }
                        });
                    }
                });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_PLAYLIST_COVER && coverTargetKey != null && data.getData() != null) {
            final String key = coverTargetKey;
            final android.net.Uri uri = data.getData();
            toast("正在处理封面…");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    boolean ok = false;
                    try {
                        java.io.InputStream in = getContentResolver().openInputStream(uri);
                        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeStream(in);
                        if (in != null) in.close();
                        if (bmp != null) {
                            ok = Meta.saveSquare(bmp, lib.coverFileFor(key), Meta.COVER_MAX);
                            bmp.recycle();
                        }
                    } catch (Exception e) {
                        Logs.e("cover", e);
                    }
                    final boolean done = ok;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            toast(done ? "封面已更新" : "封面保存失败");
                            if (done) refreshAll();
                        }
                    });
                }
            }, "cover").start();
            return;
        }
        // Everything else (folder pick / file pick) belongs to the import flow.
        if (req == REQ_STORAGE) {
            String path = data.getStringExtra(DirPick.EXTRA_PATH);
            if (path == null || path.length() == 0) return;
            confirmStorage(path);
            return;
        }
        if (setPage != null && req == setPage.importRequestCode()) {
            setPage.onImportZip(data.getData());
            return;
        }
        ImportFlow.handle(this, req, res, data);
    }

    void rescan(final Runnable after) {
        lib.scanAsync(new Lib.ScanListener() {
            @Override
            public void onScanTick() {
                refreshAll();
            }

            @Override
            public void onScanDone() {
                refreshAll();
                if (after != null) after.run();
            }
        });
    }

    void toast(String s) {
        Ui.toast(this, s);
    }

    /** Detail hands control back here after a tap so the player page shows up immediately. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        int want = getIntent().getIntExtra("tab", -1);
        if (want == TAB_PLAY || want == TAB_LIST || want == TAB_SET) showTab(want);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (themeGen != Theme.generation) {
            applyThemeLive();
            return;
        }
        refreshAll();
    }

    @Override
    public void onBackPressed() {
        if (tab == TAB_SET && setPage != null && setPage.goBack()) return;
        Nav.back(this);
    }

    @Override
    protected void onDestroy() {
        Nav.removeOwner(this);
        lib.removeWatcher(libWatcher);
        super.onDestroy();
    }
}
