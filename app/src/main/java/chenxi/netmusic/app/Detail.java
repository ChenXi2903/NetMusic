package chenxi.netmusic.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** One playlist: header, song rows, cluster separators, per-song menu. */
public class Detail extends Activity {

    private static final int REQ_FILES = 8001;
    private static final int REQ_COVER = 8002;

    private Playlist playlist;
    private Lib lib;
    private int themeGen;
    private ListView list;
    private TextView title;
    private TextView footer;
    private TextView selectAll;
    private LinearLayout footerBar;
    private final List<Row> rows = new ArrayList<>();
    private Adapter adapter;
    private Row pendingCover;
    private String pendingFocus;
    private boolean managing;
    private final List<Song> selected = new ArrayList<>();

    /** Fired on the UI thread whenever a song is added elsewhere (import while this page is open). */
    private final Runnable liveWatcher = new Runnable() {
        @Override
        public void run() {
            if (playlist == null) return;
            Playlist fresh = lib.byKey(playlist.key);
            if (fresh == null) return;
            playlist = fresh;
            rebuild();
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        themeGen = Theme.generation;
        lib = Lib.get(this);
        String key = getIntent().getStringExtra("key");
        pendingFocus = getIntent().getStringExtra("rel");
        playlist = lib.byKey(key);
        lib.addWatcher(liveWatcher);
        if (playlist == null) {
            finish();
            return;
        }
        Nav.push(this, Nav.KIND_DETAIL, -1);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.backdrop(this));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        bar.setMinimumHeight(Ui.dp(58));

        ImageView back = Ui.tapIcon(this, R.drawable.ic_back, Ui.ICON_MD, Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Nav.back(Detail.this);
            }
        });
        bar.addView(back);

        title = Ui.bold(this, playlist.name, 19, Ui.TEXT);
        title.setGravity(Gravity.CENTER);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18.5f);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView manage = Ui.tapIcon(this, R.drawable.ic_edit, Ui.ICON_MD, Ui.DIM);
        manage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                managing = !managing;
                selected.clear();
                rebuild();
            }
        });
        bar.addView(manage);

        ImageView add = Ui.tapIcon(this, R.drawable.ic_plus, Ui.ICON_MD, Ui.ACCENT_LIGHT);
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFiles();
            }
        });
        bar.addView(add);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.leftMargin = Ui.dp(12);
        barLp.rightMargin = Ui.dp(12);
        barLp.topMargin = Ui.dp(10);
        root.addView(bar, barLp);

        list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.hairline()));
        list.setDividerHeight(Math.max(1, Ui.dp(1)));
        list.setBackground(Ui.panel(26));
        list.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(8), Ui.dp(6));
        list.setClipToPadding(true);
        list.setVerticalScrollBarEnabled(false);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Row r = rows.get(pos);
                if (r.song == null) return;
                if (managing) {
                    if (selected.contains(r.song)) selected.remove(r.song);
                    else selected.add(r.song);
                    rebuild();
                    return;
                }
                List<Song> flat = playlist.ordered();
                int idx = flat.indexOf(r.song);
                if (idx < 0) return;
                Pl.get().playFrom(playlist, idx);
                openPlayer();
            }
        });
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.leftMargin = Ui.dp(12);
        listLp.rightMargin = Ui.dp(12);
        listLp.topMargin = Ui.dp(4);
        listLp.bottomMargin = Ui.dp(4);
        root.addView(list, listLp);
        enableDrag();

        footerBar = new LinearLayout(this);
        footerBar.setOrientation(LinearLayout.HORIZONTAL);
        footerBar.setBackground(Ui.glassStrong(24));
        footerBar.setPadding(Ui.dp(8), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        footerBar.setVisibility(View.GONE);

        selectAll = Ui.pill(this, "全选", false);
        selectAll.setGravity(Gravity.CENTER);
        selectAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSelectAll();
            }
        });
        footerBar.addView(selectAll, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        footer = Ui.pill(this, "删除所选", true);
        footer.setGravity(Gravity.CENTER);
        footer.setBackground(Ui.glassDanger(18));
        footer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                deleteSelected();
            }
        });
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        delLp.leftMargin = Ui.dp(10);
        footerBar.addView(footer, delLp);

        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fp.leftMargin = Ui.dp(14);
        fp.rightMargin = Ui.dp(14);
        fp.bottomMargin = Ui.dp(12);
        fp.topMargin = Ui.dp(6);
        root.addView(footerBar, fp);

        setContentView(root);
        rebuild();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (themeGen != Theme.generation) {
            themeGen = Theme.generation;
            recreate();
            return;
        }
        playlist = lib.byKey(playlist.key);
        rebuild();
    }

    private void rebuild() {
        // Replacing the adapter resets the ListView to the top, which made every tap / menu action
        // jump the list back to the first row. Keep one adapter and restore the exact scroll.
        int keepFirst = list.getFirstVisiblePosition();
        View keepTop = list.getChildAt(0);
        int keepOffset = keepTop == null ? 0 : keepTop.getTop();

        rows.clear();
        List<Song> loose = playlist.songs;
        if (!loose.isEmpty()) {
            rows.add(Row.header("单曲 · " + loose.size() + " 首"));
            for (Song s : loose) rows.add(Row.song(s));
        }
        for (Cluster c : playlist.clusters) {
            if (c.songs.isEmpty()) continue;
            rows.add(Row.header(c.name + " · " + c.songs.size() + " 首"));
            for (Song s : c.songs) rows.add(Row.song(s));
        }
        if (adapter == null) {
            adapter = new Adapter();
            list.setAdapter(adapter);
        } else {
            adapter.notifyDataSetChanged();
            list.setSelectionFromTop(keepFirst, keepOffset);
        }
        if (pendingFocus != null) {
            String rel = pendingFocus;
            pendingFocus = null;
            for (int i = 0; i < rows.size(); i++) {
                Row fr = rows.get(i);
                if (fr.song != null && rel.equals(fr.song.rel)) {
                    final int idx = i;
                    list.post(new Runnable() {
                        @Override
                        public void run() {
                            list.setSelection(idx);
                        }
                    });
                    break;
                }
            }
        }
        if (playlist.songs.isEmpty() && playlist.clusters.isEmpty()) {
            title.setText(playlist.name + "（空）");
        }
        if (footerBar != null) {
            footerBar.setVisibility(managing ? View.VISIBLE : View.GONE);
        }
        if (footer != null) {
            if (managing && !selected.isEmpty()) {
                footer.setVisibility(View.VISIBLE);
                footer.setText("删除所选（" + selected.size() + "）");
            } else {
                footer.setVisibility(View.GONE);
            }
        }
        if (selectAll != null) {
            int total = selectableCount();
            boolean all = total > 0 && selected.size() >= total;
            selectAll.setText(all ? "取消全选" : "全选");
            selectAll.setTextColor(all ? Ui.ACCENT : Ui.TEXT);
        }
    }

    /** Songs that the current page may select (every song row, clusters included). */
    private int selectableCount() {
        int n = 0;
        for (Row r : rows) if (r.song != null) n++;
        return n;
    }

    /**
     * Select-all toggle. When everything is already selected it clears the selection, so the
     * button doubles as "取消全选"; a partly selected list selects the rest, which keeps the
     * expected toggle feel without a third visual state.
     */
    private void toggleSelectAll() {
        int total = selectableCount();
        if (total > 0 && selected.size() >= total) {
            selected.clear();
        } else {
            selected.clear();
            for (Row r : rows) {
                if (r.song != null && !selected.contains(r.song)) selected.add(r.song);
            }
        }
        rebuild();
    }

    /**
     * Tapping a row both starts playback and opens the player as a new layer on top, so back
     * returns to this playlist page (with its state intact) before unwinding further.
     */
    private void openPlayer() {
        Intent i = new Intent(this, Main.class);
        i.putExtra("tab", Main.TAB_PLAY);
        startActivity(i);
    }

    // ------------------------------------------------------------------ drag sort

    private boolean dragging;
    private Song dragSong;
    private View dragOverlay;

    /**
     * Long-press starts a drag: an overlay copy follows the finger and the song is re-inserted at
     * whatever position it currently hovers, inside its own section only (a song never jumps out of
     * its cluster this way; the menu still offers that move).
     */
    private void enableDrag() {
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int pos, long id) {
                if (managing || pos < 0 || pos >= rows.size()) return false;
                Row r = rows.get(pos);
                if (r.song == null) return false;
                startDrag(r.song);
                return true;
            }
        });
        list.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                if (!dragging) return false;
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) {
                    updateDrag(e.getRawY());
                } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                        || e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
                    endDrag();
                }
                return true;
            }
        });
    }

    private void startDrag(Song s) {
        dragSong = s;
        dragging = true;
        dragOverlay = Ui.text(this, s.displayTitle(), 16, Ui.TEXT);
        dragOverlay.setBackground(Ui.glassStrong(18));
        dragOverlay.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        dragOverlay.setAlpha(0.95f);
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        int width = Math.max(Ui.dp(160), list.getWidth() - Ui.dp(40));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, Ui.dp(52));
        lp.leftMargin = Ui.dp(20);
        decor.addView(dragOverlay, lp);
        dragOverlay.setY(list.getTop() + Ui.dp(60));
        Ui.toast(this, "拖动到目标位置松手");
    }

    /** Moves the dragged song while the finger is over another row of the same section. */
    private void updateDrag(float rawY) {
        if (dragOverlay == null) return;
        dragOverlay.setY(rawY - Ui.dp(26));
        int[] loc = new int[2];
        list.getLocationOnScreen(loc);
        int y = (int) (rawY - loc[1]);
        int pos = list.pointToPosition(list.getWidth() / 2, y);
        if (pos < 0 || pos >= rows.size()) return;
        Row target = rows.get(pos);
        if (target.song == null || target.song == dragSong) return;
        List<Song> container = containerOf(dragSong);
        if (container == null || container != containerOf(target.song)) return;
        int from = container.indexOf(dragSong);
        int to = container.indexOf(target.song);
        if (from < 0 || to < 0 || from == to) return;
        container.remove(from);
        container.add(to, dragSong);
        rebuild();
    }

    private void endDrag() {
        if (dragOverlay != null) {
            ViewGroup decor = (ViewGroup) getWindow().getDecorView();
            decor.removeView(dragOverlay);
            dragOverlay = null;
        }
        if (dragSong != null) {
            List<String> order = new ArrayList<>();
            for (Song x : playlist.ordered()) order.add(x.entry == null ? x.rel : x.entry);
            lib.setSongOrder(playlist.key, order);
            playlist = lib.byKey(playlist.key);
        }
        dragging = false;
        dragSong = null;
        rebuild();
    }

    /** The list the song physically sits in: the loose songs, or one cluster. */
    private List<Song> containerOf(Song s) {
        if (s == null) return null;
        if (playlist.songs.contains(s)) return playlist.songs;
        for (Cluster c : playlist.clusters) {
            if (c.songs.contains(s)) return c.songs;
        }
        return null;
    }

    private void pickFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_FILES);
        } catch (Exception e) {
            Ui.toast(this, "系统不支持文件选择");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_FILES) {
            final List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    uris.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            ImportFlow.importUris(this, playlist.dir, uris, new Runnable() {
                @Override
                public void run() {
                    if (playlist != null) playlist = lib.byKey(playlist.key);
                    if (playlist != null) rebuild();
                }
            });
        } else if (req == REQ_COVER && pendingCover != null) {
            final Row row = pendingCover;
            final Uri uri = data.getData();
            if (uri == null) return;
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                Bitmap bmp = BitmapFactory.decodeStream(in);
                if (in != null) in.close();
                if (bmp == null) {
                    Ui.toast(this, "图片读取失败");
                    return;
                }
                Song target = row.song;
                Art.Encoded enc = Art.encode(bmp, 1000);
                boolean stored = false;
                if (enc != null) {
                    String ext = Paths.extOf(target.file.getName());
                    if ("mp3".equals(ext)) {
                        stored = Tags.writeFull(target.file, target.title, target.artist,
                                enc.data, enc.mime);
                    } else if ("flac".equals(ext)) {
                        stored = FlacArt.put(target.file, enc.data, enc.mime);
                    }
                }
                if (stored) {
                    Art.invalidate(target.file);
                    Ui.toast(this, "封面已写入文件");
                    rebuild();
                } else {
                    Ui.toast(this, "该格式暂不支持内嵌封面");
                }
            } catch (Exception e) {
                Ui.toast(this, "图片读取失败");
            }
        }
    }

    private void songMenu(final Song s, View anchor) {
        final String[] items = { "重命名", "修改作者", "更换封面", "分享", "上移", "下移",
                "添加到下一曲", "移入其他歌单", "删除" };
        Sheets.menu(this, anchor, items, new Sheets.OnIndex() {
            @Override
            public void on(int index) {
                switch (index) {
                    case 0:
                        renameSong(s);
                        break;
                    case 1:
                        editArtist(s);
                        break;
                    case 2:
                        pendingCover = new Row(s, Row.TYPE_SONG, s.cluster);
                        pickCover();
                        break;
                    case 3:
                        Share.song(Detail.this, s);
                        break;
                    case 4:
                        moveSong(s, -1);
                        break;
                    case 5:
                        moveSong(s, 1);
                        break;
                    case 6:
                        Pl.get().queueNext(s);
                        Ui.toast(Detail.this, "已加入下一曲");
                        break;
                    case 7:
                        moveToPlaylist(s);
                        break;
                    case 8:
                        deleteSongConfirmed(s);
                        break;
                    default:
                        break;
                }
            }
        });
    }

    /** Deletes one song, spelling out what will actually disappear. */
    private void deleteSongConfirmed(final Song s) {
        String name = "「" + s.displayTitle() + "」";
        String msg;
        String title;
        if (s.link != null) {
            title = "从歌单移除";
            msg = "只从本歌单移除" + name + "，音频文件仍保留在「已导入歌曲」。";
        } else if (playlist != null && playlist.isImported()) {
            title = "删除歌曲";
            msg = "这会删除音频文件本身" + name + "，并从所有歌单里一并移除。删除后无法恢复。";
        } else {
            title = "删除歌曲";
            msg = "这会删除音频文件" + name + "，并从所有歌单里一并移除。删除后无法恢复。";
        }
        Sheets.confirm(this, title, msg, new Runnable() {
            @Override
            public void run() {
                String err = lib.deleteSong(playlist, s);
                if (err != null) {
                    Ui.toast(Detail.this, err);
                    return;
                }
                playlist = lib.byKey(playlist.key);
                rebuild();
            }
        });
    }

    private void pickCover() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_COVER);
        } catch (Exception e) {
            Ui.toast(this, "系统不支持图片选择");
        }
    }

    private void renameSong(final Song s) {
        Sheets.prompt(this, "歌曲名称", s.displayTitle(), false, new Sheets.OnText() {
            @Override
            public void on(String text) {
                final String err = lib.renameSong(s, text);
                if (err != null) {
                    Ui.toast(Detail.this, err);
                    return;
                }
                // The audio file moved: fix up every pointer, then re-read the tags so the
                // snapshots written into the .nmink files carry the new name too.
                boolean wrote = Tags.write(s.file, Paths.sanitizeFileName(text), s.artist);
                if (wrote) {
                    // Keep the in-memory copy in step, otherwise the next scan would read the old
                    // tag back and the row would still show the previous name.
                    s.title = Paths.sanitizeFileName(text);
                } else {
                    Ui.toast(Detail.this, "文件名已改，但这个格式不支持写入标签");
                }
                lib.syncLinks(s);
                lib.scanAsync(new Runnable() {
                    @Override
                    public void run() {
                        playlist = lib.byKey(playlist.key);
                        rebuild();
                    }
                });
            }
        });
    }

    private void editArtist(final Song s) {
        Sheets.prompt(this, "作者名称", s.artist == null ? "" : s.artist, false, new Sheets.OnText() {
            @Override
            public void on(String text) {
                String artist = text == null ? "" : text.trim();
                if (Tags.write(s.file, s.title, artist)) {
                        s.artist = artist;
                        lib.syncLinks(s);
                        lib.scanAsync(new Runnable() {
                        @Override
                        public void run() {
                            playlist = lib.byKey(playlist.key);
                            rebuild();
                            Ui.toast(Detail.this, "已写入文件标签");
                        }
                    });
                } else {
                    Ui.toast(Detail.this, "该格式暂不支持写入标签");
                }
            }
        });
    }

    private void moveSong(Song s, int delta) {
        List<Song> loose = playlist.songs;
        int i = loose.indexOf(s);
        int j = i + delta;
        if (i < 0 || j < 0 || j >= loose.size()) {
            Ui.toast(this, "已到边界");
            return;
        }
        // The order list covers every entry of the playlist (loose songs and clusters), so swapping
        // by entry keeps cluster placement intact while moving a loose song.
        List<String> order = new ArrayList<>();
        for (Song x : playlist.ordered()) order.add(x.entry == null ? x.rel : x.entry);
        String a = loose.get(i).entry == null ? loose.get(i).rel : loose.get(i).entry;
        String b = loose.get(j).entry == null ? loose.get(j).rel : loose.get(j).entry;
        int ia = order.indexOf(a);
        int ib = order.indexOf(b);
        if (ia >= 0 && ib >= 0) {
            order.set(ia, b);
            order.set(ib, a);
        }
        lib.setSongOrder(playlist.key, order);
        playlist = lib.byKey(playlist.key);
        rebuild();
    }

    private void moveToPlaylist(final Song s) {
        List<Playlist> all = lib.playlists();
        final List<Playlist> choices = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Playlist p : all) {
            if (p.isImported() || p.key.equals(playlist.key)) continue;
            choices.add(p);
            names.add(p.name);
        }
        if (choices.isEmpty()) {
            Ui.toast(this, "没有其他可选歌单");
            return;
        }
        Sheets.choice(this, "移入歌单", names.toArray(new String[0]), new Sheets.OnIndex() {
            @Override
            public void on(int index) {
                final Playlist p = choices.get(index);
                Ui.toast(Detail.this, "正在移入 " + p.name + "…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final String err = lib.addSongTo(p, s);
                        // "Move" means the entry leaves this playlist. Imported songs cannot be
                        // removed from the library, so only a pointer gets dropped here.
                        if (err == null && !playlist.isImported() && s.link != null) {
                            lib.deleteSong(playlist, s);
                        }
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (err != null) {
                                    Ui.toast(Detail.this, err);
                                } else {
                                    playlist = lib.byKey(playlist.key);
                                    rebuild();
                                    Ui.toast(Detail.this, "已移入 " + p.name);
                                }
                            }
                        });
                    }
                }, "move-song").start();
            }
        });
    }

    private void deleteSelected() {
        final List<Song> copy = new ArrayList<>(selected);
        boolean anyAudio = false;
        for (Song s : copy) {
            if (s.link == null) {
                anyAudio = true;
                break;
            }
        }
        String msg = anyAudio
                ? "确定删除所选的 " + copy.size() + " 首歌吗？其中含音频文件本身的条目会从所有歌单一并移除，无法恢复。"
                : "确定把所选的 " + copy.size() + " 首从本歌单移除吗？音频文件会保留在「已导入歌曲」。";
        Sheets.confirm(this, "删除歌曲", msg, new Runnable() {
            @Override
            public void run() {
                int fail = 0;
                for (Song s : copy) {
                    if (lib.deleteSong(playlist, s) != null) fail++;
                }
                selected.clear();
                managing = false;
                playlist = lib.byKey(playlist.key);
                rebuild();
                if (fail > 0) Ui.toast(Detail.this, fail + " 首未能删除");
            }
        });
    }

    private static final class Row {
        static final int TYPE_HEADER = 0;
        static final int TYPE_SONG = 1;

        final Song song;
        final int type;
        final String label;

        Row(Song song, int type, String label) {
            this.song = song;
            this.type = type;
            this.label = label;
        }

        static Row header(String label) {
            return new Row(null, TYPE_HEADER, label);
        }

        static Row song(Song s) {
            return new Row(s, TYPE_SONG, s.displayTitle());
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            Row r = rows.get(position);
            if (r.type == Row.TYPE_HEADER) {
                TextView t = Ui.bold(Detail.this, r.label, 12.5f, Ui.ACCENT_LIGHT);
                t.setPadding(Ui.dp(10), Ui.dp(14), Ui.dp(10), Ui.dp(4));
                return t;
            }
            LinearLayout row = new LinearLayout(Detail.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(10), Ui.dp(10), Ui.dp(6), Ui.dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            row.setLayoutParams(lp);

            final Song s = r.song;
            ImageView cover = new ImageView(Detail.this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(Ui.glassSoft(16));
            Art.loadInto(cover, s.file, 160, R.drawable.ic_music);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(54), Ui.dp(54));
            cp.rightMargin = Ui.dp(12);
            row.addView(cover, cp);

            LinearLayout mid = new LinearLayout(Detail.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            TextView name = Ui.bold(Detail.this, s.displayTitle(), 16.5f, Ui.TEXT);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = Ui.text(Detail.this, s.displayArtist() + " · " + s.durationText(), 12.5f, Ui.DIM);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            mid.addView(name);
            mid.addView(sub);
            row.addView(mid, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (managing) {
                boolean on = selected.contains(s);
                FrameLayout mark = new FrameLayout(Detail.this);
                mark.setBackground(on ? Ui.glassAccent(12) : Ui.glassOutline(12));
                if (on) {
                    ImageView tick = Ui.icon(Detail.this, R.drawable.ic_check, 15, Ui.ON_ACCENT);
                    mark.addView(tick, new FrameLayout.LayoutParams(
                            Ui.dp(15), Ui.dp(15), Gravity.CENTER));
                }
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24));
                mp.rightMargin = Ui.dp(6);
                row.addView(mark, mp);
            } else {
                ImageView more = Ui.tapIcon(Detail.this, R.drawable.ic_more, Ui.ICON_SM, Ui.DIM);
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40));
                more.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        songMenu(s, v);
                    }
                });
                row.addView(more, mp);
            }

            cover.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Sheets.confirm(Detail.this, "更换歌曲封面",
                            "是否更换歌曲「" + s.displayTitle() + "」的封面图片？",
                            new Runnable() {
                                @Override
                                public void run() {
                                    pendingCover = new Row(s, Row.TYPE_SONG, null);
                                    pickCover();
                                }
                            });
                }
            });
            return row;
        }
    }

    @Override
    public void onBackPressed() {
        Nav.back(this);
    }

    @Override
    protected void onDestroy() {
        Nav.removeOwner(this);
        lib.removeWatcher(liveWatcher);
        super.onDestroy();
    }
}
