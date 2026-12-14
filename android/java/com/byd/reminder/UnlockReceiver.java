package com.byd.reminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;

/**
 * 解锁后：
 *  1) 若之前有提醒发出且用户还没确认（锁屏/通话/闹钟冲突时没点到），弹出红色提醒页，
 *     用户可“关闭提醒”或“关闭并打开打卡APP”——避免提醒被系统界面压住后彻底找不到。
 *  2) 兼容旧配置：若只置了“解锁自动打开BYD”标记则直接拉起 BYD。
 */
public class UnlockReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        if (intent == null || !Intent.ACTION_USER_PRESENT.equals(intent.getAction())) return;
        if (!Config.isServiceEnabled(c)) return;

        // 有新提醒待确认：解锁后弹页（若开关允许）
        if (Config.hasPendingAlert(c) && Config.isUnlockAlert(c)) {
            // 通话/来电中暂缓：系统来电界面优先级最高，此时弹页必被压住。
            // 保留标记，等通话结束用户再次解锁时补弹，避免标记被消费导致提醒彻底丢失。
            if (isInCall(c)) {
                Config.appendDiag(c, "[解锁] 通话中，暂缓补弹，保留待确认标记");
                return;
            }

            Config.consumePendingAlert(c);
            Config.appendDiag(c, "[解锁] 弹出待确认提醒页");
            String mode = Config.isSimulateCall(c) ? "call" : "flash";
            // ★首选：无障碍服务启动（系统后台豁免，国产 ROM 上解锁弹页可靠通道）
            boolean launchedByA11y = false;
            try {
                launchedByA11y = ClockService.launchAlert(c, "打卡提醒",
                        "刚才有一次打卡提醒，请确认是否已打卡。", mode, true);
            } catch (Throwable ignored) { }
            // 兜底：发带 fullScreenIntent 的高优先级通知 + 前台服务，由系统代劳弹页
            if (!launchedByA11y) {
                try {
                    Reminder.notify(c, "打卡提醒", "刚才有一次打卡提醒，请确认是否已打卡。");
                    Config.appendDiag(c, "[解锁] 已发全屏通知兜底弹页");
                } catch (Exception e) {
                    Config.appendDiag(c, "[解锁] 全屏通知兜底失败=" + e.getMessage());
                }
                Intent svc = new Intent(c, AlertService.class);
                svc.putExtra(AlertService.EXTRA_TITLE, "打卡提醒");
                svc.putExtra(AlertService.EXTRA_CONTENT, "刚才有一次打卡提醒，请确认是否已打卡。");
                svc.putExtra(AlertService.EXTRA_MODE, mode);
                svc.putExtra(AlertService.EXTRA_FROM_UNLOCK, true);
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
                        c.startForegroundService(svc);
                    else c.startService(svc);
                } catch (Throwable ignored) { }
            }
            // 补弹时重新响铃/震动一次：冲突时原铃声很可能被系统闹钟/来电盖住，
            // 用户只听到系统声音。这里重新触发受控铃声，保证提醒明确可感。
            try { Reminder.playAlert(c); } catch (Exception ignored) { }
        }

        // 旧配置：解锁自动打开 BYD
        if (Config.consumePendingUnlockOpen(c)) AppLauncher.open(c);
    }

    /** 是否处于通话/来电中（用音频模式判断，无需电话权限） */
    private static boolean isInCall(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            int mode = am.getMode();
            return mode == AudioManager.MODE_IN_CALL
                    || mode == AudioManager.MODE_IN_COMMUNICATION;
        } catch (Exception e) { return false; }
    }
}
