package com.byd.reminder;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/**
 * 节假日判断：决定某一天是否属于"无需打卡、应跳过提醒"的休息日。
 *
 * <p>判定口径（用户确认）：法定节假日放假 + 普通周末跳过；但调休补班日（周末却要上班）照常提醒。
 * 数据依据：国务院办公厅《关于2026年部分节假日安排的通知》（2025-11-04 发布）。
 * 判定顺序：补班日优先 → 法定放假日 → 周末 → 工作日。</p>
 *
 * <p>纯离线内置数据，不依赖网络。2026 年之外年份：周末仍按休息日兜底，
 * 法定节假日因未内置则按普通日历处理（不误跳工作日）。</p>
 */
public final class HolidayChecker {
    private HolidayChecker() { }

    /** 判定结果，供 UI 展示与日志记录 */
    public static final class Verdict {
        public final boolean rest;     // true=休息日（跳过提醒）
        public final String reason;    // 人可读原因
        Verdict(boolean rest, String reason) { this.rest = rest; this.reason = reason; }
    }

    /** 2026 年法定放假日，"MMdd" */
    private static final Set<String> HOLIDAYS_2026 = new HashSet<String>();
    /** 2026 年调休补班日（周末但要上班），"MMdd" —— 优先级最高 */
    private static final Set<String> MAKEUP_WORKDAYS_2026 = new HashSet<String>();

    static {
        // 元旦：1/1-1/3 放假，1/4 上班
        addRange(HOLIDAYS_2026, 1, 1, 1, 3);
        add(HOLIDAYS_2026, 1, 4, MAKEUP_WORKDAYS_2026); // 1/4 周日补班
        // 春节：2/15-2/23 放假，2/14、2/28 上班
        addRange(HOLIDAYS_2026, 2, 15, 2, 23);
        add(HOLIDAYS_2026, 2, 14, MAKEUP_WORKDAYS_2026);
        add(HOLIDAYS_2026, 2, 28, MAKEUP_WORKDAYS_2026);
        // 清明：4/4-4/6 放假（无补班）
        addRange(HOLIDAYS_2026, 4, 4, 4, 6);
        // 劳动节：5/1-5/5 放假，5/9 上班
        addRange(HOLIDAYS_2026, 5, 1, 5, 5);
        add(HOLIDAYS_2026, 5, 9, MAKEUP_WORKDAYS_2026);
        // 端午：6/19-6/21 放假（无补班）
        addRange(HOLIDAYS_2026, 6, 19, 6, 21);
        // 中秋：9/25-9/27 放假，9/20 上班
        addRange(HOLIDAYS_2026, 9, 25, 9, 27);
        add(HOLIDAYS_2026, 9, 20, MAKEUP_WORKDAYS_2026);
        // 国庆：10/1-10/7 放假，10/10 上班
        addRange(HOLIDAYS_2026, 10, 1, 10, 7);
        add(HOLIDAYS_2026, 10, 10, MAKEUP_WORKDAYS_2026);
    }

    private static void addRange(Set<String> set, int m1, int d1, int m2, int d2) {
        // 本数据范围内放假区间均不跨月，按 [start,end] 日期序号展开
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(2026, m1 - 1, d1);
        long start = c.getTimeInMillis();
        c.set(2026, m2 - 1, d2);
        long end = c.getTimeInMillis();
        c.setTimeInMillis(start);
        while (c.getTimeInMillis() <= end) {
            set.add(key(c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)));
            c.add(Calendar.DAY_OF_MONTH, 1);
        }
    }

    /** 同时把该日登记为补班日（从放假表中移除，避免冲突） */
    private static void add(Set<String> holidays, int month, int day, Set<String> makeup) {
        String k = key(month, day);
        holidays.remove(k);
        makeup.add(k);
    }

    private static String key(int month, int day) {
        return (month < 10 ? "0" : "") + month + (day < 10 ? "0" : "") + day;
    }

    /** 判断给定日期是否为休息日（跳过提醒）。传入 Calendar 便于测试任意日期。 */
    public static Verdict check(Calendar cal) {
        if (cal == null) cal = Calendar.getInstance();
        int year = cal.get(Calendar.YEAR);
        int month = cal.get(Calendar.MONTH) + 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        String k = key(month, day);
        boolean weekend = dow == Calendar.SATURDAY || dow == Calendar.SUNDAY;

        // 1) 调休补班日最优先：即使是周末也要上班，照常提醒
        if (year == 2026 && MAKEUP_WORKDAYS_2026.contains(k)) {
            return new Verdict(false, "调休补班日（" + month + "/" + day + " 上班），照常提醒");
        }
        // 2) 法定放假日
        if (year == 2026 && HOLIDAYS_2026.contains(k)) {
            return new Verdict(true, "法定节假日放假（" + month + "/" + day + "），跳过提醒");
        }
        // 3) 普通周末（跨年兜底）
        if (weekend) {
            return new Verdict(true, "周末休息日，跳过提醒");
        }
        // 4) 工作日
        return new Verdict(false, "工作日，照常提醒");
    }

    /** 判断今天是否为休息日 */
    public static Verdict checkToday() {
        return check(Calendar.getInstance());
    }

    /** 便捷布尔判断 */
    public static boolean isRestToday() {
        return checkToday().rest;
    }

    /** 供 UI 展示的一句话摘要 */
    public static String todaySummary() {
        Verdict v = checkToday();
        return (v.rest ? "今日休息 · " : "今日工作日 · ") + v.reason;
    }
}
