package chenxi.netmusic.app;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.io.File;
import java.util.List;

/** Playback tab: vinyl, title, progress, transport controls. */
public class PlayPage extends LinearLayout implements Pl.Listener {

    private final Main host;
    private final VinylView vinyl;
    private final TextView chip;
    private final TextView title;
    private final TextView artist;
    private final ImageView heart;
    private final ImageView playPause;
    private final ImageView modeIcon;
    private final LiquidSeekBar seek;
    private final TextView posText;
    private final TextView restText;

    private boolean dragging;

    public PlayPage(Main host) {
        super(host);
        this.host = host;
        setOrientation(VERTICAL);
        Ui.pad(this, 16, 8, 16, 0);

        // ---- top row
        LinearLayout top = new LinearLayout(host);
        top.setOrientation(HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(46)));

        chip = Ui.bold(host, "未选择歌单", 15, Ui.TEXT);
        chip.setBackground(Ui.glassSoft(20));
        Ui.pad(chip, 18, 10, 18, 10);
        Ui.pressable(chip);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPlaylistChooser(v);
            }
        });
        top.addView(chip);

        View spacer = new View(host);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        ImageView timer = Ui.tapIcon(host, R.drawable.ic_clock, Ui.ICON_MD, Ui.DIM);
        timer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSleepDialog();
            }
        });
        top.addView(timer);
        addView(top);

        // ---- vinyl
        FrameLayout vinylHolder = new FrameLayout(host);
        LinearLayout.LayoutParams vhp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        vinylHolder.setLayoutParams(vhp);
        vinylHolder.setMinimumHeight(Ui.dp(230));
        LinearLayout.LayoutParams vhp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        vhp2.topMargin = Ui.dp(6);
        vhp2.bottomMargin = Ui.dp(8);
        vinylHolder.setLayoutParams(vhp2);
        vinyl = new VinylView(host);
        int side = Math.min(Ui.screenWidth() - Ui.dp(92), Ui.dp(330));
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(side, side, Gravity.CENTER);
        vinylHolder.addView(vinyl, vlp);
        addView(vinylHolder);

        // ---- title + heart
        LinearLayout titleRow = new LinearLayout(host);
        titleRow.setOrientation(HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER);
        titleRow.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(56)));

        title = Ui.bold(host, "还没有播放中的歌曲", 20, Ui.TEXT);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // Cap the width so a long title can never push the heart off the row (and out of reach).
        title.setMaxWidth(Math.max(Ui.dp(120), Ui.screenWidth() - Ui.dp(140)));
        titleRow.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        heart = Ui.tapIcon(host, R.drawable.ic_heart, Ui.ICON_SM, Ui.DIM);
        heart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleLike();
            }
        });
        heart.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                pickPlaylistToAdd();
                return true;
            }
        });
        titleRow.addView(heart);
        addView(titleRow);

        artist = Ui.text(host, "None", 15, Ui.DIM);
        artist.setGravity(Gravity.CENTER);
        artist.setSingleLine(true);
        addView(artist, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(24)));

        // ---- control deck: progress and transport share one panel instead of stacking cards
        LinearLayout deck = new LinearLayout(host);
        deck.setOrientation(LinearLayout.VERTICAL);
        deck.setBackground(Ui.panel(30));
        deck.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(10), Ui.dp(8));

        LinearLayout progressCard = new LinearLayout(host);
        progressCard.setOrientation(LinearLayout.VERTICAL);
        progressCard.setPadding(Ui.dp(8), Ui.dp(2), Ui.dp(8), Ui.dp(2));

        seek = new LiquidSeekBar(host);
        seek.setMax(1000);
        seek.setListener(new LiquidSeekBar.Listener() {
            @Override
            public void onProgress(int progress, boolean fromUser) {
                if (fromUser) updateTimeTexts(progress);
            }

            @Override
            public void onStart() {
                dragging = true;
            }

            @Override
            public void onStop() {
                dragging = false;
                long dur = Pl.get().duration();
                Pl.get().seek(dur * seek.getProgress() / 1000);
            }
        });
        progressCard.addView(seek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(34)));

        LinearLayout timeRow = new LinearLayout(host);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        posText = Ui.text(host, "0:00/0:00", 12, Ui.DIM);
        restText = Ui.text(host, "-0:00", 12, Ui.DIM);
        restText.setGravity(Gravity.END);
        timeRow.addView(posText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        timeRow.addView(restText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        progressCard.addView(timeRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(18)));
        deck.addView(progressCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- transport: [left cell 1fr][play 72dp][right cell 1fr], positions never drift
        LinearLayout controls = new LinearLayout(host);
        controls.setOrientation(HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(Ui.dp(6), Ui.dp(4), Ui.dp(6), Ui.dp(4));
        LinearLayout.LayoutParams ctp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(86));
        ctp.topMargin = Ui.dp(4);
        controls.setLayoutParams(ctp);

        LinearLayout left = new LinearLayout(host);
        left.setOrientation(HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        modeIcon = Ui.tapIcon(host, R.drawable.ic_repeat, Ui.ICON_LG, Ui.ACCENT_LIGHT);
        modeIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleMode();
            }
        });
        left.addView(modeIcon, tapBox(0));

        ImageView prev = Ui.tapIcon(host, R.drawable.ic_prev, Ui.ICON_XL, Ui.TEXT);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Pl.get().prev();
            }
        });
        left.addView(prev, tapBox(Ui.dp(6)));

        FrameLayout ppBox = new FrameLayout(host);
        playPause = Ui.icon(host, R.drawable.ic_play, Ui.PLAY, Ui.ON_ACCENT);
        ppBox.setBackground(Ui.glassAccent(36));
        ppBox.setClickable(true);
        Ui.pressable(ppBox, 0.9f);
        FrameLayout.LayoutParams pip = new FrameLayout.LayoutParams(
                Ui.dp(Ui.PLAY), Ui.dp(Ui.PLAY), Gravity.CENTER);
        ppBox.addView(playPause, pip);
        ppBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Pl.get().current() == null) startFirst();
                else Pl.get().toggle();
                syncPlayIcon();
            }
        });
        controls.addView(ppBox, new LinearLayout.LayoutParams(Ui.dp(72), Ui.dp(72)));

        LinearLayout right = new LinearLayout(host);
        right.setOrientation(HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        controls.addView(right, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        ImageView next = Ui.tapIcon(host, R.drawable.ic_next, Ui.ICON_XL, Ui.TEXT);
        next.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Pl.get().next();
            }
        });
        right.addView(next, tapBox(0));

        ImageView listIcon = Ui.tapIcon(host, R.drawable.ic_list, Ui.ICON_LG, Ui.DIM);
        listIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQueue(v);
            }
        });
        right.addView(listIcon, tapBox(Ui.dp(6)));

        deck.addView(controls);

        LinearLayout.LayoutParams deckLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        deckLp.topMargin = Ui.dp(4);
        addView(deck, deckLp);

        Pl.get().addListener(this);
        refresh();
    }

    /** Nothing playing yet: start the imported playlist, or say why we cannot. */
    private void startFirst() {
        Playlist imported = Lib.get(host).imported();
        if (imported != null && imported.count() > 0) {
            Pl.get().playFrom(imported, 0);
        } else {
            Ui.toast(host, "先去歌单里导入一些歌曲");
        }
    }

    private LinearLayout.LayoutParams spread() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
    }

    // ------------------------------------------------------------------ refresh

    public void refresh() {
        Pl pl = Pl.get();
        Song s = pl.current();
        // A switch that cannot take effect now is stored as pending; show it right away, otherwise
        // the chip keeps naming the old playlist even though the sheet already highlights the new one.
        String plName = pl.pendingPlaylistName();
        if (plName != null) {
            chip.setText(plName + "（下一首切）");
        } else {
            plName = pl.playlistName();
            chip.setText(plName == null ? "选择歌单" : plName);
        }
        if (s == null) {
            title.setText("还没有播放中的歌曲");
            artist.setText("点下面去歌单里挑一首");
            heart.setImageResource(R.drawable.ic_heart);
            heart.setColorFilter(Ui.DIM);
            heart.setVisibility(View.INVISIBLE);
            vinyl.setArt(null);
            vinyl.setSpinning(false);
            playPause.setTag(R.drawable.ic_play);
            playPause.setImageResource(R.drawable.ic_play);
            posText.setText("0:00/0:00");
            restText.setText("-0:00");
            seek.setProgress(0);
            updateModeIcon();
            return;
        }
        title.setText(s.displayTitle());
        artist.setText(s.displayArtist());
        loadArt(s);
        vinyl.setSpinning(pl.isPlaying());
        int wantIcon = pl.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play;
        playPause.setTag(wantIcon);
        playPause.setImageResource(wantIcon);
        boolean liked = Lib.get(host).isLiked(s);
        heart.setVisibility(View.VISIBLE);
        heart.setImageResource(liked ? R.drawable.ic_heart_fill : R.drawable.ic_heart);
        heart.setColorFilter(liked ? Ui.ACCENT : Ui.DIM);
        updateProgress();
        updateModeIcon();
    }

    /** Decodes the disc artwork off the main thread; a late result for another song is dropped. */
    private void loadArt(final Song want) {
        Art.loadAsync(want.file, 480, new Art.Callback() {
            @Override
            public void onArt(File audio, Bitmap bitmap) {
                Song now = Pl.get().current();
                if (now == null || audio == null || !audio.equals(want.file)) return;
                vinyl.setArt(bitmap);
            }
        });
    }

    private void updateModeIcon() {
        int m = Pl.get().mode();
        if (m == Pl.MODE_SINGLE) modeIcon.setImageResource(R.drawable.ic_repeat_one);
        else if (m == Pl.MODE_SHUFFLE) modeIcon.setImageResource(R.drawable.ic_shuffle);
        else modeIcon.setImageResource(R.drawable.ic_repeat);
        modeIcon.setColorFilter(Ui.ACCENT_LIGHT);
    }

    private void updateProgress() {
        Pl pl = Pl.get();
        long dur = pl.duration();
        long pos = pl.position();
        if (dur > 0) {
            int progress = (int) (1000L * pos / dur);
            if (!dragging) seek.setProgress(progress);
            updateTimeTexts(progress);
        }
    }

    private void updateTimeTexts(int progress) {
        long dur = Pl.get().duration();
        long pos = dur * progress / 1000L;
        posText.setText(Ui.time(pos) + "/" + Ui.time(dur));
        restText.setText("-" + Ui.time(Math.max(0, dur - pos)));
    }

    private void cycleMode() {
        int m = Pl.get().mode();
        int next = m == Pl.MODE_LIST ? Pl.MODE_SINGLE : (m == Pl.MODE_SINGLE ? Pl.MODE_SHUFFLE : Pl.MODE_LIST);
        Pl.get().setMode(next);
        updateModeIcon();
        String label = next == Pl.MODE_SINGLE ? "单曲循环" : (next == Pl.MODE_SHUFFLE ? "随机播放" : "列表循环");
        host.toast(label);
    }

    // ------------------------------------------------------------------ Pl.Listener

    @Override
    public void onSong(Song song) {
        refresh();
    }

    @Override
    public void onState() {
        refresh();
    }

    @Override
    public void onProgress() {
        updateProgress();
        syncPlayIcon();
    }

    /** Keeps the transport icon in sync with the real player state, not just with refresh(). */
    private void syncPlayIcon() {
        boolean playing = Pl.get().isPlaying();
        int want = playing ? R.drawable.ic_pause : R.drawable.ic_play;
        if (playPause.getTag() == null || !playPause.getTag().equals(want)) {
            playPause.setTag(want);
            playPause.setImageResource(want);
            vinyl.setSpinning(playing);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Main rebuilds the tab content by removing every view, which detaches this page and
        // drops the listener. Without re-registering here the progress ticker would keep running
        // inside Pl while this page never hears about it again.
        Pl.get().removeListener(this);
        Pl.get().addListener(this);
        refresh();
    }

    @Override
    protected void onDetachedFromWindow() {
        Pl.get().removeListener(this);
        super.onDetachedFromWindow();
    }

    // ------------------------------------------------------------------ popups

    /** Pick handler for the sheets; it runs before the panel closes, so it must not rely on it. */
    private interface OnPick {
        void onPick(int position);
    }

    /**
     * The one place that builds a list sheet, closes it after a pick, and leaves highlighting to
     * the adapter. Both panels used to hand-roll this: the queue panel never closed at all, and the
     * playlist panel walked up looking for a PopupWindow parent, which can never match a ViewParent.
     */
    private void showListViewSheet(View anchor, String title, android.widget.BaseAdapter adapter,
                                   final OnPick pick, boolean dropDown, int width, int height) {
        LinearLayout panel = Sheets.panel(host);
        TextView head = Ui.bold(host, title, 14, Ui.TEXT);
        Ui.pad(head, 18, 14, 18, 10);
        panel.addView(head);
        ListView lv = new ListView(host);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setPadding(Ui.dp(8), 0, Ui.dp(8), Ui.dp(8));
        lv.setClipToPadding(false);
        lv.setAdapter(adapter);
        panel.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final PopupWindow pw = new PopupWindow(panel, width, height, true);
        pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pw.setOutsideTouchable(true);
        pw.setElevation(Ui.dp(10));
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> a, View v, int position, long id) {
                try {
                    pick.onPick(position);
                } catch (RuntimeException e) {
                    // A failed pick must not leave the panel on screen, and it must not escape to
                    // the main thread either.
                    Logs.b("sheet pick failed: " + e);
                } finally {
                    pw.dismiss();
                }
            }
        });
        if (dropDown) pw.showAsDropDown(anchor, 0, Ui.dp(6));
        else pw.showAtLocation(anchor, Gravity.BOTTOM, 0, Ui.dp(96));
    }

    private void showPlaylistChooser(View anchor) {
        final List<Playlist> all = Lib.get(host).playlists();
        android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override
            public int getCount() { return all.size(); }

            @Override
            public Object getItem(int position) { return all.get(position); }

            @Override
            public long getItemId(int position) { return position; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) convertView;
                if (t == null) {
                    t = Ui.text(host, "", 14, Ui.TEXT);
                    Ui.pad(t, 16, 12, 16, 12);
                    t.setBackground(Ui.round(Ui.alpha(Ui.TEXT, 10), 14));
                }
                try {
                    if (position < 0 || position >= all.size()) return t;
                    Playlist p = all.get(position);
                    // Live read: after a switch that only set "pending", the stored key is stale.
                    String active = Pl.get().visiblePlaylistKey();
                    t.setText(p.name + "   ·  " + p.count() + " 首");
                    t.setTextColor(active != null && active.equals(p.key) ? Ui.ACCENT : Ui.TEXT);
                } catch (RuntimeException e) {
                    Logs.b("playlist row failed: " + e);
                    t.setTextColor(Ui.TEXT);
                }
                return t;
            }
        };
        int w = (int) (Ui.screenWidth() * 0.68f);
        int h = (int) (Ui.screenHeight() * 0.42f);
        showListViewSheet(anchor, "选择歌单", adapter, new OnPick() {
            @Override
            public void onPick(int position) {
                if (position < 0 || position >= all.size()) return;
                Pl.get().switchContext(all.get(position));
                refresh();
            }
        }, true, w, h);
    }

    private void showQueue(View anchor) {
        final List<Song> queue = Pl.get().queue();
        android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override
            public int getCount() { return queue.size(); }

            @Override
            public Object getItem(int position) { return queue.get(position); }

            @Override
            public long getItemId(int position) { return position; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) convertView;
                if (t == null) {
                    t = Ui.text(host, "", 14, Ui.TEXT);
                    Ui.pad(t, 16, 11, 16, 11);
                    t.setBackground(Ui.round(Ui.alpha(Ui.TEXT, 10), 14));
                }
                try {
                    if (position < 0 || position >= queue.size()) return t;
                    Song s = queue.get(position);
                    // Pl.sameSong tolerates a null rel; comparing fields by hand crashed on it.
                    t.setText((position + 1) + ".  " + s.displayTitle()
                            + "  ·  " + s.displayArtist());
                    t.setTextColor(Pl.sameSong(Pl.get().current(), s) ? Ui.ACCENT : Ui.TEXT);
                } catch (RuntimeException e) {
                    Logs.b("queue row failed: " + e);
                    t.setTextColor(Ui.TEXT);
                }
                return t;
            }
        };
        showListViewSheet(anchor, "播放列表 · " + queue.size() + " 首",
                adapter, new OnPick() {
            @Override
            public void onPick(int position) {
                // Index into the queue the panel shows, not into whatever playlist sits behind it.
                Pl.get().playAt(position);
                refresh();
            }
        }, false, Ui.screenWidth(), (int) (Ui.screenHeight() * 0.55f));
    }

    // ------------------------------------------------------------------ like / add

    private void toggleLike() {
        Song s = Pl.get().current();
        Logs.b("heart tap: song=" + (s == null ? "null" : s.file.getName()));
        if (s == null) {
            host.toast("先播放一首歌再红心");
            return;
        }
        Lib lib = Lib.get(host);
        String err;
        boolean wasLiked = lib.isLiked(s);
        if (wasLiked) err = lib.unlike(s);
        else err = lib.like(s);
        Logs.b("heart " + (wasLiked ? "unlike" : "like") + " -> " + (err == null ? "ok" : err));
        if (err != null) host.toast(err);
        refresh();
        host.refreshAll();
    }

    private void pickPlaylistToAdd() {
        final Song s = Pl.get().current();
        if (s == null) return;
        final List<Playlist> all = Lib.get(host).playlists();
        String[] names = new String[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = all.get(i).name;
        Sheets.choice(host, "加入歌单", names, new Sheets.OnIndex() {
            @Override
            public void on(int index) {
                Playlist p = all.get(index);
                String err = Lib.get(host).addSongTo(p, s);
                host.toast(err == null ? "已加入「" + p.name + "」" : err);
                refresh();
                host.refreshAll();
            }
        });
    }

    /** Fixed square box for a tapIcon. Passing WRAP_CONTENT when adding would override the box
     *  and shrink the icon to its drawable size, which is what made prev look smaller than next. */
    private LinearLayout.LayoutParams tapBox(int leftMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(Ui.TAP), Ui.dp(Ui.TAP));
        lp.leftMargin = leftMarginPx;
        return lp;
    }

    // ------------------------------------------------------------------ sleep timer

    private void showSleepDialog() {
        final Context c = host;
        final Dialog[] holder = new Dialog[1];
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(Ui.bold(c, "定时关闭", 17, Ui.ACCENT_LIGHT));
        TextView hint = Ui.text(c, "到点停止播放；也可以顺便回到桌面，播放逻辑留在后台。", 12.5f, Ui.DIM);
        hint.setLineSpacing(Ui.dp(2), 1f);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.topMargin = Ui.dp(8);
        box.addView(hint, hp);

        // Two equal rows: seven chips in one row overflow on any width.
        final int[][] presetRows = { { 1, 2, 5, 10 }, { 15, 30, 60 } };
        final int[] minutes = { 1, 2, 5, 10, 15, 30, 60 };
        final int[] picked = { 0 };
        final TextView[] chips = new TextView[minutes.length];

        for (int r = 0; r < presetRows.length; r++) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, r == 0 ? Ui.dp(14) : Ui.dp(8), 0, 0);
            for (int i = 0; i < presetRows[r].length; i++) {
                final int m = presetRows[r][i];
                final TextView t = Ui.bold(c, m + " 分", 14, Ui.TEXT);
                t.setGravity(Gravity.CENTER);
                Ui.pad(t, 2, 10, 2, 10);
                t.setBackground(Ui.chipBg(false, 14));
                Ui.pressable(t, 0.94f);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        picked[0] = m;
                        paintChips(chips, minutes, picked[0]);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.rightMargin = i == presetRows[r].length - 1 ? 0 : Ui.dp(7);
                row.addView(t, lp);
                for (int k = 0; k < minutes.length; k++) if (minutes[k] == m) chips[k] = t;
            }
            box.addView(row);
        }

        final boolean[] flags = { false, false, false };
        final String[] toggleLabels = {
                "仅播放完当前歌曲后停止",
                "时间结束后，播放完当前歌曲再停止",
                "停止后直接退出本应用"
        };
        final TextView[] marks = new TextView[3];
        for (int i = 0; i < toggleLabels.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.round(Ui.alpha(Ui.TEXT, 8), 16));
            Ui.pad(row, 14, 11, 14, 11);
            Ui.pressable(row, 0.98f);
            TextView label = Ui.text(c, toggleLabels[i], 14, Ui.TEXT);
            row.addView(label, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            final TextView mark = Ui.bold(c, "", 13, Ui.ON_ACCENT);
            mark.setGravity(Gravity.CENTER);
            mark.setBackground(Ui.glassOutline(10));
            row.addView(mark, new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22)));
            marks[i] = mark;
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    flags[idx] = !flags[idx];
                    if (flags[idx]) {
                        if (idx == 0) flags[1] = false;
                        if (idx == 1) flags[0] = false;
                    }
                    for (int k = 0; k < marks.length; k++) paintToggle(marks[k], flags[k]);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(8);
            box.addView(row, lp);
        }

        long left = Pl.get().sleepRemaining();
        String state = null;
        if (left > 0) state = "当前还剩 " + Ui.time(left);
        else if (Pl.get().isSleepAfterTrack()) state = "当前：播完这首就停";
        if (state != null) {
            TextView cur = Ui.text(c, state, 12.5f, Ui.ACCENT_LIGHT);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = Ui.dp(12);
            box.addView(cur, sp);
        }

        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        if (Pl.get().hasSleepTimer()) {
            TextView cancelTimer = Ui.pill(c, "取消定时", false);
            cancelTimer.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Pl.get().clearSleepTimer();
                    holder[0].dismiss();
                    host.toast("已取消定时");
                    refresh();
                }
            });
            actions.addView(cancelTimer);
        }
        View space = new View(c);
        actions.addView(space, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView close = Ui.pill(c, "关闭", false);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                holder[0].dismiss();
            }
        });
        TextView start = Ui.pill(c, "开始计时", true);
        start.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (flags[0]) {
                    Pl.get().setSleepAfterTrack(true, flags[2]);
                } else if (picked[0] > 0) {
                    Pl.get().setSleepMinutes(picked[0], flags[1], flags[2]);
                } else {
                    host.toast("先选一个时长");
                    return;
                }
                holder[0].dismiss();
                host.toast("已设定时关闭");
                refresh();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(8);
        actions.addView(close, clp);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stp.leftMargin = Ui.dp(8);
        actions.addView(start, stp);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Ui.dp(18);
        box.addView(actions, ap);

        holder[0] = Sheets.show(c, box, true);
    }

    private void paintToggle(TextView mark, boolean on) {
        mark.setText(on ? "✓" : "");
        mark.setTextColor(Ui.ON_ACCENT);
        mark.setBackground(on ? Ui.glassAccent(11) : Ui.glassOutline(11));
    }

    /** Repaints every chip so exactly one of them looks selected. */
    private void paintChips(TextView[] chips, int[] minutes, int selected) {
        for (int i = 0; i < chips.length; i++) {
            TextView t = chips[i];
            if (t == null) continue;
            boolean on = minutes[i] == selected;
            t.setBackground(Ui.chipBg(on, 14));
            t.setTextColor(on ? Ui.ON_ACCENT : Ui.TEXT);
        }
    }
}
