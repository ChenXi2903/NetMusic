package chenxi.netmusic.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * User-selectable look: five accent colours over two dark backdrops, persisted in the existing
 * "netmusic" preferences. Changing either updates the mutable {@link Ui} token set, so every
 * screen that is rebuilt afterwards reads the new palette.
 */
final class Theme {

    static final class Accent {
        final String key;
        final String name;
        final int main;
        final int light;
        final int deep;
        final int secondary;

        Accent(String key, String name, int main, int light, int deep, int secondary) {
            this.key = key;
            this.name = name;
            this.main = main;
            this.light = light;
            this.deep = deep;
            this.secondary = secondary;
        }
    }

    static final class Backdrop {
        final String key;
        final String name;
        final String note;
        final int top;
        final int bottom;
        final int surface;
        final int surface2;
        final int text;
        final int dim;
        final int line;

        Backdrop(String key, String name, String note, int top, int bottom, int surface,
                 int surface2, int text, int dim, int line) {
            this.key = key;
            this.name = name;
            this.note = note;
            this.top = top;
            this.bottom = bottom;
            this.surface = surface;
            this.surface2 = surface2;
            this.text = text;
            this.dim = dim;
            this.line = line;
        }
    }

    static final Accent[] ACCENTS = {
            new Accent("ice", "冰川蓝", 0xFF1279C8, 0xFF7AD5FF, 0xFF0A4C8C, 0xFF5B7CFF),
            new Accent("blue", "星海蓝", 0xFF4C63E8, 0xFF8EA0FF, 0xFF2A3DB8, 0xFF38B6FF),
            new Accent("violet", "极光紫", 0xFF7A52E8, 0xFFC0A6FF, 0xFF4829B0, 0xFFD26BFF),
            new Accent("orange", "暖阳橙", 0xFFC2571F, 0xFFFFB07A, 0xFF8A350C, 0xFFFF7E6B),
            new Accent("mint", "薄荷绿", 0xFF0A8061, 0xFF7FE8C8, 0xFF07543F, 0xFF3ED6D0),
    };

    static final Backdrop[] BACKDROPS = {
            new Backdrop("graphite", "深空灰",
                    "深蓝灰底 + 柔和环境光，层次克制耐看",
                    0xFF0D1320, 0xFF070A11, 0xFF141B29, 0xFF1D2638,
                    0xFFF4F7FC, 0xFF93A0B8, 0xFF2A3347),
            new Backdrop("amoled", "纯黑 AMOLED",
                    "真正的 #000000 底，省电且对比更纯粹",
                    0xFF020304, 0xFF000000, 0xFF0D1017, 0xFF151A24,
                    0xFFF5F7FA, 0xFF8D97A8, 0xFF232A36),
    };

    static Accent accent = ACCENTS[0];
    static Backdrop backdrop = BACKDROPS[0];
    static int generation = 1;

    private static final String KEY_ACCENT = "ui_accent";
    private static final String KEY_BG = "ui_backdrop";

    private Theme() { }

    static void load(Context c) {
        accent = ACCENTS[0];
        backdrop = BACKDROPS[0];
        try {
            SharedPreferences p = Paths.prefs();
            if (p != null) {
                accent = accentByKey(p.getString(KEY_ACCENT, accent.key));
                backdrop = backdropByKey(p.getString(KEY_BG, backdrop.key));
            }
        } catch (Throwable t) {
            // Preferences are unavailable only before Paths.init; defaults are still valid.
        }
        Ui.applyTheme(accent, backdrop);
    }

    static Accent accentByKey(String key) {
        for (Accent a : ACCENTS) if (a.key.equals(key)) return a;
        return ACCENTS[0];
    }

    static Backdrop backdropByKey(String key) {
        for (Backdrop b : BACKDROPS) if (b.key.equals(key)) return b;
        return BACKDROPS[0];
    }

    static void setAccent(Context c, String key) {
        accent = accentByKey(key);
        save(c, KEY_ACCENT, accent.key);
        Ui.applyTheme(accent, backdrop);
        generation++;
    }

    static void setBackdrop(Context c, String key) {
        backdrop = backdropByKey(key);
        save(c, KEY_BG, backdrop.key);
        Ui.applyTheme(accent, backdrop);
        generation++;
    }

    private static void save(Context c, String key, String value) {
        try {
            SharedPreferences p = Paths.prefs();
            if (p != null) p.edit().putString(key, value).apply();
        } catch (Throwable t) {
            // The in-memory palette still changes for this session.
        }
    }
}
