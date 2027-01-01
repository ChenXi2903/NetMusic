package chenxi.netmusic.app;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Full screen operation manual with live keyword highlighting. */
public class HelpAct extends Activity {

    private static final String[] SECTIONS = {
            "一、歌单是怎么存的",
            "所有内容都放在应用私有目录里，不进系统媒体库，也不会散落在下载文件夹。\n"
                    + "默认歌单有两个：「已导入歌曲」对应目录 app_song_list，所有导入的歌曲都会先到这里；"
                    + "「红心歌单」对应目录 app_default_like，收藏的歌曲会同步一份到这里。\n"
                    + "自己建的歌单目录名是 _歌单名_，最多 150 个。歌单名不能包含 / \\ : * ? \" < > | 这些字符。",
            "二、怎么导入歌曲",
            "歌单页右上角加号有两种方式：\n"
                    + "「从文件夹导入」会打开系统的目录选择器，你选定一个目录后，程序从该目录往下找第一个"
                    + "真正含有音乐文件的目录，把里面的歌全部导入；如果它下面还有子目录，只取第一个作为"
                    + "歌曲簇，其余子目录的内容也并进这个簇。\n"
                    + "「手动创建」只输入歌单名，之后进入歌单用右上角的添加按钮选择文件，支持多选。\n"
                    + "导入时只接收受支持的格式，其它文件直接跳过。视频文件只提取音轨。",
            "三、播放页怎么用",
            "中间的黑胶会跟着播放状态旋转，圆心是封面。左上角是当前播放歌单，点它可以切换歌单，"
                    + "当前歌曲会先放完再切。右上角是定时关闭，支持播放完当前歌曲、1 到 60 分钟和自定义。\n"
                    + "歌名右边的红心表示是否在红心歌单里，点一下切换，长按可以把这首歌加进别的歌单。\n"
                    + "下面依次是进度条、已播放时长、剩余时长；再下面一行是播放模式、上一曲、播放暂停、"
                    + "下一曲和歌曲列表。\n"
                    + "随机播放时，按上一曲回到上一首后，再按下一曲会先回到刚刚离开的那一首，"
                    + "继续按下一曲才重新随机。",
            "四、歌单页与歌曲列表",
            "歌单列表每行有封面、名称、歌曲数与总时长，右侧三个点可以重命名、调整顺序、删除。"
                    + "长按任意歌单行可以拖动调整歌单顺序。点封面会先询问是否更换封面，确认后只支持 jpg / png，会居中裁成 1:1。\n"
                    + "进入歌单后顶部是歌单名，右边是管理和添加。歌曲默认按文件名排序，也可以长按拖动或在歌曲菜单里"
                    + "调整顺序；点歌曲封面同样会先询问是否更换。子目录里的歌会作为歌曲簇排在列表最下方，与散歌之间用空白分隔。\n"
                    + "歌曲右侧三个点：重命名、改作者、排序、添加到下一曲、移入其他歌单、删除。"
                    + "「已导入歌曲」里的歌不能在列表里删，只能移入其他歌单。\n"
                    + "从歌单点歌进入播放页后，按返回键或边缘侧滑会先回到刚才的歌单，再返回按打开顺序逐层回退，"
                    + "最多保留 6 层界面状态。在最底层再按返回会先弹出确认，确认后只回到桌面，"
                    + "播放仍在后台继续；需要彻底结束应用时，请在系统后台中将其移除。",
            "五、搜索",
            "歌单页左上角的放大镜打开独立搜索界面，输入歌名或文件名后点击搜索，结果会显示所属歌单，"
                    + "点歌单直接跳到这首歌所在的位置。",
            "六、格式支持",
            "音频：mp3 wav flac m4a aac ogg opus amr mka。\n"
                    + "视频：mp4 m4v mkv avi mov 3gp webm flv ts，导入时只保留音轨并转成 m4a。\n"
                    + "网易云 ncm 会在导入时自动解密成原始音频，不需要你手动转换。\n"
                    + "QQ 音乐的 qmc 系列目前没有可靠的解密方式，这类文件会被跳过，不会生成噪音文件。\n"
                    + "设置里可以再加一个自定义扩展名，最多 6 位英文或数字。",
            "七、给极客的说明",
            "歌单目录结构：/data/data/chenxi.netmusic.app/files/playlists/<目录名>/。\n"
                    + "音频文件只存一份，统一放在 playlists/app_song_list/；其他歌单和红心歌单里放的是"
                    + "同名的 .nmink 指针文件（一行 JSON，rel 字段指向音频），删指针不会删歌。\n"
                    + "目录里直接放音频文件就是散歌，子目录会显示为歌曲簇。\n"
                    + "元数据缓存在 files/cache/meta.json，按 路径+大小+修改时间 命中，缓存失效可以重新扫描。\n"
                    + "顺序保存在 files/cache/order.json；歌单封面（用户自选）在 files/cache/plcovers/。\n"
                    + "歌曲封面不额外存文件，每次直接从音频容器里的 FLAC PICTURE 块 / ID3 APIC 帧读，"
                    + "内存里用 LruCache 缓存，退出即释放。\n"
                    + "定时关闭、播放模式记在 SharedPreferences。\n"
                    + "所有界面都是自绘 View，没有任何第三方库，APK 体积很小。",
    };

