package com.byd.reminder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 短暂前台服务：专门用来在锁屏/后台时把全屏提醒页拉起来。
 * 普通 BroadcastReceiver 直接 startActivity 在 Android 10+ 会被后台启动限制拦截；
 * 前台服务拥有后台启动豁免，是"锁屏也能弹全屏页"的可靠手段（来电类 App 同款做法）。
 * 拉起页面后即自行停止。
 */
public class AlertService extends Service {
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_CONTENT = "content";
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_FROM_UNLOCK = "fromUnlock";
    private static final String CHANNEL = "byd_reminder_launch";
    private static final int NOTIFY_ID = 2103;

    private final Handler h = new Handler(Looper.getMainLooper());

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        // 先把自己提升为前台服务，取得后台启动 Activity 的豁免
        startForegroundCompat();
        final String title = intent != null ? intent.getStringExtra(EXTRA_TITLE) : null;
        final String content = intent != null ? intent.getStringExtra(EXTRA_CONTENT) : null;
        final String mode = intent != null ? intent.getStringExtra(EXTRA_MODE) : null;
        final boolean fromUnlock = intent != null && intent.getBooleanExtra(EXTRA_FROM_UNLOCK, false);

        // ★v5.9 关键修复：很多 ROM 在 startForeground 后"立即"startActivity 会被静默拦截
        // （日志表现为只有 [弹页] 已请求、却没有 [页面] 已显示）。来电类 App 的可靠做法是
        // 给前台通知一点时间被系统确认，再分多次延迟重试拉起。任一次成功即可，Activity
        // 用 SINGLE_TOP 复用，不会重复创建；onCreate 里写 [页面] 日志可作为成功判据。
        final long[] delays = {0L, 400L, 1200L, 2500L};
        final int[] attempt = {0};
        Runnable tryLaunch = new Runnable() {
            @Override public void run() {
                attempt[0]++;
                // ★首选无障碍服务通道（系统后台豁免）——普通前台服务 startActivity 在部分
                // 定制 ROM 上即使多了前台通知仍被拦，而无障碍服务是系统绑定服务、豁免后台限制。
                boolean okA11y = false;
                try {
                    if (ClockService.isRunning()) {
                        okA11y = ClockService.launchAlert(AlertService.this, title, content,
                                mode, fromUnlock);
                    }
                } catch (Throwable ignored) { }
                try {
                    if (!okA11y) {
                        // 重试前再确保前台状态（部分 ROM 首次 startForeground 未生效）
                        startForegroundCompat();
                        Intent a = new Intent(AlertService.this, AlertActivity.class);
                        a.putExtra("title", title != null ? title : "打卡提醒");
                        a.putExtra("content", content != null ? content : "");
                        if (mode != null) a.putExtra("mode", mode);
                        a.putExtra("fromUnlock", fromUnlock);
                        a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        startActivity(a);
                    }
                    Config.appendDiag(AlertService.this,
                            "[弹页] 第" + attempt[0] + "次请求拉起提醒页（"
                                    + (okA11y ? "无障碍通道" : "前台服务") + "，mode=" + mode + "）");
                } catch (Throwable t) {
                    Config.appendDiag(AlertService.this,
                            "[弹页] 第" + attempt[0] + "次拉起失败=" + t.getMessage());
                }
                if (attempt[0] < delays.length) {
                    h.postDelayed(this, delays[attempt[0]]);
                } else {
                    // 最后一次给足时间后停止服务。不提前 stopSelf，否则 retries 时服务已死。
                    try { stopForeground(true); } catch (Exception ignored) { }
                    stopSelf(startId);
                }
            }
        };
        h.post(tryLaunch);
        return START_NOT_STICKY;
    }

    private void startForegroundCompat() {
        try {
            NotificationManager nm =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL, "提醒弹窗", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("用于在锁屏时拉起全屏提醒页");
                nm.createNotificationChannel(ch);
            }
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle("打卡提醒")
                    .setContentText("正在显示提醒…")
                    .setOngoing(true);
            if (Build.VERSION.SDK_INT >= 34) {
                // Android 14 起前台服务必须声明类型，否则 startForeground 抛异常、
                // 失去后台启动豁免 → 锁屏时全屏页拉不起来（只响铃不弹页）
                try {
                    startForeground(NOTIFY_ID, b.build(),
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                    return;
                } catch (Exception ignored) { }
            }
            startForeground(NOTIFY_ID, b.build());
        } catch (Exception ignored) { }
    }

    @Override public void onCreate() { super.onCreate(); }

    @Override public void onDestroy() {
        try { stopForeground(true); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
