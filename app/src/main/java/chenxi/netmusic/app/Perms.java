package chenxi.netmusic.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;

/**
 * The permission and battery switches a player needs on modern Android, exposed as plain actions
 * instead of guessing: everything here is read from the real system state, so the settings page can
 * show "已授予 / 未授予" honestly and deep-link to the exact system screen.
 */
public final class Perms {

    public static final int REQ_MEDIA = 6101;
    public static final int REQ_NOTIF = 6102;

    private Perms() {
    }

    // ---------------------------------------------------------------- 通知

    public static boolean hasNotifications(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) return nm.areNotificationsEnabled();
        return true;
    }

    public static String notificationsText(Context c) {
        return hasNotifications(c) ? "已允许（播放控制栏可见）" : "被禁止（通知栏无法显示播放控制）";
    }

    public static void askNotifications(Activity a) {
        if (Build.VERSION.SDK_INT >= 33) {
            a.requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF);
        } else {
            openAppDetails(a);
        }
    }

    // ---------------------------------------------------------------- 媒体读取

    public static boolean hasMedia(Activity a) {
        if (Build.VERSION.SDK_INT >= 33) {
            return a.checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
        }
        return a.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    public static String mediaText(Activity a) {
        return hasMedia(a) ? "已授予" : "未授予（导入文件时会再问一次）";
    }

    public static void askMedia(Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                a.requestPermissions(new String[] {
                        Manifest.permission.READ_MEDIA_AUDIO,
                        Manifest.permission.READ_MEDIA_VIDEO }, REQ_MEDIA);
            } else {
                a.requestPermissions(new String[] { Manifest.permission.READ_EXTERNAL_STORAGE }, REQ_MEDIA);
            }
        } catch (Exception e) {
            Logs.b("perms: media request failed (" + e.getClass().getSimpleName() + ")");
        }
    }

    // ---------------------------------------------------------------- 所有文件访问

    public static boolean hasAllFiles() {
        if (Build.VERSION.SDK_INT < 30) return false;
        try {
            return Environment.isExternalStorageManager();
        } catch (Exception e) {
            return false;
        }
    }

    public static String allFilesText() {
        if (Build.VERSION.SDK_INT < 30) return "系统版本无需此项（走 SAF 授权）";
        return hasAllFiles() ? "已授予（可直接读取任意目录）" : "未授予（仅能用系统选择器逐个目录授权）";
    }

    public static void askAllFiles(Activity a) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                return;
            } catch (Exception e) {
                Logs.b("perms: all files intent failed (" + e.getClass().getSimpleName() + ")");
            }
        }
        openAppDetails(a);
    }

    // ---------------------------------------------------------------- 电池优化

    public static boolean ignoringBattery(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public static String batteryText(Context c) {
        if (Build.VERSION.SDK_INT < 23) return "系统版本无需此项";
        return ignoringBattery(c) ? "已忽略（后台播放不会被掐）" : "未忽略（锁屏久了可能被系统中断）";
    }

    public static void askIgnoreBattery(Activity a) {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
            return;
        } catch (Exception e) {
            Logs.b("perms: battery intent failed (" + e.getClass().getSimpleName() + ")");
        }
        openAppDetails(a);
    }

    // ---------------------------------------------------------------- 兜底

    public static void openAppDetails(Activity a) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + a.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            android.widget.Toast.makeText(a, "无法打开系统设置", android.widget.Toast.LENGTH_SHORT).show();
        }
    }
}