    private EditText input;
    private TextView body;
    private int themeGen;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Nav.push(this, Nav.KIND_HELP, -1);
        themeGen = Theme.generation;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(Ui.backdrop(this));
        root.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), 0);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackground(Ui.glassSoft(24));
        top.setPadding(Ui.dp(4), Ui.dp(4), Ui.dp(4), Ui.dp(4));

        ImageView back = Ui.tapIcon(this, R.drawable.ic_back, Ui.ICON_MD, Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Nav.back(HelpAct.this);
            }
        });
        top.addView(back, new LinearLayout.LayoutParams(Ui.dp(34), Ui.dp(34)));

        input = new EditText(this);
        input.setHint("搜索说明内容");
        input.setHintTextColor(Ui.DIM);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackground(Ui.glassInput(18));
        input.setHighlightColor(Ui.alpha(Ui.ACCENT, 90));
        input.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(0,
                Ui.dp(42), 1f);
        ip.leftMargin = Ui.dp(4);
        top.addView(input, ip);
        root.addView(top);

        ScrollView sc = new ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        body = new TextView(this);
        body.setTextSize(14.5f);
        body.setTextColor(Ui.TEXT);
        body.setLineSpacing(Ui.dp(6), 1f);
        body.setBackground(Ui.glass(24));
        Ui.pad(body, 18, 18, 18, 24);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = Ui.dp(12);
        sc.addView(body, bp);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sp.topMargin = Ui.dp(4);
        root.addView(sc, sp);

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int c, int d) { }

            @Override
            public void onTextChanged(CharSequence s, int a, int c, int d) { }

            @Override
            public void afterTextChanged(Editable s) {
                render(s.toString());
            }
        });

        setContentView(root);
        if (b != null) {
            String q = b.getString("query", "");
            if (q != null && q.length() > 0) {
                input.setText(q);
                render(q);
            } else {
                render("");
            }
        } else {
            render("");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (out != null) out.putString("query", input == null ? "" : input.getText().toString());
    }

    private void render(String q) {
        StringBuilder sb = new StringBuilder();
        for (String s : SECTIONS) {
            sb.append(s).append("\n\n");
        }
        String text = sb.toString();
        SpannableString span = new SpannableString(text);
        if (q != null && q.length() > 0) {
            String lower = text.toLowerCase();
            String needle = q.toLowerCase();
            int from = 0;
            while (true) {
                int i = lower.indexOf(needle, from);
                if (i < 0) break;
                span.setSpan(new BackgroundColorSpan(Ui.alpha(Ui.ACCENT, 120)), i, i + needle.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                span.setSpan(new ForegroundColorSpan(Color.WHITE), i, i + needle.length(),
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
                from = i + needle.length();
            }
        }
        body.setText(span);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (themeGen != Theme.generation) {
            themeGen = Theme.generation;
            recreate();
        }
    }

    @Override
    public void onBackPressed() {
        Nav.back(this);
    }

    @Override
    protected void onDestroy() {
        Nav.removeOwner(this);
        super.onDestroy();
    }
}
