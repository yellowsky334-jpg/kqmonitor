package com.byd.reminder;

import android.app.KeyguardManager;
import android.content.Context;

import java.util.Calendar;
import java.util.List;

/**
 * 到点检测：只基于“已经记录到的今日打卡时间”判断某个班次是否缺卡。
 * 不再主动拉起 BYD App；记录由 ClockService 在用户进入今日打卡页时完成。
 */
public final class PunchChecker {
    private PunchChecker() { }

    /**
     * 手动检测：找到当前时间所处的窗口并判定。返回给用户看的说明文字。
     * 只基于已记录的今日打卡时间，不拉起 BYD App。
     */
    public static String checkNow(Context c) {
        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        Config.Window in = null;
        for (Config.Window w : Config.loadWindows(c)) {
            if (!w.enabled) continue;
            int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
            if (now >= s && now <= e) { in = w; break; }
        }
        // 节假日自动跳过：手动检测同样尊重开关，给出说明但不发提醒
        if (Config.isSkipHoliday(c)) {
            HolidayChecker.Verdict v = HolidayChecker.checkToday();
            if (v.rest) {
                return v.reason + "，已自动跳过提醒（可在提醒设置中关闭“节假日自动跳过”）。"
                        + "\n当前 " + Scheduler.minToHms(now);
            }
        }

        List<String> times = Config.getTodayTimes(c);
        if (in == null) {
            return "当前 " + Scheduler.minToHms(now) + " 不在任何已启用班次窗口内。"
                    + "\n今日已记录: " + join(times);
        }
        int s = Scheduler.toMin(in.start), e = Scheduler.toMin(in.end);
        boolean has = false;
        for (String t : times) {
            int m = Scheduler.toMin(t);
            if (m >= s && m <= e) { has = true; break; }
        }
        if (has) return in.name + " [" + in.start + "-" + in.end + "] 已打卡，正常。"
                + "\n今日已记录: " + join(times);
        // 缺卡：手动触发一次提醒，便于验证链路
        String title = "打卡提醒 - " + in.name;
        String content = "当前未检测到 " + in.start + "-" + in.end + " 班次内的打卡记录，请尽快打卡。";
        Config.setLastLog(c, in.name + " 手动检测：缺卡，已提醒");
        Reminder.fire(c, title, content);
        AppLauncher.afterReminder(c);
        return in.name + " [" + in.start + "-" + in.end + "] 未打卡，已发出提醒。"
                + "\n今日已记录: " + join(times);
    }

