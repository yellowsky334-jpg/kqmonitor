package com.byd.reminder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.List;

/**
 * 前台保活服务：显示常驻通知，启动/停止时管理闹钟。
 *
 * <p>v4.1 起新增 ACTION_SYNC：到点提醒需要查询接口时，把网络查询放进本前台服务执行。
 * 前台服务进程优先级高、且在 Doze 下拥有网络豁免；再配合 WakeLock，
 * 保证锁屏到点也能真正拿到今日打卡数据，而不是在广播的裸线程里被系统冻结/杀死。</p>
 */
public class MonitorService extends Service {
    private static final String CHANNEL = "byd_reminder_keep";
    public static final String ACTION_SYNC = "com.byd.reminder.SYNC";
    public static final String EXTRA_WINDOW_ID = "windowId";
    public static final String EXTRA_FROM_ALARM = "fromAlarm";

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_SYNC.equals(intent.getAction())) {
            // 接口模式到点同步：必须先前台化，拿到 Doze 网络豁免与前台进程优先级
            startForegroundCompat();
            final String wid = intent.getStringExtra(EXTRA_WINDOW_ID);
            final boolean fromAlarm = intent.getBooleanExtra(EXTRA_FROM_ALARM, false);
            syncThenCheck(wid, fromAlarm);
            return START_STICKY;
        }

        // 支持隐藏常驻通知：关闭后服务仍运行，但状态栏不显示
        if (Config.isPersistentNotification(this)) startForegroundCompat();
        else {
            try { stopForeground(true); } catch (Exception ignored) { }
        }
        return START_STICKY;
    }

    /**
     * 前台服务内同步查询今日打卡并写入，随后做缺卡判定。
     * WakeLock 保证查询期间 CPU 不休眠；查询失败沿用已记录数据，判定照常进行。
     */
    private void syncThenCheck(final String windowId, final boolean fromAlarm) {
        final Context app = getApplicationContext();
        final PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = null;
        try {
            if (pm != null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "byd_reminder:att_sync");
                wl.acquire(30000L); // 最多 30 秒，异常也能自动释放
            }
        } catch (Exception ignored) { }
        final PowerManager.WakeLock wakeLock = wl;

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    // 复用同步调度：查询 + 写入 + token 回写
                    AttendanceSync.syncBlocking(app);
                    Config.appendDiag(app, "[接口] 到点同步完成（前台服务），开始缺卡判定");
                    PunchChecker.check(app, windowId == null ? "morning" : windowId, fromAlarm);
                } catch (Throwable t) {
                    Config.appendDiag(app, "[接口] 到点同步异常=" + t.getMessage());
                    // 即便查询异常，也基于已有记录判定，避免漏提醒
                    try { PunchChecker.check(app, windowId == null ? "morning" : windowId, fromAlarm); }
                    catch (Throwable ignored) { }
                } finally {
                    if (wakeLock != null && wakeLock.isHeld()) {
                        try { wakeLock.release(); } catch (Exception ignored) { }
                    }
                    // 若用户关闭了常驻通知，同步完成后撤掉临时前台通知
                    if (!Config.isPersistentNotification(app)) {
                        try { stopForeground(true); } catch (Exception ignored) { }
                    }
                }
            }
        }, "monitor-sync").start();
    }

    private void startForegroundCompat() {
        try {
            createChannel(this);
            startForeground(NOTIFY_ID, buildNotification(this));
        } catch (Exception ignored) { }
    }

    private static final int NOTIFY_ID = 1001;

    private static void createChannel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "后台保活", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("打卡提醒后台服务运行中");
            nm.createNotificationChannel(ch);
        }
    }

    /** 构造常驻通知：标题显示今日进度 x/x，副文案显示一天需打卡次数（随卡数量动态变化） */
    private static Notification buildNotification(Context c) {
        Intent open = new Intent(c, MainActivity.class);
        int flag = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(c, 1, open, flag);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
        int perDay = Config.getEnabledWindowCount(c);
        b.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("今日已打卡 " + Config.getTodayProgress(c))
                .setContentText("一天" + perDay + "次卡，身体棒棒哒~")
                .setContentIntent(pi)
                .setOngoing(true);
        return b.build();
    }

    /**
     * 班次增删改后刷新常驻通知，避免通知标题/文案停留在旧值（如删卡后仍显示 3/4）。
     * 仅当服务启用且常驻通知开启时刷新；否则不动，避免出现本不该显示的通知。
     */
    public static void refreshPersistentNotification(Context c) {
        try {
            if (!Config.isServiceEnabled(c) || !Config.isPersistentNotification(c)) return;
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            createChannel(c);
            nm.notify(NOTIFY_ID, buildNotification(c));
        } catch (Exception ignored) { }
    }

    /**
     * 动态注册解锁广播：Android 8.0 起，Manifest 静态注册的隐式广播（USER_PRESENT /
     * SCREEN_ON）不再派发，导致解锁补弹从未真正触发——这正是"解锁不弹页"的根因。
     * 前台服务常驻时动态注册不受此限制，收到后转发给 UnlockReceiver 的同一套补弹逻辑。
     */
    private BroadcastReceiver unlockRelay = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            try {
                Config.appendDiag(context, "[解锁] 前台服务动态捕获屏幕唤醒=" + intent.getAction());
                Intent explicit = new Intent(context, UnlockReceiver.class);
                explicit.setAction(Intent.ACTION_USER_PRESENT);
                context.sendBroadcast(explicit);
            } catch (Throwable ignored) { }
        }
    };
    private boolean unlockRelayRegistered = false;

    private void registerUnlockRelay() {
        if (unlockRelayRegistered) return;
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_USER_PRESENT);
            f.addAction(Intent.ACTION_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(unlockRelay, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(unlockRelay, f);
            }
            unlockRelayRegistered = true;
            Config.appendDiag(this, "[解锁] 前台服务已动态注册解锁广播");
        } catch (Throwable t) {
            Config.appendDiag(this, "[解锁] 动态注册失败=" + t.getMessage());
        }
    }

    // ---- v5.7：实时时钟轮询兜底 ----
    // 背景：部分设备/ROM 上 setAlarmClock 到点不触发（用户反馈 v3.8 能弹、新版自检也不弹），
    // 仅靠系统闹钟会漏提醒。常驻前台服务里用 15 秒一次的轮询检测"当前时间是否已过提醒点且
    // 该窗口今天尚未提醒"，命中即直接走缺卡判定发出提醒，彻底绕开不可靠的闹钟广播。
    private final android.os.Handler tickHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            try { pollDueWindows(); } catch (Throwable ignored) { }
            try { tickHandler.postDelayed(this, 15000L); } catch (Throwable ignored) { }
        }
    };

    private void pollDueWindows() {
        final Context app = getApplicationContext();
        if (!Config.isServiceEnabled(app)) return;
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int now = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
        int checked = 0;
        for (Config.Window w : Config.loadWindows(app)) {
            if (!w.enabled) continue;
            checked++;
            int remind = Scheduler.remindMin(w);
            int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
            int lower = Math.min(s, remind);

            // ★v5.8 根因修复：旧版用 wasNotified 去重，而它是"判定过就写"（已打卡、
            // 区间外、节假日都会写），用户白天测试一次后标记残留，导致当天真实到点时
            // 这里一句 continue 直接吞掉，连判定都不进——日志里 [到点]/[fire] 全无正是此因。
            // 现在去重只看 wasFiredToday（真正响过铃才写），判定过但未响的照样进入判定。
            if (Config.wasFiredToday(app, w.id)) {
                Config.appendDiag(app, "[轮询兜底] " + w.name + " 今日已真正响过铃，跳过（防重复）");
                continue;
            }
            // 不在有效区间：只记录，不写任何"今日已提醒"标记（否则又会把真实到点吞掉）
            if (now < lower || now > e + 20) {
                Config.appendDiag(app, "[轮询兜底] " + w.name + " 提醒点 "
                        + Scheduler.minToHms(remind) + "，当前 " + Scheduler.minToHms(now)
                        + " 不在有效区间 " + Scheduler.minToHms(lower) + "~"
                        + Scheduler.minToHms(e + 20) + "，不判定（不写标记）");
                continue;
            }
            // 节假日：本就不提醒，不写 fired 标记；写 notified 仅用于其它链路去重，不影响这里
            if (Config.isSkipHoliday(app) && HolidayChecker.checkToday().rest) {
                Config.appendDiag(app, "[轮询兜底] " + w.name + " 节假日跳过，不判定");
                continue;
            }
            Config.appendDiag(app, "[轮询兜底] ★ " + w.name + " 提醒点 "
                    + Scheduler.minToHms(remind) + " 已到（当前 " + Scheduler.minToHms(now)
                    + "），且今日未响过铃，进入缺卡判定");
            PunchChecker.check(app, w.id, true);
        }
        if (checked == 0) Config.appendDiag(app, "[轮询兜底] 无启用窗口");
    }

    @Override public void onCreate() {
        super.onCreate();
        Scheduler.scheduleAll(this);
        registerUnlockRelay();
        // v5.7：启动轮询兜底（15 秒一次），避免闹钟不触发导致到点漏提醒
        try { tickHandler.postDelayed(tickRunnable, 10000L); } catch (Throwable ignored) { }
    }

    @Override public void onDestroy() {
        if (unlockRelayRegistered) {
            try { unregisterReceiver(unlockRelay); } catch (Throwable ignored) { }
            unlockRelayRegistered = false;
        }
        try { tickHandler.removeCallbacks(tickRunnable); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
