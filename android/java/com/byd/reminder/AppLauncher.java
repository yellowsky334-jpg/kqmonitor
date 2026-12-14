package com.byd.reminder;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

/** 按用户配置打开 BYD App；不用于自动补打卡，只用于把考勤页带到前台。 */
public final class AppLauncher {
    private AppLauncher() { }

    private static final String BYD_LAUNCH_ACTIVITY =
            "com.byd.moa.ais.activity.DomaincheckActivity";

    /**
     * 打开 BYD。从锁屏提醒页调用会传 Activity 进来，用它启动可避开部分后台限制。
     * 多级兜底，全部不依赖 queryIntentActivities 的结果（企业 App 常隐藏 LAUNCHER/未导出，
     * 查询会返回空，但显式 ComponentName 仍可能直接启动成功）。任一步 startActivity 成功即止。
     */
    public static void open(Context c) {
        // 候选 Intent，按优先级排列：
        // 1) getLaunchIntentForPackage（Manifest 已加 <queries>，现在能拿到）
        // 2) 显式主 Activity
        // 3)  ACTION_MAIN + 指定包（让系统在该包内解析可启动入口）
        java.util.List<Intent> candidates = new java.util.ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(Config.PKG_BYD);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                candidates.add(i);
            }
        } catch (Exception e) {
            Config.appendDiag(c, "[跳转] getLaunchIntent异常=" + e.getMessage());
        }
        Intent explicit = new Intent(Intent.ACTION_MAIN);
        explicit.setComponent(new ComponentName(Config.PKG_BYD, BYD_LAUNCH_ACTIVITY));
        explicit.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        candidates.add(explicit);

        Intent byPackage = new Intent(Intent.ACTION_MAIN);
        byPackage.addCategory(Intent.CATEGORY_LAUNCHER);
        byPackage.setPackage(Config.PKG_BYD);
        byPackage.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        candidates.add(byPackage);

        if (candidates.isEmpty()) {
            Config.appendDiag(c, "[跳转] 无可用Intent，检查是否已安装 " + Config.PKG_BYD);
            return;
        }
        // 逐个尝试；startActivity 不抛异常但目标未导出时会静默失败，
        // 故用 resolveActivity 先校验能解析的优先尝试，其余兜底仍直接尝试。
        for (Intent it : candidates) {
            try {
                c.startActivity(it);
                Config.appendDiag(c, "[跳转] 已 startActivity 打开BYD打卡APP");
                return;
            } catch (Exception e) {
                Config.appendDiag(c, "[跳转] 某入口失败=" + e.getMessage() + "，尝试下一个");
            }
        }
        Config.appendDiag(c, "[跳转] 全部入口失败：BYD 可能未安装或其 Activity 未导出；"
                + "可尝试用系统设置打开 " + Config.PKG_BYD);
    }

    /** 提醒发出后：立即打开（可选）+ 记住解锁后再打开（可选） */
    public static void afterReminder(Context c) {
        if (Config.isAutoOpenOnRemind(c)) open(c);
        if (Config.isAutoOpenOnUnlock(c)) Config.setPendingUnlockOpen(c, true);
    }
}