    public static void check(Context c, String windowId, boolean fromAlarm) {
        Config.Window w = null;
        for (Config.Window x : Config.loadWindows(c)) {
            if (x.id.equals(windowId)) { w = x; break; }
        }
        if (w == null || !w.enabled) {
            Config.appendDiag(c, "[到点] 未找到启用窗口 id=" + windowId + "，跳过判定");
            return;
        }
        Config.appendDiag(c, "[到点] ★ 进入判定 " + w.name + " " + w.start + "-" + w.end
                + "（来自" + (fromAlarm ? "系统闹钟" : "手动") + "）");

        // 节假日自动跳过：开启跳过且今天为休息日（法定假日/周末，补班日除外）则不提醒
        if (Config.isSkipHoliday(c)) {
            HolidayChecker.Verdict v = HolidayChecker.checkToday();
            if (v.rest) {
                Config.setLastLog(c, w.name + " " + v.reason + "，已自动跳过提醒");
                Config.appendDiag(c, "[节假日] " + v.reason + "，跳过 " + w.name + " 提醒（开关已开启）");
                Config.markNotified(c, w.id);
                return;
            }
        }

        // ★修复：wasNotified 残留不得吞掉「系统到点」这一次判定。
        // 之前任何一次判定（含已打卡、手动检测、顺延补发）都会写标记，
        // 导致真正到点时这里直接 return，用户表现为"到点永远不响"。
        // 处理：系统到点时忽略旧标记、正常走判定；只有手动/重复检测才尊重标记防打扰。
        if (!fromAlarm && Config.wasNotified(c, w.id)) {
            Config.appendDiag(c, "[提醒] " + w.name + " 今日已提醒过（标记未清），手动检测本次跳过。"
                    + " 系统到点不受此标记影响；要清空可点「今日打卡明细」标题。");
            return;
        }

        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
        int remind = Scheduler.remindMin(w); // 真正设置闹钟的时点

        // ★修复过时判定：以「提醒时点」而非窗口起点为基准。
        // 当提前量大于窗口起点与提醒点间距时（如 12:00-13:00 提前 90 分钟 → 提醒点 10:30），
        // 旧代码 now<s 会把本该响的提醒判为"未到窗口"而吞掉。
        // 新的有效区间 = [min(窗口起点, 提醒点), 窗口终点]，闹钟触发再给 20 分钟 Doze 宽限。
        int lower = Math.min(s, remind);
        int grace = fromAlarm ? 20 : 0;
        Config.appendDiag(c, "[到点] 判定区间 " + Scheduler.minToHms(lower) + "~"
                + Scheduler.minToHms(e + grace) + "，提醒点=" + Scheduler.minToHms(remind)
                + "，当前=" + Scheduler.minToHms(now));
        if (now < lower || now > e + grace) {
            Config.setLastLog(c, w.name + " 检测时已超出有效区间 "
                    + Scheduler.minToHms(lower) + "~" + Scheduler.minToHms(e + grace)
                    + "（now=" + Scheduler.minToHms(now)
                    + (fromAlarm ? "，闹钟触发" : "") + "），跳过提醒");
            Config.appendDiag(c, "[到点] 当前时刻不在有效区间，跳过 " + w.name
                    + "（不写已响标记，后续到点仍可判定）");
            // ★v5.8：区间外不再写 wasNotified。旧版写它会导致"早到一次判定→标记→当天到点全吞"。
            return;
        }

        List<String> times = Config.getTodayTimes(c);
        boolean has = false;
        for (String t : times) {
            int m = Scheduler.toMin(t);
            if (m >= s && m <= e) { has = true; break; }
        }

        if (has) {
            Config.setLastLog(c, w.name + " [" + w.start + "-" + w.end + "] 已打卡，正常");
            Config.appendDiag(c, "[到点] " + w.name + " 判定为已打卡（今日记录 "
                    + join(times) + "），不提醒属正常");
        } else {
            String title = "打卡提醒 - " + w.name;
            String content;
            if (times.isEmpty()) {
                content = "今日尚未记录到任何打卡时间。请打开 BYD「今日打卡」页确认，"
                        + "或尽快完成 " + w.start + "-" + w.end + " 班次打卡。";
            } else {
                content = "当前未检测到 " + w.start + "-" + w.end +
                        " 班次内的打卡记录，请尽快打卡。\n今日已记录: " + join(times);
            }
            Config.setLastLog(c, w.name + " 未检测到打卡，已提醒");
            Config.appendDiag(c, "[到点] ★ " + w.name + " 缺卡，正在发出提醒（模拟来电/铃声）");
            Reminder.fire(c, title, content);
            Config.markFiredToday(c, w.id); // ★v5.8：真正响过铃才写，轮询据此去重
            AppLauncher.afterReminder(c);
            // 无条件置“待确认”标记：提醒发出时若正被系统闹钟/来电占用，
            // 弹页会被压制或来不及显示，此时无论亮屏锁屏都留标记，
            // 由 UnlockReceiver 在解锁（通话/闹钟结束）后补弹，避免页面彻底丢失。
            // AlertActivity 被用户主动关闭时会清除该标记，不会重复打扰。
            Config.setPendingAlert(c, true);
            Config.appendDiag(c, "[提醒] 已置待确认标记（锁屏=" + isScreenLocked(c)
                    + "），解锁后补弹保证不漏");
        }
        Config.markNotified(c, w.id);
    }

    /**
     * 到点链路自检：输出每个启用窗口的"提醒点 / 是否已标记 / 到点是否会进入提醒"预演。
     * 供"测试提醒"按钮写入诊断日志，用户点一次即可看到真实到点链路的判定，
     * 不再出现"测试响但到点不响、无从排查"的情况。
     */
    public static String selfCheck(Context c, boolean fromAlarm) {
        StringBuilder sb = new StringBuilder();
        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        int n = 0;
        for (Config.Window w : Config.loadWindows(c)) {
            if (!w.enabled) continue;
            n++;
            int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
            int remind = Scheduler.remindMin(w);
            int lower = Math.min(s, remind);
            int grace = fromAlarm ? 20 : 0;
            boolean inRange = now >= lower && now <= e + grace;
            boolean notified = Config.wasNotified(c, w.id);
            sb.append(w.name).append("[").append(w.start).append("-").append(w.end)
                    .append("] 提醒点").append(Scheduler.minToHms(remind))
                    .append(" 旧标记=").append(notified ? "有" : "无")
                    .append(" 到点有效=").append(inRange ? "是" : "否")
                    .append(notified && fromAlarm ? "(到点忽略旧标记)" : "")
                    .append("；");
        }
        if (n == 0) sb.append("无启用窗口");
        return sb.toString();
    }

    /** 当前是否处于锁屏/屏保状态（用于决定是否需要在解锁后补弹提醒页） */
    public static boolean isScreenLocked(Context c) {
        try {
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Exception e) { return false; }
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
