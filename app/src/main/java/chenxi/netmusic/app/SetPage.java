package chenxi.netmusic.app;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;

/**
 * Settings tab: a compact home of glass summary cards, each leading to a dedicated second-level
 * page (appearance, usage, playback, permissions, data, about). Parameters are laid out directly
 * on those pages instead of being buried in nested dialogs.
 */
public class SetPage extends ScrollView {

    private static final String PAGE_HOME = "home";
    private static final String PAGE_APPEARANCE = "appearance";
    private static final String PAGE_USAGE = "usage";
    private static final String PAGE_PLAY = "play";
    private static final String PAGE_PERMS = "perms";
    private static final String PAGE_DATA = "data";
    private static final String PAGE_ABOUT = "about";

    private final Main host;
    private final LinearLayout box;
    private String page = PAGE_HOME;
    private boolean resetScroll;
    private LinearLayout group;
    private boolean groupHasRow;

    public SetPage(Main host) {
        super(host);
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(16), Ui.dp(18), Ui.dp(16), Ui.dp(30));
        addView(box, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    String detailId() {
        return PAGE_HOME.equals(page) ? null : page;
    }

    void openDetail(String id) {
        if (id == null) return;
        switch (id) {
            case PAGE_APPEARANCE:
            case PAGE_USAGE:
            case PAGE_PLAY:
            case PAGE_PERMS:
            case PAGE_DATA:
            case PAGE_ABOUT:
                page = id;
                resetScroll = true;
                refresh();
                break;
            default:
                break;
        }
    }

    /** Handles the system back button while a second-level page is open. */
    boolean goBack() {
        if (PAGE_HOME.equals(page)) return false;
        page = PAGE_HOME;
        resetScroll = true;
        refresh();
        return true;
    }

    public void refresh() {
        int keep = getScrollY();
        box.removeAllViews();
        endGroup();
        if (PAGE_APPEARANCE.equals(page)) buildAppearance();
        else if (PAGE_USAGE.equals(page)) buildUsage();
        else if (PAGE_PLAY.equals(page)) buildPlay();
        else if (PAGE_PERMS.equals(page)) buildPerms();
        else if (PAGE_DATA.equals(page)) buildData();
        else if (PAGE_ABOUT.equals(page)) buildAbout();
        else buildHome();
        endGroup();
        if (resetScroll) {
            resetScroll = false;
            scrollTo(0, 0);
        } else {
            post(new Runnable() {
                @Override
                public void run() {
                    if (box.getHeight() > getHeight()) {
                        scrollTo(0, Math.min(keep, box.getHeight() - getHeight()));
                    }
                }
            });
        }
    }

    // ------------------------------------------------------------------ grouped rows

    /** Closes the current shared panel so the next widget starts outside it. */
    private void endGroup() {
        group = null;
        groupHasRow = false;
    }

    /**
     * Adds a row to the current shared panel, opening one when needed. Consecutive rows inside
     * the same section therefore share a single surface with hairline separators instead of
     * stacking individual cards.
     */
    private void addGrouped(View v) {
        if (group == null) {
            group = new LinearLayout(host);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setBackground(Ui.panel(26));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(10);
            box.addView(group, lp);
            groupHasRow = false;
        } else if (groupHasRow) {
            View line = new View(host);
            line.setBackgroundColor(Ui.hairline());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(1)));
            lp.leftMargin = Ui.dp(16);
            lp.rightMargin = Ui.dp(16);
            group.addView(line, lp);
        }
        group.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        groupHasRow = true;
    }

    // ------------------------------------------------------------------ home

    private void buildHome() {
        TextView title = Ui.bold(host, "设置", 26, Ui.TEXT);
        box.addView(title);
        TextView sub = Ui.text(host, "外观、播放与数据，分组收进每一页", 12.5f, Ui.DIM);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = Ui.dp(5);
        box.addView(sub, sp);
        box.addView(gap(16));

        navCard(R.drawable.ic_cover, "外观主题",
                Theme.accent.name + " · " + Theme.backdrop.name + " · 哑光主题", PAGE_APPEARANCE);
        navCard(R.drawable.ic_list, "使用与导入", usageSummary(), PAGE_USAGE);
        navCard(R.drawable.ic_music, "播放", playSummary(), PAGE_PLAY);
        navCard(R.drawable.ic_clock, "权限与后台", permsSummary(), PAGE_PERMS);
        navCard(R.drawable.ic_folder, "数据与诊断", dataSummary(), PAGE_DATA);
        navCard(R.drawable.ic_heart, "关于", "NetMusic+ · " + versionText() + " · ChenXi2903", PAGE_ABOUT);
    }

    private void navCard(int iconRes, String title, String summary, final String target) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(card, 16, 15, 12, 15);
        Ui.pressable(card, 0.98f);

        ImageView icon = Ui.icon(host, iconRes, 22, Ui.ACCENT_LIGHT);
        LinearLayout iconBox = new LinearLayout(host);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.addView(icon);
        card.addView(iconBox, new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34)));

        LinearLayout mid = new LinearLayout(host);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(Ui.dp(13), 0, Ui.dp(8), 0);
        mid.addView(Ui.bold(host, title, 16.5f, Ui.TEXT));
        TextView s = Ui.text(host, summary, 12.5f, Ui.DIM);
        s.setMaxLines(2);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPadding(0, Ui.dp(4), 0, 0);
        mid.addView(s);
        card.addView(mid, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView arrow = Ui.bold(host, "›", 22, Ui.ACCENT_LIGHT);
        arrow.setPadding(Ui.dp(4), 0, Ui.dp(4), 0);
        card.addView(arrow);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                page = target;
                resetScroll = true;
                refresh();
            }
        });
        addGrouped(card);
    }

    // ------------------------------------------------------------------ detail chrome

    private void detailHeader(String title) {
        endGroup();
        LinearLayout bar = new LinearLayout(host);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        ImageView back = Ui.tapIcon(host, R.drawable.ic_back, Ui.ICON_MD, Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goBack();
            }
        });
        bar.addView(back);
        TextView t = Ui.bold(host, title, 22, Ui.TEXT);
        t.setPadding(Ui.dp(4), 0, 0, 0);
        bar.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(bar);
        box.addView(gap(10));
    }

    // ------------------------------------------------------------------ appearance

    private void buildAppearance() {
        detailHeader("外观主题");
        box.addView(sectionNote("强调色会贯穿按钮、滑杆、选中态与图标高亮；切换后立即生效，并记住你的选择。"));
        box.addView(gap(8));

        previewCard();

        section("强调色");
        final Theme.Accent[] accents = Theme.ACCENTS;
        for (int rowStart = 0; rowStart < accents.length; rowStart += 3) {
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = rowStart; i < Math.min(rowStart + 3, accents.length); i++) {
                final Theme.Accent a = accents[i];
                final boolean on = a.key.equals(Theme.accent.key);
                LinearLayout item = new LinearLayout(host);
                item.setOrientation(LinearLayout.HORIZONTAL);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setBackground(Ui.chipBg(on, 16));
                Ui.pad(item, 10, 11, 8, 11);
                Ui.pressable(item, 0.95f);
                View dot = new View(host);
                GradientDrawable oval = new GradientDrawable();
                oval.setShape(GradientDrawable.OVAL);
                oval.setColor(a.main);
                oval.setStroke(Ui.dp(1.5f), on ? 0xFFFFFFFF : Ui.alpha(0xFFFFFFFF, 110));
                dot.setBackground(oval);
                item.addView(dot, new LinearLayout.LayoutParams(Ui.dp(16), Ui.dp(16)));
                TextView label = Ui.bold(host, a.name, 12.5f, on ? Ui.ON_ACCENT : Ui.TEXT);
                label.setPadding(Ui.dp(7), 0, 0, 0);
                label.setSingleLine(true);
                item.addView(label);
                item.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (Theme.accent == a) return;
                        Theme.setAccent(host, a.key);
                        host.applyThemeLive();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.leftMargin = i == rowStart ? 0 : Ui.dp(8);
                row.addView(item, lp);
            }
            row.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(10));
            addGrouped(row);
        }

        section("背景底色");
        for (final Theme.Backdrop b : Theme.BACKDROPS) {
            final boolean on = b.key.equals(Theme.backdrop.key);
            LinearLayout card = new LinearLayout(host);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(card, 16, 13, 16, 13);
            Ui.pressable(card, 0.98f);

            View swatch = new View(host);
            GradientDrawable oval = new GradientDrawable();
            oval.setShape(GradientDrawable.RECTANGLE);
            oval.setCornerRadius(Ui.dp(9));
            oval.setColors(new int[] { b.top, b.bottom });
            oval.setStroke(Ui.dp(1.2f), on ? 0xFFFFFFFF : Ui.alpha(0xFFFFFFFF, 80));
            swatch.setBackground(oval);
            card.addView(swatch, new LinearLayout.LayoutParams(Ui.dp(32), Ui.dp(32)));

            LinearLayout mid = new LinearLayout(host);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setPadding(Ui.dp(12), 0, Ui.dp(8), 0);
            mid.addView(Ui.bold(host, b.name, 15, on ? Ui.ACCENT_LIGHT : Ui.TEXT));
            TextView note = Ui.text(host, b.note, 12, Ui.DIM);
            note.setPadding(0, Ui.dp(3), 0, 0);
            mid.addView(note);
            card.addView(mid, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (on) card.addView(Ui.icon(host, R.drawable.ic_check, 20, Ui.ACCENT_LIGHT));

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (Theme.backdrop == b) return;
                    Theme.setBackdrop(host, b.key);
                    host.applyThemeLive();
                }
            });
            addGrouped(card);
        }
    }

    private void previewCard() {
        endGroup();
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.glass(23));
        Ui.pad(card, 16, 15, 16, 16);
        card.addView(Ui.text(host, "实时预览", 12, Ui.DIM));
        TextView headline = Ui.bold(host, "哑光主题 · " + Theme.accent.name, 19, Ui.TEXT);
        headline.setPadding(0, Ui.dp(6), 0, Ui.dp(10));
        card.addView(headline);

        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView primary = Ui.pill(host, "播放全部", true);
        row.addView(primary);
        TextView ghost = Ui.pill(host, "随机播放", false);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.leftMargin = Ui.dp(8);
        row.addView(ghost, glp);
        card.addView(row);

        LinearLayout track = new LinearLayout(host);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Ui.glassSoft(3));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(6));
        tp.topMargin = Ui.dp(14);
        View fill = new View(host);
        fill.setBackground(Ui.glassAccent(3));
        track.addView(fill, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.64f));
        View rest = new View(host);
        track.addView(rest, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.36f));
        card.addView(track, tp);

        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.bottomMargin = Ui.dp(6);
        box.addView(card, cp);
    }

    // ------------------------------------------------------------------ usage

    private void buildUsage() {
        detailHeader("使用与导入");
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
    }

    // ------------------------------------------------------------------ playback

    private void buildPlay() {
        detailHeader("播放");
        final String[] modeLabels = { "单曲循环", "列表循环", "随机播放" };
        optionGroup("播放模式", "随机模式一轮内不重复；上一曲/下一曲按私有历史行走", modeLabels,
                Pl.get().mode(), new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        Pl.get().setMode(index);
                        refresh();
                    }
                });
        final String[] focusLabels = { "独占", "不干预" };
        optionGroup("音频焦点", "独占时来电或被其他应用抢占会暂停，且不自动续播", focusLabels,
                Pl.get().focusEnabled() ? 0 : 1, new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        Pl.get().setFocusEnabled(index == 0);
                        host.toast(index == 0
                                ? "已改为：独占音频，被打断就暂停"
                                : "已改为：不干预，与其他声音同放");
                        refresh();
                    }
                });
        final String[] routeLabels = { "只在会外放时暂停", "从不暂停" };
        optionGroup("拔出耳机 / 断开蓝牙", "收到输出断开广播后，先确认声音是否落到扬声器", routeLabels,
                Pl.get().routeMode() == Pl.ROUTE_NEVER ? 1 : 0, new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        Pl.get().setRouteMode(index == 1 ? Pl.ROUTE_NEVER : Pl.ROUTE_SPEAKER);
                        refresh();
                    }
                });
        row("定时关闭", sleepText(), new Runnable() {
            @Override
            public void run() {
                host.showTab(0);
                host.toast("播放页右上角可设置定时关闭");
            }
        });
    }

    // ------------------------------------------------------------------ permissions

    private void buildPerms() {
        detailHeader("权限与后台");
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
    }

    // ------------------------------------------------------------------ data

    private void buildData() {
        detailHeader("数据与诊断");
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

        section("日志");
        final String[] levels = { "关闭", "基础", "所有" };
        optionGroup("日志级别", "基础写 basic.log，所有再加明细日志", levels, Logs.level(),
                new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        Logs.setLevel(index);
                        Logs.b("log level -> " + Logs.levelName());
                        refresh();
                    }
                });
        logRow("基础日志", Logs.basicFile());
        logRow("所有日志", Logs.verboseFile());
        logRow("崩溃记录", Logs.crashFile());
    }

    // ------------------------------------------------------------------ about

    private void buildAbout() {
        detailHeader("关于");
        LinearLayout brand = new LinearLayout(host);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setBackground(Ui.panel(26));
        Ui.pad(brand, 18, 18, 18, 18);
        TextView app = Ui.bold(host, "NetMusic+", 24, Ui.TEXT);
        brand.addView(app);
        TextView tagline = Ui.text(host, "本地音乐播放器 · 维护者 ChenXi2903", 13, Ui.ACCENT_LIGHT);
        tagline.setPadding(0, Ui.dp(6), 0, 0);
        brand.addView(tagline);
        TextView note = Ui.text(host, "哑光自绘界面 · 零第三方依赖 · 无 Gradle / 无网络构建",
                12.5f, Ui.DIM);
        note.setPadding(0, Ui.dp(8), 0, 0);
        note.setLineSpacing(Ui.dp(2), 1f);
        brand.addView(note);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.bottomMargin = Ui.dp(12);
        box.addView(brand, blp);

        row("版本", versionText(), null);
        row("检查更新", "看看有没有新版本", new Runnable() {
            @Override
            public void run() {
                checkUpdate();
            }
        });
        link("项目地址", Update.PROJECT_URL, Update.PROJECT_URL);

        int custom = 0;
        for (Playlist p : Lib.get(host).playlists()) {
            if (!p.isSystem()) custom++;
        }
        row("歌单上限", custom + " / " + Paths.MAX_PLAYLISTS + " 个自定义歌单", null);
        row("设计说明", "界面全部自绘，无第三方库", null);
    }

    // ------------------------------------------------------------------ widgets

    private TextView sectionNote(String text) {
        endGroup();
        TextView t = Ui.text(host, text, 12.5f, Ui.DIM);
        t.setLineSpacing(Ui.dp(2), 1f);
        return t;
    }

    private void section(String name) {
        endGroup();
        TextView t = Ui.bold(host, name, 13, Ui.ACCENT_LIGHT);
        t.setPadding(Ui.dp(4), Ui.dp(16), 0, Ui.dp(8));
        box.addView(t);
    }

    private void row(String name, String value, final Runnable action) {
        LinearLayout r = new LinearLayout(host);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(r, 16, 13, 14, 13);

        LinearLayout left = new LinearLayout(host);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.bold(host, name, 15, Ui.TEXT));
        if (value != null && value.length() > 0) {
            TextView v = Ui.text(host, value, 12.5f, Ui.DIM);
            v.setPadding(0, Ui.dp(4), 0, 0);
            left.addView(v);
        }
        r.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (action != null) {
            r.addView(Ui.bold(host, "›", 20, Ui.DIM));
            r.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    action.run();
                }
            });
            Ui.pressable(r, 0.98f);
        }
        addGrouped(r);
    }

    private void optionGroup(String title, String desc, String[] labels, int selected,
                             final Sheets.OnIndex cb) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        Ui.pad(card, 16, 14, 16, 14);

        card.addView(Ui.bold(host, title, 15, Ui.TEXT));
        if (desc != null && desc.length() > 0) {
            TextView d = Ui.text(host, desc, 12, Ui.DIM);
            d.setPadding(0, Ui.dp(4), 0, 0);
            card.addView(d);
        }
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(11);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean on = i == selected;
            TextView chip = Ui.bold(host, labels[i], 13, on ? Ui.ON_ACCENT : Ui.TEXT);
            chip.setGravity(Gravity.CENTER);
            Ui.pad(chip, 4, 10, 4, 10);
            chip.setBackground(Ui.chipBg(on, 13));
            chip.setSingleLine(true);
            Ui.pressable(chip, 0.95f);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (idx == selected) return;
                    cb.on(idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = i == 0 ? 0 : Ui.dp(7);
            row.addView(chip, lp);
        }
        card.addView(row, rlp);
        addGrouped(card);
    }

    private void link(String name, String value, final String url) {
        LinearLayout r = new LinearLayout(host);
        r.setOrientation(LinearLayout.VERTICAL);
        Ui.pad(r, 16, 13, 14, 13);

        r.addView(Ui.bold(host, name, 15, Ui.TEXT));
        TextView v = Ui.text(host, value, 12.5f, Ui.ACCENT_LIGHT);
        v.setPadding(0, Ui.dp(4), 0, 0);
        r.addView(v);
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openUrl(url);
            }
        });
        r.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View view) {
                try {
                    ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("项目地址", url));
                    host.toast("项目地址已复制");
                } catch (Throwable t) {
                    host.toast("复制失败");
                }
                return true;
            }
        });
        Ui.pressable(r, 0.98f);
        addGrouped(r);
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
                    host.toast("当前不是最新版，最新版为 Version " + latest);
                } else {
                    host.toast("已是最新版");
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

    private void logRow(String name, final File f) {
        LinearLayout r = new LinearLayout(host);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(r, 16, 13, 8, 13);

        LinearLayout left = new LinearLayout(host);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(Ui.bold(host, name, 15, Ui.TEXT));
        TextView v = Ui.text(host, fileInfo(f), 12.5f, Ui.DIM);
        v.setPadding(0, Ui.dp(4), 0, 0);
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
        addGrouped(r);
    }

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

    private String usageSummary() {
        return "操作说明 · 自定义扩展名 · 媒体库扫描";
    }

    private String playSummary() {
        return modeText() + " · " + (Pl.get().focusEnabled() ? "独占焦点" : "不干预焦点")
                + " · " + (Pl.get().routeMode() == Pl.ROUTE_NEVER ? "拔出从不暂停" : "拔出扬声器暂停");
    }

    private String permsSummary() {
        return (Perms.hasNotifications(host) ? "通知已开" : "通知未开")
                + " · " + (Perms.hasMedia(host) ? "媒体已授权" : "媒体未授权")
                + " · " + (Perms.hasAllFiles() ? "全文件已授权" : "全文件未授权")
                + " · " + (Perms.ignoringBattery(host) ? "电池已放行" : "电池未放行");
    }

    private String dataSummary() {
        return Storage.currentLocation() + " · 日志" + Logs.levelName();
    }
}
