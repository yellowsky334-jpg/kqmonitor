package com.byd.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.Calendar;
import java.util.Locale;

/**
 * 到点触发：只基于已记录的今日打卡时间判断班次是否缺卡，不拉起 BYD App。
 */
public class AlarmReceiver extends BroadcastReceiver {
    private static String minToHmsNow() {
        Calendar c = Calendar.getInstance();
        return String.format(Locale.CHINA, "%02d:%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    public static final String ACTION_ALARM = "com.byd.reminder.ALARM";
    public static final String ACTION_CHECK = "com.byd.reminder.CHECK";
    public static final String ACTION_TEST = "com.byd.reminder.TEST";
    public static final String ACTION_STOP = "com.byd.reminder.STOP";
    public static final String ACTION_CATCHUP = "com.byd.reminder.CATCHUP"; // v5.6 当天一次性补发

    @Override public void onReceive(Context c, Intent intent) {
        String action = intent == null ? "" : intent.getAction();

        // 一键关闭闹钟：停铃声/震动/闪光灯、清通知（通知按钮或划走通知触发）
        if (ACTION_STOP.equals(action)) {
            Reminder.stop(c.getApplicationContext());
            return;
        }

        // 锁屏测试：走与真实到点完全相同的系统闹钟链路，直接发一条提醒
        if (ACTION_TEST.equals(action)) {
            Config.appendDiag(c, "[锁屏测试] ★ 系统闹钟广播已到达（这一步出现=闹钟触发正常）");
            Config.setLastLog(c, "[锁屏测试] 系统闹钟已触发，正在发出提醒");
            Reminder.fire(c.getApplicationContext(), "打卡提醒 · 锁屏测试",
                    "若能听到铃声并看到提醒页，说明锁屏提醒链路正常。");
            return;
        }

        String windowId = intent == null ? null : intent.getStringExtra("windowId");
        if (windowId == null) windowId = "morning";

        boolean catchup = ACTION_CATCHUP.equals(action); // v5.6 当天补发
        if (!ACTION_ALARM.equals(action) && !ACTION_CHECK.equals(action) && !catchup) return;

        // 用户已关闭提醒：残留到点广播不得重注册闹钟、不得提醒，防止“关了又响”
        if (!Config.isServiceEnabled(c)) {
            Config.setLastLog(c, "提醒已关闭，忽略残留到点广播");
            return;
        }

        // 重新注册下一次闹钟（保证循环）
        if (ACTION_ALARM.equals(action)) {
            Config.appendDiag(c, "[闹钟] ★ 到点广播已到达（" + minToHmsNow()
                    + "），进入缺卡判定。这一步出现=系统闹钟触发正常");
            Scheduler.scheduleAll(c);
        } else if (catchup) {
            Config.appendDiag(c, "[闹钟] ★ 当天补发广播已到达（" + minToHmsNow()
                    + "），进入缺卡判定。这一步出现=临近补发链路正常");
            // 补发已一次性执行，重排闹钟时 wasCatchupScheduled 会阻止再次补发，只会顺延明天
            Scheduler.scheduleAll(c);
        }

        // 基于已记录到的今日打卡时间判断该班次是否缺卡；不拉起 BYD App
        // 闹钟触发给 15 分钟 Doze 延迟宽限，手动检测不宽限
        final boolean fromAlarm = ACTION_ALARM.equals(action) || catchup;
        final Context app = c.getApplicationContext();

        if (AttendanceSync.needed(app)) {
            // 接口模式：把查询放进前台服务执行——前台进程优先级 + Doze 网络豁免 + WakeLock，
            // 才能保证锁屏到点也真正拿到今日打卡数据。广播里起裸线程会在进程降级后被冻结/杀死。
            Config.appendDiag(app, "[接口] 到点触发，交由前台服务同步查询");
            try {
                Intent svc = new Intent(app, MonitorService.class);
                svc.setAction(MonitorService.ACTION_SYNC);
                svc.putExtra(MonitorService.EXTRA_WINDOW_ID, windowId);
                svc.putExtra(MonitorService.EXTRA_FROM_ALARM, fromAlarm);
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    c.startForegroundService(svc);
                } else {
                    c.startService(svc);
                }
            } catch (Throwable t) {
                // 前台服务启动失败兜底：直接在广播线程判定（沿用已记录数据）
                Config.appendDiag(app, "[接口] 前台服务启动失败=" + t.getMessage() + "，用已记录数据判定");
                PunchChecker.check(app, windowId, fromAlarm);
            }
        } else {
            // 无障碍模式：直接基于读屏记录判定
            PunchChecker.check(app, windowId, fromAlarm);
            // 保活服务（仅用于闹钟/通知，不负责打开 BYD）
            try {
                Intent svc = new Intent(c, MonitorService.class);
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    c.startForegroundService(svc);
                } else {
                    c.startService(svc);
                }
            } catch (Exception ignored) { }
        }
    }
}
