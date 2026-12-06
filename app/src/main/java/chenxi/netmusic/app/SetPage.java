package chenxi.netmusic.app;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/** Settings tab: help, custom extension, rescans and small extras. */
public class SetPage extends ScrollView {

    private final Main host;
    private final LinearLayout box;

    public SetPage(Main host) {
        super(host);
        this.host = host;
        setBackgroundColor(Ui.BG);
        box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(18), Ui.dp(22), Ui.dp(18), Ui.dp(30));
        addView(box, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    public void refresh() {
        box.removeAllViews();
        TextView title = Ui.bold(host, "设置", 22, Ui.TEXT);
        box.addView(title);
        box.addView(gap(18));

        section("使用");
        row("操作说明", "完整功能说明，可搜索", new Runnable() {
            @Override
            public void run() {
                host.openHelp();
            }
        });
        row("自定义扩展名", extraExtText(), new Runnable() {
            @Override
            public void run() {
                editExtraExt();
            }
        });
        row("重新扫描媒体库", "已扫描 " + snack(Lib.get(host).scannedAt()), new Runnable() {
            @Override
            public void run() {
                host.rescan(null);
            }
        });

        section("播放");
        row("定时关闭", sleepText(), new Runnable() {
            @Override
            public void run() {
                host.showTab(0);
                host.toast("播放页右上角可设置定时关闭");
            }
        });
        row("播放模式", modeText(), new Runnable() {
            @Override
            public void run() {
                int m = (Pl.get().mode() + 1) % 3;
                Pl.get().setMode(m);
                refresh();
            }
        });
        row("音频焦点", focusText(), new Runnable() {
            @Override
            public void run() {
                Pl.get().setFocusEnabled(!Pl.get().focusEnabled());
                host.toast(Pl.get().focusEnabled()
                        ? "已改为：独占音频，被打断就暂停"
                        : "已改为：不干预，与其他声音同放");
                refresh();
            }
        });
        row("拔出耳机 / 断开蓝牙", routeText(), new Runnable() {
            @Override
            public void run() {
                chooseRouteMode();
            }
        });

        section("权限与后台");
        row("通知权限", Perms.notificationsText(host), new Runnable() {
            @Override
            public void run() {
                if (Perms.hasNotifications(host)) {
                    host.toast("通知权限已开启");
                    return;
                }
                Perms.askNotifications(host);
            }
        });
        row("读取媒体权限", Perms.mediaText(host), new Runnable() {
            @Override
            public void run() {
                Perms.askMedia(host);
            }
        });
        row("所有文件访问权限", Perms.allFilesText(), new Runnable() {
            @Override
            public void run() {
                Perms.askAllFiles(host);
            }
        });
        row("忽略电池优化", Perms.batteryText(host), new Runnable() {
            @Override
            public void run() {
                Perms.askIgnoreBattery(host);
            }
        });

        section("诊断");
        row("日志", "当前：" + Logs.levelName() + " · 基础写 basic.log，所有再加明细", new Runnable() {
            @Override
            public void run() {
                chooseLogLevel();
            }
        });
        logRow("基础日志", Logs.basicFile());
        logRow("所有日志", Logs.verboseFile());
        logRow("崩溃记录", Logs.crashFile());

        section("数据");
        row("存储位置", storageText(), new Runnable() {
            @Override
            public void run() {
                host.pickStorageDir();
            }
        });
        if (Paths.isExternalStorage()) {
            row("还原到私有目录", "把曲库迁回应用内部存储", new Runnable() {
                @Override
                public void run() {
                    host.confirmRestore();
                }
            });
        }
        row("导出配置", "把歌单、歌曲与设置打包成 zip", new Runnable() {
            @Override
            public void run() {
                exportConfig();
            }
        });
        row("导入配置", "从 zip 备份恢复歌单与歌曲", new Runnable() {
            @Override
            public void run() {
                importConfig();
            }
        });

        section("关于");
        row("版本", versionText(), null);
        row("检查更新", "看看有没有新版本", new Runnable() {
            @Override
            public void run() {
                checkUpdate();
            }
        });
        link("项目地址", Update.PROJECT_URL, Update.PROJECT_URL);
        // The cap only limits user playlists; the two built-ins ("已导入歌曲", "红心歌单") are not
        // counted, so showing the raw total against 150 read as "you already have 2 used up".
        int custom = 0;
        for (Playlist p : Lib.get(host).playlists()) {
            if (!p.isSystem()) custom++;
        }
        row("歌单上限", custom + " / " + Paths.MAX_PLAYLISTS + " 个自定义歌单", null);
        row("设计说明", "全部界面自绘，无第三方库", null);
    }

    /** Clickable link row: the value is shown in accent colour and opens the system browser. */
    private void link(String name, String value, final String url) {
        LinearLayout r = new LinearLayout(host);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(Ui.round(Ui.CARD, 14));
        r.setPadding(Ui.dp(14), Ui.dp(13), Ui.dp(14), Ui.dp(13));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = Ui.dp(8);

        r.addView(Ui.text(host, name, 15, Ui.TEXT));
        TextView v = Ui.text(host, value, 12, Ui.ACCENT);
        v.setPadding(0, Ui.dp(3), 0, 0);
        r.addView(v);
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openUrl(url);
            }
        });
        box.addView(r, rp);
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            host.startActivity(i);
        } catch (Exception e) {
            host.toast("没有可打开网页的应用");
        }
    }

    private String versionText() {
        try {
            android.content.pm.PackageInfo pi = host.getPackageManager()
                    .getPackageInfo(host.getPackageName(), 0);
            return pi.versionName + " (" + pi.versionCode + ")";
        } catch (Exception e) {
            return "1.0 (1)";
        }
    }

    private void checkUpdate() {
        host.toast("正在检查更新…");
        Update.check(host, new Update.Result() {
            @Override
            public void done(String latest, boolean newer) {
                if (latest == null) {
                    host.toast("检查失败，请确认网络可用");
                } else if (newer) {
                    host.toast("当前不是最新版Σ( ° △ °|||)︴，最新版为 Version " + latest);
                } else {
                    host.toast("已是最新版(｡>∀<｡)");
                }
            }
        });
    }

    private static final int REQ_IMPORT_ZIP = 7101;

    /** Export runs on a worker: a few hundred MB of media must not block the UI thread. */
    private void exportConfig() {
        host.toast("正在打包…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                File zip = null;
                String err = null;
                try {
                    zip = Backup.exportZip(host);
                    Backup.pruneExports(3);
                } catch (Exception e) {
                    err = e.getClass().getSimpleName();
                    Logs.e("backup: export", e);
                }
                final File made = zip;
                final String fail = err;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (made == null) {
                            host.toast("导出失败：" + fail);
                            return;
                        }
                        shareZip(made);
                        refresh();
                    }
                });
            }
        }, "backup").start();
    }

    private void shareZip(File zip) {
        Uri uri = ExportProvider.uriFor(zip.getName());
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.putExtra(Intent.EXTRA_SUBJECT, zip.getName());
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            host.startActivity(Intent.createChooser(i, "导出配置"));
        } catch (Exception e) {
            host.toast("没有可用的分享应用");
        }
    }

    private void importConfig() {
        Sheets.confirm(host, "导入配置",
                "将把备份里的歌单、歌曲文件与设置合并到当前数据，同名的以备份为准，不会删除现在多出来的歌。",
                new Runnable() {
                    @Override
                    public void run() {
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("*/*");
                        try {
                            host.startActivityForResult(i, REQ_IMPORT_ZIP);
                        } catch (Exception e) {
                            host.toast("系统不支持文件选择");
                        }
                    }
                });
    }

    /** Called by Main once the picker returns a zip. */
    void onImportZip(Uri uri) {
        host.toast("正在导入…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int n = 0;
                String err = null;
                try {
                    n = Backup.importZip(host, uri);
                } catch (Exception e) {
                    err = e.getClass().getSimpleName();
                    Logs.e("backup: import", e);
                }
                final int count = n;
                final String fail = err;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (fail != null) {
                            host.toast("导入失败：" + fail);
                            return;
                        }
                        host.toast("已导入 " + count + " 个文件");
                        // The zip carried meta.json and order.json; keep them and let the rescan
                        // validate entries by size + mtime instead of throwing the cache away.
                        host.rescan(new Runnable() {
                            @Override
                            public void run() {
                                refresh();
                            }
                        });
                    }
                });
            }
        }, "restore").start();
    }

    int importRequestCode() {
        return REQ_IMPORT_ZIP;
    }

    private void section(String name) {
        TextView t = Ui.text(host, name, 12, Ui.DIM);
        t.setPadding(0, Ui.dp(14), 0, Ui.dp(6));
        box.addView(t);
    }

    private void row(String name, String value, final Runnable action) {
        LinearLayout r = new LinearLayout(host);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(Ui.round(Ui.CARD, 14));
        r.setPadding(Ui.dp(14), Ui.dp(13), Ui.dp(14), Ui.dp(13));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = Ui.dp(8);

        LinearLayout left = new LinearLayout(host);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.text(host, name, 15, Ui.TEXT));
        if (value != null && value.length() > 0) {
            TextView v = Ui.text(host, value, 12, Ui.DIM);
            v.setPadding(0, Ui.dp(3), 0, 0);
            left.addView(v);
        }
        r.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (action != null) {
            r.addView(Ui.icon(host, R.drawable.ic_more, Ui.ICON_XS, Ui.DIM));
            r.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    action.run();
                }
            });
        }
        box.addView(r, rp);
    }

    private TextView gap(int dp) {
        TextView t = new TextView(host);
        t.setHeight(Ui.dp(dp));
        return t;
    }

    private String extraExtText() {
        String e = Paths.prefs().getString("extra_ext", "");
        return e == null || e.length() == 0 ? "未设置，可在设置里添加一个" : "." + e;
    }

    private void editExtraExt() {
        Sheets.prompt(host, "自定义扩展名（最多 6 位英文或数字）",
                Paths.prefs().getString("extra_ext", ""), false, new Sheets.OnText() {
                    @Override
                    public void on(String text) {
                        String v = text == null ? "" : text.trim().toLowerCase();
                        if (v.startsWith(".")) v = v.substring(1);
                        if (v.length() > 6) {
                            host.toast("最多 6 个字符");
                            return;
                        }
                        for (int i = 0; i < v.length(); i++) {
                            char c = v.charAt(i);
                            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9');
                            if (!ok) {
                                host.toast("只能使用英文或数字");
                                return;
                            }
                        }
                        Paths.prefs().edit().putString("extra_ext", v).apply();
                        Lib.get(host).metaCacheInvalidate();
                        host.rescan(null);
                        refresh();
                    }
                });
    }

    private void chooseLogLevel() {
        final String[] items = { "关闭", "基础", "所有" };
        new AlertDialog.Builder(host)
                .setTitle("日志级别")
                .setSingleChoiceItems(items, Logs.level(), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Logs.setLevel(which);
                        Logs.b("log level -> " + Logs.levelName());
                        d.dismiss();
                        refresh();
                    }
                })
                .show();
    }

    /**
     * Log row with its own menu: tapping the row exports, the three dots also offer delete.
     * Logs grow without any cap, so a delete path has to exist next to the export path.
     */
    private void logRow(String name, final File f) {
        LinearLayout r = new LinearLayout(host);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackground(Ui.round(Ui.CARD, 14));
        r.setPadding(Ui.dp(14), Ui.dp(13), Ui.dp(14), Ui.dp(13));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = Ui.dp(8);

        LinearLayout left = new LinearLayout(host);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.text(host, name, 15, Ui.TEXT));
        TextView v = Ui.text(host, fileInfo(f), 12, Ui.DIM);
        v.setPadding(0, Ui.dp(3), 0, 0);
        left.addView(v);
        r.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final ImageView more = Ui.tapIcon(host, R.drawable.ic_more, Ui.ICON_SM, Ui.DIM);
        r.addView(more);

        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                shareLog(f);
            }
        });
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                Sheets.menu(host, more, new String[] { "导出", "删除" }, new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        if (index == 0) {
                            shareLog(f);
                        } else {
                            confirmDeleteLog(f);
                        }
                    }
                });
            }
        });
        box.addView(r, rp);
    }

    /** Two-step delete: the dialog names the file so it is obvious what disappears. */
    private void confirmDeleteLog(final File f) {
        String size = (f != null && f.isFile()) ? ((f.length() + 1023) / 1024) + " KB" : "空";
        Sheets.confirm(host, "删除日志",
                "将删除 " + (f == null ? "日志文件" : f.getName()) + "（" + size + "），删除后不可恢复。",
                new Runnable() {
                    @Override
                    public void run() {
                        boolean ok = deleteLog(f);
                        host.toast(ok ? "日志已删除" : "没有可删除的日志");
                        refresh();
                    }
                });
    }

    /** Removes the log and its rotated copy; returns true when at least one file was removed. */
    private boolean deleteLog(File f) {
        if (f == null) return false;
        boolean ok = false;
        if (f.isFile()) ok = f.delete() || ok;
        File rotated = new File(f.getParentFile(), f.getName() + ".1");
        if (rotated.isFile()) ok = rotated.delete() || ok;
        Logs.b("log deleted: " + f.getName() + " ok=" + ok);
        return ok;
    }

    private String fileInfo(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return "暂无记录";
        long kb = (f.length() + 1023) / 1024;
        return kb + " KB · 点击导出";
    }

    private void shareLog(File f) {
        if (f == null || !f.isFile() || f.length() == 0) {
            host.toast("还没有日志");
            return;
        }
        Uri uri = LogProvider.uriFor(f.getName());
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            host.startActivity(Intent.createChooser(i, "导出日志"));
        } catch (Exception e) {
            host.toast("没有可用的分享应用");
        }
    }

    /** Where the library currently lives, shown on the storage row. */
    private String storageText() {
        String where = Storage.currentLocation();
        if (Paths.isExternalStorage()) return where + " · 点击更改";
        return where + " · 点击改到外置目录";
    }

    private String modeText() {
        int m = Pl.get().mode();
        if (m == Pl.MODE_SINGLE) return "单曲循环";
        if (m == Pl.MODE_SHUFFLE) return "随机播放";
        return "列表循环";
    }

    private void chooseRouteMode() {
        final String[] items = { "只在会外放时暂停", "从不暂停" };
        int current = Pl.get().routeMode() == Pl.ROUTE_NEVER ? 1 : 0;
        new AlertDialog.Builder(host)
                .setTitle("拔出耳机 / 断开蓝牙")
                .setSingleChoiceItems(items, current, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Pl.get().setRouteMode(which == 1 ? Pl.ROUTE_NEVER : Pl.ROUTE_SPEAKER);
                        d.dismiss();
                        refresh();
                    }
                })
                .show();
    }

    private String routeText() {
        return Pl.get().routeMode() == Pl.ROUTE_NEVER ? "从不暂停" : "只在会外放时暂停";
    }

    private String focusText() {
        return Pl.get().focusEnabled()
                ? "独占：来电或被其他 App 占用时暂停"
                : "不干预：与其他声音同时播放";
    }

    private String sleepText() {
        if (!Pl.get().hasSleepTimer()) return "未设置";
        long ms = Pl.get().sleepRemaining();
        if (ms <= 0) return "播放完当前歌曲后停止";
        return "剩余 " + Ui.time(ms);
    }

    private String snack(long ts) {
        if (ts <= 0) return "尚未扫描";
        long min = (System.currentTimeMillis() - ts) / 60000L;
        if (min <= 0) return "刚刚";
        return min + " 分钟前";
    }
}
