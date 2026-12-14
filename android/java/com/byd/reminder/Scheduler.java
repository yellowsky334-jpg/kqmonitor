package com.byd.reminder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;
import java.util.List;

/**
 * 负责计算提醒时点并向系统注册/取消每日闹钟。
 * 提醒时点 = 窗口结束时间 − 提前分钟数（默认 5 分钟）。
 */
public final class Scheduler {

    public static int toMin(String hhmm) {
        try {
            String[] p = hhmm.split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception e) { return 0; }
    }

    public static String minToHms(int m) {
        m = ((m % 1440) + 1440) % 1440;
        return String.format(java.util.Locale.CHINA, "%02d:%02d", m / 60, m % 60);
    }

    /** 提醒时点：结束前 N 分钟，或开始后 N 分钟（每个班次独立配置） */
    public static int remindMin(Config.Window w) {
        if (w.remindMode == Config.Window.MODE_AFTER_START) {
            return toMin(w.start) + w.offsetMin;
        }
        return toMin(w.end) - w.offsetMin;
    }

    /** 注册全部窗口的每日闹钟 */
    public static void scheduleAll(Context c) {
        cancelAll(c);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        for (Config.Window w : Config.loadWindows(c)) {
            if (!w.enabled) continue;
            int m = remindMin(w);
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, m / 60);
            cal.set(Calendar.MINUTE, m % 60);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            long remindAt = cal.getTimeInMillis();
            long now = System.currentTimeMillis();
            if (remindAt <= now) {
                // ★v5.6 关键修复：临近设置时间时"当天补发"，不再一律顺延明天。
                // 用户"自己设置时间"验证到点提醒时，提醒点往往已经过去；旧逻辑直接顺延
                // 到明天，导致当天到点根本不响——这正是"自检能弹、到点不弹"的根因。
                // 新的处理：窗口尚未结束且当天未补发过 → 安排 10 秒后一次性补发；
                // 已补发过或窗口已彻底结束 → 顺延明天。catchup 标记保证只补发一次、不循环。
                long endAt = endTimeMillis(c, w);
                if (now < endAt && !Config.wasCatchupScheduled(c, w.id)) {
                    Config.markCatchupScheduled(c, w.id);
                    String tip = w.name + " 提醒点 " + minToHms(remindMin(w))
                            + " 已过但窗口未结束，10 秒后当天补发一次（一次性，不会循环）";
                    Config.setLastLog(c, tip);
                    Config.appendDiag(c, "[闹钟] " + tip);
                    scheduleCatchup(c, w, System.currentTimeMillis() + 10000);
                    continue; // 补发广播触发后会自行判定并重排，这里不再注册常规闹钟
                }
                cal.add(Calendar.DATE, 1);
                String tip = w.name + " 提醒点 " + minToHms(remindMin(w))
                        + " 已过，闹钟顺延到明天同一时刻";
                Config.setLastLog(c, tip);
                Config.appendDiag(c, "[闹钟] " + tip);
            }
            PendingIntent pi = pi(c, w);
            try {
                // 用系统级"时钟闹钟"，优先级高于普通闹钟，可穿透深度 Doze 与各系统省电冻结，
                // 锁屏/待机下到点必响；同时在锁屏时钟上显示，等同于系统闹钟。
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    Intent show = new Intent(c, MainActivity.class);
                    int sf = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) sf |= PendingIntent.FLAG_IMMUTABLE;
                    PendingIntent showPi = PendingIntent.getActivity(c, w.id.hashCode() + 9000, show, sf);
                    AlarmManager.AlarmClockInfo aci =
                            new AlarmManager.AlarmClockInfo(cal.getTimeInMillis(), showPi);
                    am.setAlarmClock(aci, pi);
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi);
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), pi);
                }
                Config.appendDiag(c, "[闹钟] 已注册 " + w.name + " → "
                        + new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA)
                                .format(new java.util.Date(cal.getTimeInMillis()))
                        + (remindAt <= now ? "（顺延明天）" : ""));
            } catch (Exception e) {
                Config.appendDiag(c, "[闹钟] ★ " + w.name + " 注册失败=" + e.getMessage());
            }
        }
        // 不覆盖补偿分支写下的“临近补发”日志，便于主界面看到真实状态
    }

    /**
     * 锁屏测试：注册一个 delayMs 后的系统级闹钟，走与真实到点完全相同的链路。
     * 用 setAlarmClock 穿透 Doze 与各系统后台冻结，验证锁屏下能否响铃弹出。
     */
    public static void scheduleTest(Context c, long delayMs) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long when = System.currentTimeMillis() + delayMs;
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(AlarmReceiver.ACTION_TEST);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getBroadcast(c, 88888, i, flag);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                Intent show = new Intent(c, MainActivity.class);
                int sf = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) sf |= PendingIntent.FLAG_IMMUTABLE;
                PendingIntent showPi = PendingIntent.getActivity(c, 88889, show, sf);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(when, showPi), pi);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, when, pi);
            }
            Config.setLastLog(c, "闹钟已开启，" + (delayMs / 1000)
                    + " 秒后响铃弹页 —— 请立即按电源键锁屏（触发时刻 "
                    + new java.text.SimpleDateFormat("HH:mm:ss",
                    java.util.Locale.CHINA).format(new java.util.Date(when)) + "）");
        } catch (Exception e) {
            Config.setLastLog(c, "[锁屏测试] 闹钟设置失败: " + e.getMessage());
        }
    }

    /**
     * v5.6：安排"当天一次性补发"闹钟。与真实到点走完全相同的系统闹钟链路，
     * 只是 action 为 ACTION_CATCHUP，便于日志区分；触发后由 AlarmReceiver 走缺卡判定并响铃。
     */
    private static void scheduleCatchup(Context c, Config.Window w, long when) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(AlarmReceiver.ACTION_CATCHUP);
        i.putExtra("windowId", w.id);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getBroadcast(c, w.id.hashCode() + 7000, i, flag);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                Intent show = new Intent(c, MainActivity.class);
                int sf = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) sf |= PendingIntent.FLAG_IMMUTABLE;
                PendingIntent showPi = PendingIntent.getActivity(c, w.id.hashCode() + 9500, show, sf);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(when, showPi), pi);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, when, pi);
            }
            Config.appendDiag(c, "[闹钟] 已安排当天补发 " + w.name + " → "
                    + new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA)
                            .format(new java.util.Date(when)));
        } catch (Exception e) {
            Config.appendDiag(c, "[闹钟] ★ " + w.name + " 补发闹钟注册失败=" + e.getMessage());
        }
    }

    /** 立即触发一次检测（测试/手动） */
    public static void triggerNow(Context c, Config.Window w) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(AlarmReceiver.ACTION_CHECK);
        i.putExtra("windowId", w.id);
        c.sendBroadcast(i);
    }

    public static void cancelAll(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        for (Config.Window w : Config.loadWindows(c)) {
            try { am.cancel(pi(c, w)); } catch (Exception ignored) { }
            // v5.6：同时取消可能残留的当天补发闹钟，避免重复响
            try {
                Intent ci = new Intent(c, AlarmReceiver.class);
                ci.setAction(AlarmReceiver.ACTION_CATCHUP);
                ci.putExtra("windowId", w.id);
                am.cancel(PendingIntent.getBroadcast(c, w.id.hashCode() + 7000, ci, flag));
            } catch (Exception ignored) { }
        }
    }

    /** 班次当天结束时刻（毫秒），结束时间小于开始时间时视为跨午夜，顺延到次日 */
    private static long endTimeMillis(Context c, Config.Window w) {
        int end = toMin(w.end), start = toMin(w.start);
        Calendar e = Calendar.getInstance();
        e.set(Calendar.HOUR_OF_DAY, end / 60);
        e.set(Calendar.MINUTE, end % 60);
        e.set(Calendar.SECOND, 59);
        e.set(Calendar.MILLISECOND, 0);
        if (end < start) e.add(Calendar.DATE, 1);
        return e.getTimeInMillis();
    }

    private static PendingIntent pi(Context c, Config.Window w) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction(AlarmReceiver.ACTION_ALARM);
        i.putExtra("windowId", w.id);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, w.id.hashCode(), i, flag);
    }

    public static String describe(Context c) {
        StringBuilder sb = new StringBuilder();
        for (Config.Window w : Config.loadWindows(c)) {
            String mode = w.remindMode == Config.Window.MODE_AFTER_START
                    ? "开始后 " : "结束前 ";
            sb.append(w.name).append("  ")
                    .append(w.start).append("-").append(w.end)
                    .append("  → ").append(mode).append(w.offsetMin).append(" 分钟，提醒 ")
                    .append(minToHms(remindMin(w)));
            if (!w.enabled) sb.append("（已停用）");
            sb.append("\n");
        }
        return sb.toString();
    }
}
