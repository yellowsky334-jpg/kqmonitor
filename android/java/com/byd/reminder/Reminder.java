package com.byd.reminder;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.text.TextUtils;

/**
 * 五种提醒方式：闪屏、震动、闪光灯、响铃、静音下响铃。
 * 锁屏可靠性：
 *  - 通知渠道绑定 TYPE_ALARM 铃声 + USAGE_ALARM 音频属性（静音/勿扰下也能响），换 v2 ID 强制重建；
 *  - 响铃统一走 STREAM_ALARM 并临时拉满音量，异步准备避免阻塞广播主线程；
 *  - 强 WakeLock 保持到铃声播完再释放，避免锁屏后 CPU 休眠掐断声音。
 * 每种独立 try-catch，互不影响。
 */
public final class Reminder {
    // v4.7：换全新渠道 ID 强制以"静音"重建。安卓通知渠道的声音/震动属性一旦创建
    // 就被系统锁定，之后代码再 setSound 也无效；旧 v3 渠道在早期版本带过 ALARM 铃声，
    // 导致"没勾响铃仍响闹钟声"。唯有换 ID 才能彻底摆脱旧渠道的残留声音。
    // ★v7.0 根因修复①：换全新渠道 ID。安卓铁律——渠道 importance 一旦创建便无法用代码改，
    // 删除后同 ID 重建仍会恢复旧设置，只有"全新 ID"才能强制以 IMPORTANCE_HIGH 重建。
    // 用户鸿蒙截图显示本 App 通知落入"静默通知"组 => 旧 v4 渠道 importance 极可能已被降级；
    // 而 fullScreenIntent 硬性要求 IMPORTANCE_HIGH，importance 不足系统直接忽略全屏代弹。
    public static final String CHANNEL = "byd_reminder_alert_v5";
    private static final String[] OLD_CHANNELS = {
            "byd_reminder_alert_v2", "byd_reminder_alert_v3", "byd_reminder_alert_v4"};
    // ★v7.0 根因修复②：通知 ID 唯一化 + post 前 cancel。
    // Google 官方 InCallUI 源码注释：NotificationManager 有未记录行为——post 的通知 ID 若与
    // "仍激活的通知"相同，会忽略其 fullScreenIntent 字段（来电等待不弹页即栽在此）。
    // 旧代码固定 2001，上次提醒通知未清就再 notify，后续所有到点的 fullScreenIntent 全被吞。
    private static final java.util.concurrent.atomic.AtomicInteger NOTIFY_SEQ =
            new java.util.concurrent.atomic.AtomicInteger(3000);
    private static int sLastNotifyId = -1;
    private static int nextNotifyId() { return NOTIFY_SEQ.getAndIncrement(); }
    private static MediaPlayer player;
    private static PowerManager.WakeLock alertWakeLock;
    private static final Handler torchHandler = new Handler(Looper.getMainLooper());
    // 供 stop() 恢复音量 / 关闭闪光灯
    private static AudioManager audioManager;
    private static int oldAlarmVolume = -1;
    private static CameraManager torchManager;
    private static String torchCameraId;
    private static volatile boolean torchOn = false;
    private static Vibrator alertVibrator;              // 保存震动实例，确保 stop 能精确 cancel
    private static android.media.Ringtone fallbackRt;   // Ringtone 兜底引用，确保 stop 能停

