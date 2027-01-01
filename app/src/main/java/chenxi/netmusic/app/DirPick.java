package chenxi.netmusic.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * In-app directory browser rooted at the shared storage volume.
 *
 * <p>Only used when the app actually holds MANAGE_EXTERNAL_STORAGE, because then the file systems is
 * readable directly and the user does not have to hand out a SAF grant per folder. Without that
 * permission the SAF tree picker stays in charge — a plain menu of folders would look identical but
 * fail on every read.
 */
public class DirPick extends Activity {

    public static final String EXTRA_START = "start";
    public static final String EXTRA_PATH = "path";

    private final List<File> dirs = new ArrayList<>();
    private int themeGen;
    private File cur;
    private ListView list;
    private TextView pathView;
    private TextView emptyView;
    private BaseAdapter adapter;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        themeGen = Theme.generation;
        if (!Perms.hasAllFiles()) {
            // Defensive: the caller checks this too, but a stale state must not show a browser
            // that cannot read a single entry.
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.backdrop(this));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setPadding(Ui.dp(18), Ui.dp(16), Ui.dp(18), Ui.dp(10));

        TextView title = Ui.bold(this, "选择文件夹", 22, Ui.TEXT);
        top.addView(title);
        pathView = Ui.text(this, "", 12, Ui.DIM);
        pathView.setPadding(0, Ui.dp(6), 0, 0);
        top.addView(pathView);
        root.addView(top);

        list = new ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(Ui.hairline()));
        list.setDividerHeight(Math.max(1, Ui.dp(1)));
        list.setBackground(Ui.panel(24));
        list.setPadding(Ui.dp(6), Ui.dp(6), Ui.dp(6), Ui.dp(6));
        list.setClipToPadding(true);
        list.setVerticalScrollBarEnabled(false);
        adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return dirs.size() + 1;
            }

            @Override
            public Object getItem(int position) {
                return position == 0 ? null : dirs.get(position - 1);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = new LinearLayout(DirPick.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(10), Ui.dp(12), Ui.dp(10), Ui.dp(12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                row.setLayoutParams(lp);

                if (position == 0) {
                    row.addView(Ui.tapIcon(DirPick.this, R.drawable.ic_back, Ui.ICON_SM, Ui.DIM));
                    TextView up = Ui.text(DirPick.this, "上一级", 16, Ui.DIM);
                    up.setPadding(Ui.dp(12), 0, 0, 0);
                    row.addView(up);
                } else {
                    File d = dirs.get(position - 1);
                    row.addView(Ui.tapIcon(DirPick.this, R.drawable.ic_folder, Ui.ICON_SM, Ui.ACCENT_LIGHT));
                    TextView name = Ui.text(DirPick.this, d.getName(), 16, Ui.TEXT);
                    name.setPadding(Ui.dp(12), 0, 0, 0);
                    name.setSingleLine(true);
                    row.addView(name);
                }
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position == 0) {
                    File up = cur == null ? null : cur.getParentFile();
                    if (up != null && readable(up)) enter(up);
                    return;
                }
                enter(dirs.get(position - 1));
            }
        });
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.leftMargin = Ui.dp(12);
        listLp.rightMargin = Ui.dp(12);
        listLp.topMargin = Ui.dp(6);
        listLp.bottomMargin = Ui.dp(6);
        root.addView(list, listLp);

        emptyView = Ui.text(this, "这个目录下没有子文件夹", 13, Ui.DIM);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, Ui.dp(10), 0, Ui.dp(10));
        emptyView.setVisibility(View.GONE);
        root.addView(emptyView);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(12), Ui.dp(14));

        TextView cancel = Ui.pill(this, "取消", false);
        cancel.setGravity(Gravity.CENTER);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        bottom.addView(cancel, new LinearLayout.LayoutParams(0,
                Ui.dp(48), 1f));

        TextView pick = Ui.pill(this, "用这个文件夹", true);
        pick.setGravity(Gravity.CENTER);
        pick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent out = new Intent();
                out.putExtra(EXTRA_PATH, cur == null ? "" : cur.getAbsolutePath());
                setResult(RESULT_OK, out);
                finish();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, Ui.dp(48), 1.6f);
        plp.leftMargin = Ui.dp(10);
        bottom.addView(pick, plp);

        root.addView(bottom);
        setContentView(root);

        String start = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_START);
        File first = start == null ? null : new File(start);
        if (first == null || !readable(first)) first = Environment.getExternalStorageDirectory();
        if (first == null || !readable(first)) first = new File("/storage/emulated/0");
        enter(first);
    }

    private static boolean readable(File f) {
        return f != null && f.isDirectory() && f.canRead();
    }

    private void enter(File dir) {
        if (!readable(dir)) {
            Ui.toast(this, "无法读取这个目录");
            return;
        }
        cur = dir;
        dirs.clear();
        File[] kids = dir.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (!k.isDirectory()) continue;
                if (k.getName().startsWith(".")) continue;
                if (!k.canRead()) continue;
                dirs.add(k);
            }
            Collections.sort(dirs, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
        }
        pathView.setText(dir.getAbsolutePath());
        emptyView.setVisibility(dirs.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (themeGen != Theme.generation) {
            themeGen = Theme.generation;
            recreate();
        }
    }
}
