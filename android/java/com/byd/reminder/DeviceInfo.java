package com.byd.reminder;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;
import android.os.PowerManager;

/**
 * 设备/系统环境自检：不同机型（鸿蒙、各安卓 ROM）的权限与后台策略差异很大，
 * 这里把真正影响“锁屏提醒”的几项状态读出来，避免按单一机型猜测。
 */
public final class DeviceInfo {
    private DeviceInfo() { }

    /** 生成多行环境报告，供诊断区显示、排障时截图反馈 */
    public static String summary(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("设备=").append(safe(Build.MANUFACTURER)).append(' ')
                .append(safe(Build.MODEL))
                .append(" | 系统=").append(safe(Build.VERSION.RELEASE))
                .append(" API").append(Build.VERSION.SDK_INT).append('\n');
        sb.append("系统标识: harmony=").append(safe(prop("ro.build.version.harmony")))
                .append(" emui=").append(safe(prop("ro.build.version.emui")))
                .append(" platform=").append(safe(prop("hw_sc.build.platform.version")))
                .append('\n');

        // 通知总开关（锁屏提醒的前提）
        try {
            NotificationManager nm =
                    (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            boolean on = nm != null && nm.areNotificationsEnabled();
            sb.append("通知权限=").append(on ? "已开" : "关闭（锁屏提醒必失败）");
        } catch (Exception e) {
            sb.append("通知权限=读取失败");
        }
        sb.append('\n');

        // 提醒渠道是否被用户手动关掉（重装/覆盖后渠道仍在，可能被关）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                NotificationManager nm =
                        (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                NotificationChannel ch = nm == null ? null
                        : nm.getNotificationChannel(Reminder.CHANNEL);
                // 渠道在首次发出提醒时才创建；尚未提醒过显示“待创建（首次提醒时自动建）”属正常
                sb.append("提醒渠道=").append(ch == null ? "待创建（首次提醒时自动建，正常）"
                        : (ch.getImportance() == NotificationManager.IMPORTANCE_NONE
                            ? "被关闭（请重新打开）" : "正常"));
            } catch (Exception e) {
                sb.append("提醒渠道=读取失败");
            }
            sb.append('\n');
        }

        // 电池优化白名单（国产/鸿蒙系统冻结闹钟的头号原因）
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            boolean ignore = pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
            sb.append("电池白名单=").append(ignore ? "是" : "否（后台/闹钟可能被冻结）");
        } catch (Exception e) {
            sb.append("电池白名单=读取失败");
        }
        sb.append('\n');

        // 全屏 Intent 特殊权限仅 Android 14+ 需要用户手动授权
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            sb.append("全屏Intent=Android14+ 需在系统“特殊应用权限”里允许本 App");
        } else {
            sb.append("全屏Intent=API<34 通常无需单独授权");
        }
        return sb.toString();
    }

    /** 是否已加入电池优化白名单（即“不优化 / 不允许优化”） */
    public static boolean isBatteryWhitelisted(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Exception e) { return false; }
    }

    /** 是否疑似鸿蒙/EMUI（这些系统权限路径与原生安卓不同） */
    public static boolean isHuaweiOrHarmony() {
        String h = prop("ro.build.version.harmony");
        String e = prop("ro.build.version.emui");
        String p = prop("hw_sc.build.platform.version");
        return (h != null && !h.isEmpty()) || (e != null && !e.isEmpty())
                || (p != null && !p.isEmpty())
                || "HUAWEI".equalsIgnoreCase(safe(Build.MANUFACTURER))
                || "HONOR".equalsIgnoreCase(safe(Build.MANUFACTURER));
    }

    private static String safe(String s) { return s == null ? "?" : s; }

    private static String prop(String key) {
        try {
            Class<?> cls = Class.forName("android.os.SystemProperties");
            return (String) cls.getMethod("get", String.class).invoke(null, key);
        } catch (Throwable t) {
            return null;
        }
    }
}
