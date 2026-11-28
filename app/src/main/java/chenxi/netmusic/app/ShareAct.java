package chenxi.netmusic.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Share target: "加入歌单".
 * Receives ACTION_SEND / ACTION_SEND_MULTIPLE, lets the user pick a playlist, then imports.
 * Everything is read straight from the playlist directory, so no scan is needed up front.
 */
public final class ShareAct extends Activity {

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        List<Uri> uris = collect(getIntent());
        if (uris.isEmpty()) {
            Ui.toast(this, "没有收到文件");
            finish();
            return;
        }
        Logs.b("share: " + uris.size() + " uri(s)");
        choose(uris);
    }

    private List<Uri> collect(Intent in) {
        List<Uri> out = new ArrayList<>();
        if (in == null) return out;
        Uri single = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (single != null) out.add(single);
        if (in.getClipData() != null) {
            for (int i = 0; i < in.getClipData().getItemCount(); i++) {
                Uri u = in.getClipData().getItemAt(i).getUri();
                if (u != null && !out.contains(u)) out.add(u);
            }
        }
        List<Uri> keep = new ArrayList<>();
        for (Uri u : out) {
            if (u == null) continue;
            // Content sniffing happens after the copy, so a name we do not recognise is still
            // worth attempting: providers hand out names without extensions.
            keep.add(u);
        }
        return keep;
    }

    private List<String> keys() {
        List<String> keys = new ArrayList<>();
        File[] raw = Paths.playlistsDir().listFiles();
        if (raw != null) {
            for (File f : raw) {
                if (f.isDirectory() && !f.getName().startsWith(".")) keys.add(f.getName());
            }
        }
        Collections.sort(keys);
        return keys;
    }

    private void choose(final List<Uri> uris) {
        final List<String> keys = keys();
        final List<String> labels = new ArrayList<>();
        for (String k : keys) labels.add(Paths.displayOf(k));
        labels.add("新建歌单…");

        new AlertDialog.Builder(this)
                .setTitle("加入歌单")
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which < keys.size()) {
                            start(uris, new File(Paths.playlistsDir(), keys.get(which)));
                        } else {
                            newPlaylist(uris);
                        }
                    }
                })
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        finish();
                    }
                })
                .show();
    }

    private void newPlaylist(final List<Uri> uris) {
        Sheets.prompt(this, "歌单名称", "", false, new Sheets.OnText() {
            @Override
            public void on(String text) {
                String name = Paths.sanitizeName(text);
                if (name == null) {
                    Ui.toast(ShareAct.this, "名称不合法");
                    finish();
                    return;
                }
                File root = Paths.playlistsDir();
                int user = 0;
                File[] raw = root.listFiles();
                if (raw != null) {
                    for (File f : raw) {
                        if (f.isDirectory() && f.getName().startsWith("_")) user++;
                    }
                }
                if (user >= Paths.MAX_PLAYLISTS) {
                    Ui.toast(ShareAct.this, "最多 " + Paths.MAX_PLAYLISTS + " 个自定义歌单");
                    finish();
                    return;
                }
                File dir = Paths.dirOf(Paths.keyOf(name));
                if (dir.exists()) {
                    Ui.toast(ShareAct.this, "同名歌单已存在");
                    finish();
                    return;
                }
                if (!dir.mkdirs()) {
                    Ui.toast(ShareAct.this, "创建歌单失败");
                    finish();
                    return;
                }
                start(uris, dir);
            }
        });
    }

    private void start(final List<Uri> uris, final File dir) {
        ImportFlow.importUris(this, dir, uris, new Runnable() {
            @Override
            public void run() {
                Lib.get(ShareAct.this).scanAsync((Runnable) null);
                finish();
            }
        });
    }
}
