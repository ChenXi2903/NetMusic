package chenxi.netmusic.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Song search across every playlist. */
public class SearchAct extends Activity {

    private EditText input;
    private ListView list;
    private final List<Hit> hits = new ArrayList<>();

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(16), Ui.dp(18), Ui.dp(16), 0);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView back = Ui.tapIcon(this, R.drawable.ic_back, Ui.ICON_MD, Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        top.addView(back);

        input = new EditText(this);
        input.setHint("搜索歌曲名或文件名");
        input.setHintTextColor(Ui.DIM);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackground(Ui.round(Ui.CARD, 18));
        input.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0, Ui.dp(40), 1f);
        ip.leftMargin = Ui.dp(10);
        top.addView(input, ip);

        TextView go = Ui.text(this, "搜索", 14, Ui.ACCENT);
        go.setPadding(Ui.dp(12), 0, Ui.dp(4), 0);
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                search(input.getText().toString());
            }
        });
        top.addView(go);
        root.addView(top);

        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setPadding(0, Ui.dp(12), 0, Ui.dp(20));
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Hit h = hits.get(pos);
                Intent i = new Intent(SearchAct.this, Detail.class);
                i.putExtra("key", h.playlist.key);
                i.putExtra("rel", h.song.rel);
                startActivity(i);
                finish();
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private int searchToken;

    private void search(String q) {
        final int token = ++searchToken;
        final String needle = q == null ? "" : q.trim().toLowerCase();
        hits.clear();
        list.setAdapter(new Adapter());
        if (needle.length() == 0) return;

        final Lib lib = Lib.get(this);
        final List<Playlist> all = new ArrayList<>(lib.playlists());
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Hit> local = new ArrayList<>();
                int scanned = 0;
                for (Playlist p : all) {
                    if (token != searchToken) return;
                    for (Song s : p.ordered()) {
                        if (token != searchToken) return;
                        scanned++;
                        String a = s.displayTitle() == null ? "" : s.displayTitle().toLowerCase();
                        String f = s.file.getName().toLowerCase();
                        if (a.contains(needle) || f.contains(needle)) {
                            local.add(new Hit(p, s));
                        }
                        if (local.size() >= 300) break;
                        if (local.size() % 20 == 0) publish(token, local);
                    }
                    publish(token, local);
                    if (local.size() >= 300) break;
                }
                final int total = scanned;
                publish(token, local);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != searchToken) return;
                        Ui.toast(SearchAct.this, local.isEmpty()
                                ? "没有找到匹配歌曲"
                                : "找到 " + local.size() + " 首（共检索 " + total + " 首）");
                    }
                });
            }

            private void publish(final int token, List<Hit> local) {
                final List<Hit> snapshot = new ArrayList<>(local);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (token != searchToken) return;
                        hits.clear();
                        hits.addAll(snapshot);
                        list.setAdapter(new Adapter());
                    }
                });
            }
        }, "search").start();
    }
    private static final class Hit {
        final Playlist playlist;
        final Song song;

        Hit(Playlist playlist, Song song) {
            this.playlist = playlist;
            this.song = song;
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return hits.size();
        }

        @Override
        public Object getItem(int position) {
            return hits.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            Hit h = hits.get(position);
            LinearLayout row = new LinearLayout(SearchAct.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Ui.round(Ui.CARD, 14));
            row.setPadding(Ui.dp(10), Ui.dp(9), Ui.dp(10), Ui.dp(9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Ui.dp(4);
            lp.bottomMargin = Ui.dp(4);
            row.setLayoutParams(lp);

            ImageView cover = new ImageView(SearchAct.this);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.setBackground(Ui.round(Ui.CARD2, 10));
            Bitmap bmp = h.song.cover == null ? null : Meta.load(h.song.cover, 160);
            if (bmp != null) cover.setImageBitmap(bmp);
            else {
                cover.setImageResource(R.drawable.ic_music);
                cover.setColorFilter(Ui.DIM);
            }
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44));
            cp.rightMargin = Ui.dp(11);
            row.addView(cover, cp);

            LinearLayout mid = new LinearLayout(SearchAct.this);
            mid.setOrientation(LinearLayout.VERTICAL);
            TextView name = Ui.text(SearchAct.this, h.song.displayTitle(), 15, Ui.TEXT);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView sub = Ui.text(SearchAct.this,
                    h.song.displayArtist() + " · " + h.playlist.name, 12, Ui.DIM);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            mid.addView(name);
            mid.addView(sub);
            row.addView(mid, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView dur = Ui.text(SearchAct.this, h.song.durationText(), 12, Ui.DIM);
            row.addView(dur);
            return row;
        }
    }
}