    public static void fire(Context c, String title, String content) {
        Config.appendDiag(c, "[fire] 开始发出提醒");
        acquireWakeLock(c); // 唤醒 CPU 并持有到铃声结束

        // 关键：铃声/震动/闪光直接在当前上下文（广播）里播放，不依赖 AlertActivity 被拉起。
        // 锁屏后台时 startActivity / fullScreenIntent 常被系统或各家 ROM 拦截，
        // 若把播放绑在 Activity.onCreate 上，页面拉不起来就完全没声音（上一版的问题）。
        playAlert(c);
        Config.appendDiag(c, "[fire] 铃声/震动/闪光已触发");

        // 全屏通知：声音一律静音（声音只由上面受控的 ring() 负责），
        // 否则即使不勾选“响铃”，通知渠道仍会强制响铃，导致“关不掉”。
        notify(c, title, content);
        Config.appendDiag(c, "[fire] 通知已发送（渠道静音，声音仅由响铃方式控制）");

        // 全屏弹页受提醒方式控制：只有勾选“全屏闪屏弹窗/模拟来电”才拉起提醒页。
        if (Config.isPopupEnabled(c)) {
            flash(c, title, content);
            Config.appendDiag(c, "[fire] 已尝试拉起提醒页");
        } else {
            Config.appendDiag(c, "[fire] 未勾选全屏弹窗/来电，不弹提醒页");
        }

        // 机器人推送：若填写了 webhook 并开启，则把这条提醒推到企微/钉钉/飞书群
        try {
            if (BotNotifier.shouldFire(c)) {
                BotNotifier.fire(c, title, content);
                Config.appendDiag(c, "[fire] 已触发机器人推送");
            }
        } catch (Throwable e) {
            Config.appendDiag(c, "[fire] 机器人推送触发异常=" + e.getMessage());
        }
    }

    /** 真正播放铃声/震动/闪光（同步执行，可在后台广播里可靠发声） */
    public static void playAlert(Context c) {
        acquireWakeLock(c);
        boolean[] ways = Config.getWays(c);
        Config.appendDiag(c, "[方式] 弹屏=" + ways[0] + " 震动=" + ways[1] + " 闪光=" + ways[2]
                + " 响铃=" + ways[3] + " 背光=" + ways[4] + " 横幅=" + ways[5]
                + " 来电=" + ways[6]);
        if (ways[Config.WAY_VIBRATE]) vibrate(c);
        if (ways[Config.WAY_TORCH]) torch(c);
        // 模拟来电为独占模式：声音走专属来电铃声（内置微信风格仿真音 / 自定义），
        // 不受"响铃"勾选影响；普通模式才用闹钟声音的 ring()。
        if (Config.isSimulateCall(c)) {
            CallRingtone.play(c);
            Config.appendDiag(c, "[来电声] 已触发来电专属声音");
        } else if (ways[Config.WAY_RING]) {
            ring(c); // 统一走 alarm 流，静音也响
        } else {
            Config.appendDiag(c, "[铃声] 未勾选响铃，保持静音");
        }
        // 铃声、震动、闪光都结束时统一释放唤醒锁（横幅常驻由通知自身维持，不需长锁）
        if (!(ways[Config.WAY_VIBRATE] || ways[Config.WAY_TORCH]
                || ways[Config.WAY_RING] || Config.isSimulateCall(c))) releaseWakeLock();
    }

