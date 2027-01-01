package chenxi.netmusic.app;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Playlist tab: search entry, manage mode, cover list. */
public class ListPage extends LinearLayout {

    private final Main host;
    private final ListView list;
    private final TextView empty;
    private final ImageView manageBtn;
    private final LinearLayout deleteBar;
    private final TextView deleteLabel;
    private TextView allBtn;

    private final List<Playlist> rows = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private boolean managing;
    private PlaylistAdapter adapter;

    private boolean dragging;
    private Playlist dragPlaylist;
    private View dragOverlay;

    public ListPage(Main host) {
        super(host);
        this.host = host;
        setOrientation(VERTICAL);

        // header
        LinearLayout header = new LinearLayout(host);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        header.setMinimumHeight(Ui.dp(58));

        ImageView search = Ui.tapIcon(host, R.drawable.ic_search, Ui.ICON_MD, Ui.TEXT);
        search.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.openSearch();
            }
        });
        header.addView(search);

        TextView title = Ui.bold(host, "我的歌单", 24, Ui.TEXT);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        manageBtn = Ui.tapIcon(host, R.drawable.ic_edit, Ui.ICON_MD, Ui.DIM);
        manageBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleManage();
            }
        });
        header.addView(manageBtn);

        ImageView plus = Ui.tapIcon(host, R.drawable.ic_plus, Ui.ICON_MD, Ui.ACCENT_LIGHT);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAddMenu(v);
            }
        });
        header.addView(plus);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.leftMargin = Ui.dp(12);
        hlp.rightMargin = Ui.dp(12);
        hlp.topMargin = Ui.dp(10);
        addView(header, hlp);

        // list: one shared panel, rows drawn straight on it with hairline separators
        FrameLayout body = new FrameLayout(host);
        list = new ListView(host);
        list.setDivider(new ColorDrawable(Ui.hairline()));
        list.setDividerHeight(Math.max(1, Ui.dp(1)));
        list.setBackground(Ui.panel(26));
        list.setPadding(Ui.dp(8), Ui.dp(6), Ui.dp(8), Ui.dp(6));
        list.setClipToPadding(true);
        list.setVerticalScrollBarEnabled(false);
        adapter = new PlaylistAdapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> a, View v, int position, long id) {
                Playlist p = rows.get(position);
                if (managing) {
                    if (p.isSystem()) {
                        host.toast("默认歌单不可删除");
                        return;
                    }
                    if (selected.contains(p.key)) selected.remove(p.key);
                    else selected.add(p.key);
                    adapter.notifyDataSetChanged();
                    updateDeleteBar();
                } else {
                    host.openDetail(p, null);
                }
            }
        });
        enableDrag();
        FrameLayout.LayoutParams listLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        listLp.leftMargin = Ui.dp(12);
        listLp.rightMargin = Ui.dp(12);
        listLp.topMargin = Ui.dp(4);
        listLp.bottomMargin = Ui.dp(10);
        body.addView(list, listLp);

        empty = Ui.text(host, "还没有歌单，点右上角 + 添加", 13.5f, Ui.DIM);
        empty.setGravity(Gravity.CENTER);
        body.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // manage delete bar
        deleteBar = new LinearLayout(host);
        deleteBar.setOrientation(HORIZONTAL);
        deleteBar.setGravity(Gravity.CENTER_VERTICAL);
        deleteBar.setBackground(Ui.glassStrong(22));
        deleteBar.setPadding(Ui.dp(12), Ui.dp(10), Ui.dp(12), Ui.dp(10));
        deleteBar.setVisibility(GONE);

        allBtn = Ui.pill(host, "全选", false);
        allBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSelectAll();
            }
        });
        deleteBar.addView(allBtn);

        TextView del = Ui.pill(host, "删除所选", true);
        del.setBackground(Ui.glassDanger(18));
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDelete();
            }
        });
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        delLp.leftMargin = Ui.dp(10);
        deleteBar.addView(del, delLp);
        deleteLabel = Ui.text(host, "已选 0 项", 12.5f, Ui.DIM);
        deleteLabel.setPadding(Ui.dp(14), 0, 0, 0);
        deleteBar.addView(deleteLabel);
        LinearLayout.LayoutParams dbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dbp.leftMargin = Ui.dp(12);
        dbp.rightMargin = Ui.dp(12);
        dbp.bottomMargin = Ui.dp(10);
        addView(deleteBar, dbp);
    }

    void refresh() {
        // A background scan tick during a drag would snap the rows back to the stored order and
        // strand the overlay; the drag ends with an explicit refresh that picks up any changes.
        if (dragging) return;
        // Keep the scroll position: menu actions (rename / reorder / delete) all funnel through
        // here, and jumping back to the first row on every action is what made the list feel
        // broken. Sorting by key also means the row under the finger usually stays in place.
        String anchorKey = null;
        int anchorOffset = 0;
        int first = list.getFirstVisiblePosition();
        if (first >= 0 && first < rows.size()) {
            anchorKey = rows.get(first).key;
            View top = list.getChildAt(0);
            anchorOffset = top == null ? 0 : top.getTop();
        }

        rows.clear();
        rows.addAll(Lib.get(host).playlists());
        empty.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
        adapter.notifyDataSetChanged();

        if (anchorKey != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (anchorKey.equals(rows.get(i).key)) {
                    list.setSelectionFromTop(i, anchorOffset);
                    break;
                }
            }
        }
    }

    // ------------------------------------------------------------------ drag sort

    /**
     * Long-press starts a drag, same gesture as the song list: an overlay copy follows the finger
     * and the playlist is re-inserted at the row it currently hovers. The new order is written
     * once on release through Lib.movePlaylist.
     */
    private void enableDrag() {
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> parent, View view, int pos, long id) {
                if (managing || pos < 0 || pos >= rows.size()) return false;
                startDrag(rows.get(pos));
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

    private void startDrag(Playlist p) {
        dragPlaylist = p;
        dragging = true;
        dragOverlay = Ui.bold(host, p.name, 16, Ui.TEXT);
        dragOverlay.setBackground(Ui.glassStrong(18));
        dragOverlay.setPadding(Ui.dp(16), Ui.dp(12), Ui.dp(16), Ui.dp(12));
        dragOverlay.setAlpha(0.95f);
        ViewGroup decor = (ViewGroup) host.getWindow().getDecorView();
        int width = Math.max(Ui.dp(160), list.getWidth() - Ui.dp(40));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(width, Ui.dp(52));
        lp.leftMargin = Ui.dp(20);
        decor.addView(dragOverlay, lp);
        dragOverlay.setY(list.getTop() + Ui.dp(60));
        host.toast("拖动到目标位置松手");
    }

    /** Moves the dragged playlist while the finger is over another row. */
    private void updateDrag(float rawY) {
        if (dragOverlay == null || dragPlaylist == null) return;
        dragOverlay.setY(rawY - Ui.dp(26));
        int[] loc = new int[2];
        list.getLocationOnScreen(loc);
        int y = (int) (rawY - loc[1]);
        int pos = list.pointToPosition(list.getWidth() / 2, y);
        if (pos < 0 || pos >= rows.size()) return;
        Playlist target = rows.get(pos);
        if (target == dragPlaylist) return;
        int from = rows.indexOf(dragPlaylist);
        int to = rows.indexOf(target);
        if (from < 0 || to < 0 || from == to) return;
        rows.remove(from);
        rows.add(to, dragPlaylist);
        adapter.notifyDataSetChanged();
    }

    private void endDrag() {
        if (dragOverlay != null) {
            ViewGroup decor = (ViewGroup) host.getWindow().getDecorView();
            decor.removeView(dragOverlay);
            dragOverlay = null;
        }
        Playlist moved = dragPlaylist;
        dragging = false;
        dragPlaylist = null;
        if (moved != null) {
            int idx = rows.indexOf(moved);
            if (idx >= 0) Lib.get(host).movePlaylist(moved, idx);
        }
        refresh();
    }

    private void toggleManage() {
        managing = !managing;
        if (!managing) selected.clear();
        manageBtn.setColorFilter(managing ? Ui.ACCENT : Ui.DIM);
        deleteBar.setVisibility(managing ? VISIBLE : GONE);
        updateDeleteBar();
        adapter.notifyDataSetChanged();
    }

    private void updateDeleteBar() {
        deleteLabel.setText("已选 " + selected.size() + " 项");
        if (allBtn != null) {
            int total = selectableCount();
            boolean all = total > 0 && selected.size() >= total;
            allBtn.setText(all ? "取消全选" : "全选");
            allBtn.setTextColor(Ui.TEXT);
            allBtn.setBackground(Ui.chipBg(false, 18));
        }
    }

    /** Playlists the manage mode is allowed to delete (system playlists cannot be removed). */
    private int selectableCount() {
        int n = 0;
        for (Playlist p : rows) if (!p.isSystem()) n++;
        return n;
    }

    /**
     * Select-all toggle for the manage bar: selects every deletable playlist, or clears the
     * selection when everything is already selected.
     */
    private void toggleSelectAll() {
        int total = selectableCount();
        if (total > 0 && selected.size() >= total) {
            selected.clear();
        } else {
            selected.clear();
            for (Playlist p : rows) if (!p.isSystem()) selected.add(p.key);
        }
        updateDeleteBar();
        adapter.notifyDataSetChanged();
    }

    private void confirmDelete() {
        if (selected.isEmpty()) {
            host.toast("先选择歌单");
            return;
        }
        Sheets.confirm(host, "删除歌单", "将彻底删除所选 " + selected.size()
                + " 个歌单及其本地目录，删除后不可恢复。", new Runnable() {
            @Override
            public void run() {
                Lib lib = Lib.get(host);
                for (Playlist p : new ArrayList<>(rows)) {
                    if (selected.contains(p.key)) lib.deletePlaylist(p);
                }
                selected.clear();
                managing = false;
                deleteBar.setVisibility(GONE);
                manageBtn.setColorFilter(Ui.DIM);
                refresh();
            }
        });
    }

    private void showAddMenu(View anchor) {
        Sheets.menu(host, anchor,
                new String[] { "从文件夹导入", "从音乐软件目录导入", "手动创建" },
                new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        if (index == 0) ImportFlow.pickFolder(host);
                        else if (index == 1) ImportFlow.pickMusicAppDir(host);
                        else createManual();
                    }
                });
    }

    private void createManual() {
        Sheets.prompt(host, "新建歌单", "", false, new Sheets.OnText() {
            @Override
            public void on(String text) {
                String err = Lib.get(host).createPlaylist(text);
                if (err != null) {
                    host.toast(err);
                    return;
                }
                Lib.get(host).scanAsync(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                });
            }
        });
    }

    private void showItemMenu(View anchor, final Playlist p) {
        Sheets.menu(host, anchor, new String[] { "分享歌单", "重命名", "调整顺序", "删除歌单" },
                new Sheets.OnIndex() {
                    @Override
                    public void on(int index) {
                        if (index == 0) Share.playlist(host, p);
                        else if (index == 1) rename(p);
                        else if (index == 2) move(p);
                        else deleteOne(p);
                    }
                });
    }

    private void rename(final Playlist p) {
        Sheets.prompt(host, "重命名歌单", p.name, false, new Sheets.OnText() {
            @Override
            public void on(String text) {
                String err = Lib.get(host).renamePlaylist(p, text);
                if (err != null) host.toast(err);
                Lib.get(host).scanAsync(new Runnable() {
                    @Override
                    public void run() {
                        refresh();
                    }
                });
            }
        });
    }

    private void move(final Playlist p) {
        final List<Playlist> all = Lib.get(host).playlists();
        String[] names = new String[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = (i + 1) + ". " + all.get(i).name;
        Sheets.choice(host, "移动到第几位", names, new Sheets.OnIndex() {
            @Override
            public void on(int index) {
                Lib.get(host).movePlaylist(p, index);
                refresh();
            }
        });
    }

    private void deleteOne(final Playlist p) {
        Sheets.confirm(host, "删除歌单", "将彻底删除「" + p.name + "」及其本地目录，不可恢复。",
                new Runnable() {
                    @Override
                    public void run() {
                        String err = Lib.get(host).deletePlaylist(p);
                        if (err != null) host.toast(err);
                        refresh();
                    }
                });
    }

    private class PlaylistAdapter extends BaseAdapter {
        @Override
        public int getCount() { return rows.size(); }

        @Override
        public Object getItem(int position) { return rows.get(position); }

        @Override
        public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            if (convertView == null) {
                row = new LinearLayout(host);
                row.setOrientation(HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                Ui.pad(row, 10, 11, 8, 11);
            } else {
                row = (LinearLayout) convertView;
            }
            row.removeAllViews();
            final Playlist p = rows.get(position);

            if (managing) {
                ImageView mark = Ui.icon(host,
                        selected.contains(p.key) ? R.drawable.ic_check : R.drawable.ic_music,
                        Ui.ICON_SM, selected.contains(p.key) ? Ui.ACCENT : Ui.DIM);
                mark.setPadding(Ui.dp(4), 0, Ui.dp(8), 0);
                row.addView(mark);
            }

            ImageView cover = new ImageView(host);
            cover.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(60), Ui.dp(60)));
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(Ui.glassSoft(16));
            if (p.cover != null) {
                Bitmap bm = Meta.load(p.cover, 200);
                if (bm != null) cover.setImageBitmap(bm);
                else cover.setImageResource(R.drawable.ic_cover);
                cover.setColorFilter(bm == null ? Ui.DIM : 0);
            } else {
                // Artwork comes from the newest song's container, decoded off the main thread.
                Art.loadInto(cover, p.coverSong == null ? null : p.coverSong.file, 200, R.drawable.ic_cover);
            }
            cover.setClipToOutline(true);
            cover.setOutlineProvider(new ViewOutlineProviderCompat(16));
            row.addView(cover);

            cover.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Sheets.confirm(host, "更换歌单封面",
                            "是否更换歌单「" + p.name + "」的封面图片？",
                            new Runnable() {
                                @Override
                                public void run() {
                                    host.pickPlaylistCover(p);
                                }
                            });
                }
            });

            LinearLayout texts = new LinearLayout(host);
            texts.setOrientation(VERTICAL);
            texts.setPadding(Ui.dp(13), 0, 0, 0);
            TextView name = Ui.bold(host, p.name, 16.5f, Ui.TEXT);
            name.setSingleLine(true);
            TextView sub = Ui.text(host, p.count() + " 首 · " + Ui.time(p.totalMs), 12.5f, Ui.DIM);
            texts.addView(name);
            texts.addView(sub);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageView more = Ui.tapIcon(host, R.drawable.ic_more, Ui.ICON_SM, Ui.DIM);
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showItemMenu(v, p);
                }
            });
            row.addView(more);
            return row;
        }
    }

    /** Rounded outline helper (kept private to this file). */
    private class ViewOutlineProviderCompat extends android.view.ViewOutlineProvider {
        private final float radiusDp;

        ViewOutlineProviderCompat(float radiusDp) { this.radiusDp = radiusDp; }

        @Override
        public void getOutline(View view, android.graphics.Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Ui.dp(radiusDp));
        }
    }
}