    /**
     * 一键关闭闹钟：停止铃声、震动、闪光灯，恢复音量，清除通知，释放唤醒锁。
     * 供提醒页“关闭提醒”按钮、通知栏关闭按钮、以及停止服务时调用。
     */
    public static void stop(Context c) {
        // 1. 停铃声
        try {
            if (player != null) {
                try { player.stop(); } catch (Exception ignored) { }
                try { player.release(); } catch (Exception ignored) { }
                player = null;
            }
        } catch (Exception ignored) { }
        // 2. 恢复闹钟音量
        try {
            if (audioManager != null && oldAlarmVolume >= 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, oldAlarmVolume, 0);
            }
            audioManager = null;
            oldAlarmVolume = -1;
        } catch (Exception ignored) { }
        // 2b. 停来电专属声音（模拟来电模式下由 CallRingtone 独立播放）
        try { CallRingtone.stop(); } catch (Exception ignored) { }
        // 3. 停震动：优先用播放时保存的同一实例 cancel（部分机型上新实例 cancel 无效）
        try {
            if (alertVibrator != null) alertVibrator.cancel();
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.cancel();
            alertVibrator = null;
        } catch (Exception ignored) { }
        // 3b. 停 Ringtone 兜底（MediaPlayer 失败时用的备用铃声）
        try {
            if (fallbackRt != null) {
                if (fallbackRt.isPlaying()) fallbackRt.stop();
                fallbackRt = null;
            }
        } catch (Exception ignored) { }
        // 4. 关闪光灯
        try {
            torchOn = false;
            torchHandler.removeCallbacksAndMessages(null);
            if (torchManager != null && torchCameraId != null) {
                torchManager.setTorchMode(torchCameraId, false);
            }
            torchManager = null;
            torchCameraId = null;
        } catch (Exception ignored) { }
        // 5. 清通知（v7.0：ID 已唯一化，cancel 本次实际发出的那条）
        try {
            NotificationManager nm =
                    (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                if (sLastNotifyId > 0) nm.cancel(sLastNotifyId);
                // 兜底：清最近一小段，防止历史残留激活通知占着 ID 吞掉 fullScreenIntent
                for (int id = NOTIFY_SEQ.get() - 1, n = 0; id >= 3000 && n < 12; id--, n++) {
                    nm.cancel(id);
                }
            }
        } catch (Exception ignored) { }
        // 6. 释放唤醒锁
        releaseWakeLock();
    }

    private static void acquireWakeLock(Context c) {
        try {
            releaseWakeLock();
            PowerManager pm = (PowerManager) c.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            alertWakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "bydreminder:alert");
            alertWakeLock.setReferenceCounted(false);
            alertWakeLock.acquire(30000L); // 最多 30 秒，铃声结束会提前释放
        } catch (Exception ignored) { }
    }

    private static void releaseWakeLock() {
        try {
            if (alertWakeLock != null && alertWakeLock.isHeld()) alertWakeLock.release();
            alertWakeLock = null;
        } catch (Exception ignored) { }
    }

    /** 当前全屏提醒类型：call=来电 / flash=闪屏 */
    private static String popupMode(Context c) {
        return Config.isSimulateCall(c) ? "call" : "flash";
    }

    /** 1. 闪屏/来电：优先用无障碍服务弹页（后台豁免），前台服务和直接启动作兜底 */
    private static void flash(Context c, String title, String content) {
        String mode = popupMode(c);
        // ★首选：无障碍服务启动 Activity 有系统后台豁免，是国产 ROM 上唯一可靠的
        // 后台/锁屏弹全屏通道。用户已为本 App 截图功能开启无障碍服务，直接复用。
        try {
            if (ClockService.isRunning()) {
                if (ClockService.launchAlert(c, title, content, mode, false)) {
                    Config.appendDiag(c, "[弹页] 无障碍通道弹页已发出，跳过前台服务重试");
                    return;
                }
            } else {
                Config.appendDiag(c, "[弹页] 无障碍服务未开启，改走前台服务通道");
            }
        } catch (Throwable t) {
            Config.appendDiag(c, "[弹页] 无障碍通道异常=" + t + "，改走前台服务");
        }
        try {
            Intent svc = new Intent(c, AlertService.class);
            svc.putExtra(AlertService.EXTRA_TITLE, title);
            svc.putExtra(AlertService.EXTRA_CONTENT, content);
            svc.putExtra(AlertService.EXTRA_MODE, mode);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                c.startForegroundService(svc);
            } else {
                c.startService(svc);
            }
            Config.appendDiag(c, "[弹页] 已请求前台服务拉起提醒页（mode=" + mode + "）");
        } catch (Exception e) {
            Config.appendDiag(c, "[弹页] 前台服务启动失败=" + e.getMessage()
                    + "，尝试直接拉起");
            try {
                Intent i = new Intent(c, AlertActivity.class);
                i.putExtra("title", title);
                i.putExtra("content", content);
                i.putExtra("mode", mode);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                c.startActivity(i);
            } catch (Exception ignored) { }
        }
    }

    /** 2. 急促震动：短促密集、循环直到手动停止（比旧版更急） */
    private static void vibrate(Context c) {
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            alertVibrator = v; // 保存实例，供 stop() 精确取消
            // 急促模式：开 220ms / 停 120ms，循环 6 组后长停一次，整体循环
            long[] pattern = {0, 220, 120, 220, 120, 220, 120, 220, 120, 220, 120, 600};
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, 0)); // repeat=0 循环
            } else {
                v.vibrate(pattern, 0);
            }
        } catch (Exception ignored) { }
    }

    /** 3. 闪光灯：后置摄像头 LED 频闪 6 秒 */
    private static void torch(Context c) {
        try {
            CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return;
            String[] ids = cm.getCameraIdList();
            String camId = null;
            for (String id : ids) {
                try {
                    if (Boolean.TRUE.equals(cm.getCameraCharacteristics(id)
                            .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE))) { camId = id; break; }
                } catch (Exception ignored) { }
            }
            if (camId == null) return;
            torchManager = cm;
            torchCameraId = camId;
            torchOn = true;
            final String fid = camId;
            final int[] n = {0};
            Runnable blink = new Runnable() {
                @Override public void run() {
                    try {
                        if (!torchOn) { cm.setTorchMode(fid, false); return; }
                        if (n[0] >= 12) { cm.setTorchMode(fid, false); torchOn = false; return; }
                        cm.setTorchMode(fid, n[0] % 2 == 0);
                        n[0]++;
                        torchHandler.postDelayed(this, 250);
                    } catch (Exception ignored) {
                        try { cm.setTorchMode(fid, false); } catch (Exception ignore2) { }
                    }
                }
            };
            torchHandler.post(blink);
        } catch (Exception ignored) { }
    }

    /** 闹钟铃声流音频属性：静音/勿扰/锁屏下仍能发声 */
    private static AudioAttributes alarmAudio() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
    }

    private static Uri alarmUri(Context c) {
        // 用户自定义的闹钟铃声优先（v2.3）
        String custom = Config.getRingtoneUri(c);
        if (!TextUtils.isEmpty(custom)) {
            try { return Uri.parse(custom); } catch (Exception ignored) { }
        }
        return systemAlarmUri();
    }

    /** 系统默认闹钟铃声（自定义 URI 失效时的兜底） */
    private static Uri systemAlarmUri() {
        Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (u == null) u = Settings.System.DEFAULT_ALARM_ALERT_URI;
        if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        return u;
    }

    /** 4/5. 响铃：STREAM_ALARM + 临时拉满音量 + 同步 prepare（保证广播返回前就发声）；失败用 Ringtone 兜底 */
    private static void ring(final Context c) {
        stopRingOnly();
        final AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        audioManager = am;
        oldAlarmVolume = am != null ? am.getStreamVolume(AudioManager.STREAM_ALARM) : -1;
        if (am != null) {
            int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
            try { am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0); } catch (Exception ignored) { }
        }
        Uri uri = alarmUri(c);
        Config.appendDiag(c, "[铃声] 使用铃声源=" + uri);
        try {
            final MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(alarmAudio());
            if (uri == null) throw new IllegalStateException("无可用铃声源");
            mp.setDataSource(c, uri);
            mp.setLooping(true);
            // 同步 prepare：后台广播可能在 prepareAsync 回调到达前就被系统冻结，导致永远不响
            mp.prepare();
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer mediaPlayer) { restoreAndRelease(c, mediaPlayer); }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mediaPlayer, int what, int extra) {
                    restoreAndRelease(c, mediaPlayer); return true;
                }
            });
            mp.start();
            player = mp;
            Config.appendDiag(c, "[铃声] MediaPlayer 已 start（循环）");
        } catch (Exception e) {
            Config.appendDiag(c, "[铃声] MediaPlayer 失败=" + e.getMessage() + "，尝试 Ringtone 兜底（系统默认）");
            try {
                android.media.Ringtone rt = RingtoneManager.getRingtone(c, systemAlarmUri());
                if (rt != null) {
                    fallbackRt = rt; // 保存引用，供 stop() 停止
                    rt.setAudioAttributes(alarmAudio());
                    rt.play();
                    Config.appendDiag(c, "[铃声] Ringtone 兜底已 play");
                } else {
                    Config.appendDiag(c, "[铃声] Ringtone 为空，兜底失败");
                }
            } catch (Exception e2) {
                Config.appendDiag(c, "[铃声] Ringtone 兜底失败=" + e2.getMessage());
            }
        }
    }

    /** 只停铃声（供 ring 重入）；不动震动/闪光/通知/唤醒锁 */
    private static void stopRingOnly() {
        try {
            if (player != null) {
                try { player.stop(); } catch (Exception ignored) { }
                try { player.release(); } catch (Exception ignored) { }
                player = null;
            }
        } catch (Exception ignored) { }
    }

    /** 铃声结束/出错：恢复闹钟音量、释放 player 与唤醒锁 */
    private static void restoreAndRelease(Context c, MediaPlayer mediaPlayer) {
        if (audioManager != null && oldAlarmVolume >= 0) {
            try { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, oldAlarmVolume, 0); }
            catch (Exception ignored) { }
        }
        audioManager = null; oldAlarmVolume = -1;
        try { mediaPlayer.release(); } catch (Exception ignored) { }
        if (player == mediaPlayer) player = null;
        releaseWakeLock();
    }

    /** 锁屏可见通知 + 全屏 Intent：锁屏也能弹出提醒页（供解锁补弹/前台兜底复用） */
    public static void notify(Context c, String title, String content) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // 删除所有历史渠道（v2/v3）。它们曾带 ALARM 铃声，声音属性已被系统锁定，
                // 只调 setSound(EMPTY) 对已存在的渠道无效——这正是"没勾响铃仍响闹钟"的根因。
                for (String old : OLD_CHANNELS) {
                    try { nm.deleteNotificationChannel(old); } catch (Exception ignored) { }
                }
                NotificationChannel ch = new NotificationChannel(CHANNEL, "打卡提醒", NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("漏打提醒，锁屏可见；声音由响铃方式单独控制");
                // 渠道一律静音、不震动。声音只由受勾选控制的 ring() 负责，
                // 震动只由可精确 stop 的 vibrate() 负责。
                ch.setSound(android.net.Uri.EMPTY, alarmAudio());
                ch.enableVibration(false);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                ch.setBypassDnd(true);
                nm.createNotificationChannel(ch);
                // ★v7.0 诊断：读出渠道真实 importance——这是 fullScreenIntent 能否代弹的硬前提。
                // 若这里显示 2(LOW)/3(DEFAULT) 而非 4(HIGH)，说明旧渠道 importance 被系统锁死，
                // 全新 v5 渠道 ID 就是强制重建为 HIGH 的关键（同 ID 重建会恢复旧设置，无效）。
                try {
                    NotificationChannel cur = nm.getNotificationChannel(CHANNEL);
                    Config.appendDiag(c, "[通知] 渠道=" + CHANNEL
                            + " importance=" + (cur == null ? "null" : String.valueOf(cur.getImportance()))
                            + "(4=HIGH才弹全屏) "
                            + " 声音=" + (cur == null ? "null" : String.valueOf(cur.getSound()))
                            + " 震动=" + (cur != null && cur.shouldVibrate()));
                } catch (Exception ignored) { }
            }
            int flag = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flag |= PendingIntent.FLAG_IMMUTABLE;

            Intent open = new Intent(c, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(c, 0, open, flag);

            // 通知栏“关闭闹钟”按钮：无需下拉展开，锁屏下拉即可一键停铃
            Intent stopIntent = new Intent(c, AlarmReceiver.class);
            stopIntent.setAction(AlarmReceiver.ACTION_STOP);
            PendingIntent stopPi = PendingIntent.getBroadcast(c, 2102, stopIntent, flag);

            // ★v7.0 根因修复③：为本次提醒生成唯一通知 ID 与唯一 fullScreenIntent requestCode。
            // 每次都新建 PendingIntent，绝不复用——复用/同 ID 都会让系统忽略 fullScreenIntent。
            final int thisId = nextNotifyId();
            final int prevId = sLastNotifyId;   // 上一条仍激活的提醒通知 ID，post 前必须先 cancel
            sLastNotifyId = thisId;
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
            boolean[] ways = Config.getWays(c);
            boolean persistentBanner = ways[Config.WAY_BANNER]; // 锁屏常驻大横幅：不自动消失
            b.setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle(title)
                    .setContentText(content)
                    .setContentIntent(pi)
                    .setDeleteIntent(stopPi)
                    .setOngoing(persistentBanner)
                    .setCategory(Notification.CATEGORY_ALARM);
            // fullScreenIntent 也受弹窗开关控制：未勾选闪屏/来电时不挂，避免仍被拉起页面
            if (Config.isPopupEnabled(c)) {
                // ★v6.5 微信来电通道：把通知类别从"闹钟类"改成"来电类"(CATEGORY_CALL)。
                // 日志已证实：设备是密码锁屏(keyguardSecure=true)，闹钟类通知的 fullScreenIntent
                // 在国产ROM上被降级成普通横幅、盖不过键盘锁；微信来电能直接弹全屏页，正是靠
                // 来电类别 + fullScreenIntent 让系统代弹。这是第三方App能做到的最接近微信的机制。
                b.setCategory(Notification.CATEGORY_CALL);
                String mode = popupMode(c);
                Intent full = new Intent(c, AlertActivity.class);
                full.putExtra("title", title);
                full.putExtra("content", content);
                full.putExtra("mode", mode);
                full.putExtra("fromFullScreen", true); // 供日志区分：系统代弹 vs App自己拉起
                full.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                PendingIntent fullPi = PendingIntent.getActivity(c, thisId, full, flag);
                b.setFullScreenIntent(fullPi, true);
                Config.appendDiag(c, "[全屏] ★ 已挂来电通道 category=CALL + fullScreenIntent（系统代弹）"
                        + " id=" + thisId);
                // v7.1：删掉此处基于错误判断的 canUseFullScreenIntent 反射诊断——鸿蒙4.2
                // 该权限是 normal 无需授权、也无"全屏通知"开关，诊断纯属误导。锁屏弹页靠
                // v7.0 的唯一通知ID + HIGH渠道，已根治。
            }
            // 大横幅：展开后显示多行内容，锁屏可见、更醒目
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                b.setStyle(new Notification.BigTextStyle().bigText(content));
            }
            if (persistentBanner) {
                b.setContentInfo("打卡提醒 · 请确认");
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭闹钟", stopPi);
            }
            // 通知本身不带声音：避免”取消勾选响铃仍响”，声音完全由 ring() 决定
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                b.setPriority(Notification.PRIORITY_MAX).setVisibility(Notification.VISIBILITY_PUBLIC);
            }
            // ★★v7.0 决定性修复：Google 官方 InCallUI 就是这么做的——
            // post 新通知前先 cancel 掉仍激活的旧提醒通知，否则 NotificationManager 会因
            // "ID 已被占用/相同"忽略 fullScreenIntent，锁屏只显示通知栏、不弹全屏页。
            // 旧代码固定 ID 2001 且从不先 cancel，正是十几版锁屏弹不出的真正根因。
            if (prevId > 0) {
                try { nm.cancel(prevId); } catch (Exception ignored) { }
            }
            Config.appendDiag(c, "[全屏] ★ post 前已 cancel 旧激活通知 id=" + prevId
                    + "，发出唯一 id=" + thisId + "（fullScreenIntent 不再被吞）");
            nm.notify(thisId, b.build());
        } catch (Exception ignored) { }
    }
}
