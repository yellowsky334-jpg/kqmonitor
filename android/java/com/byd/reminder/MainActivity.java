package com.byd.reminder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 主界面：明亮有活力的可视化设计。
 * 首屏 Hero 突出今日打卡进度；今日明细附带清除；
 * 状态卡把"无障碍 + 电池白名单"两项前置配置放一起并做门控；
 * 班次卡片化，每个班次可独立配置提醒时机（结束前/开始后 N 分钟）。
 */
public class MainActivity extends Activity {

    private static final int DEFAULT_OFFSET = 5;
    private static final int REQ_PICK_RINGTONE = 2001;
    private static final int REQ_PICK_CALL_SYSTEM = 2002; // 来电声音-系统铃声
    private static final int REQ_PICK_CALL_FILE = 2003;   // 来电声音-本地音频文件
    private static final int REQ_SCREEN_CAPTURE = 3001;   // MediaProjection 截屏授权

    private List<Config.Window> windows;
    private LinearLayout rootView;
    private Switch[] winSwitches;
    private TextView[] winTimeLabels;
    private TextView[] winRemindLabels;
    private CheckBox[] wayBoxes;
    /** v1.9：来电独占联动期间抑制 onCheckedChanged，避免 setChecked 递归触发 */
    private boolean applyingWayExclusive = false;
    private Switch swPersistent, swAutoRemind, swAutoUnlock, swUnlockAlert, swSkipHoliday;
    private TextView tvFlashEffect;
    private TextView tvHolidayHint;
    /** 更新提示：每次"打开App"只提示一次，避免前台重建/切屏反复打扰；退出前台后清零可再次提示 */
    private boolean updatePromptedThisForeground = false;
    private static final long UPDATE_CHECK_COOLDOWN_MS = 1500L; // 同一次前台内查新最小间隔，防抖
    private long lastUpdateCheckMs = 0L;
    /** 接口模式：打卡后切回 App 自动同步一次，冷却避免切屏反复请求 */
    private static final long SYNC_ON_RESUME_COOLDOWN_MS = 20000L;
    private long lastResumeSyncMs = 0L;

    /** 隐藏入口：连点顶部「毛概打卡助手」10 下（每下间隔≤0.5s）打开真实打卡流程页 */
    private int demoTapCount = 0;
    private long lastDemoTapMs = 0L;
    private static final int DEMO_TAP_REQUIRED = 10;
    private static final long DEMO_TAP_INTERVAL_MS = 500L;

    /**
     * 隐藏入口：连点顶部标题 10 下，每下间隔不超过 0.5 秒才计数；
     * 中断或超时即清零，必须连续且恰好满足条件才打开真实打卡流程。
     */
    private void onDemoTitleTap() {
        long now = System.currentTimeMillis();
        if (now - lastDemoTapMs > DEMO_TAP_INTERVAL_MS) {
            demoTapCount = 0; // 间隔超时，重新开始计数
        }
        lastDemoTapMs = now;
        demoTapCount++;
        if (demoTapCount >= DEMO_TAP_REQUIRED) {
            demoTapCount = 0;
            lastDemoTapMs = 0L;
            try {
                startActivity(new Intent(this, PunchPhotoActivity.class));
                overridePendingTransition(R.anim.slide_in_bottom, R.anim.slide_out_bottom);
            } catch (Throwable t) {
                toast("无法打开打卡页");
            }
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        windows = Config.loadWindows(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiTokens.BACKGROUND);
        scroll.setFillViewport(true);
        rootView = cardContainer();
        scroll.addView(rootView, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        // 顶层兜底：即便 buildUI 内部发生任何未预料的运行时异常，也绝不让 App 打不开。
        // 这是防止"启动崩溃=生产事故"的最后一道防线：坏卡片最多显示不全，App 仍能进。
        try {
            buildUI(rootView);
        } catch (Throwable fatal) {
            Config.appendDiag(this, "[启动] buildUI 顶层异常=" + fatal
                    + "，已兜底保证 App 可打开");
            rootView.removeAllViews();
            TextView err = new TextView(this);
            err.setText("界面加载遇到异常，但 App 仍可运行。\n请点「测试诊断日志」查看 [启动] 条目并反馈。");
            err.setTextColor(UiTokens.MUTED_FG);
            err.setPadding(UiTokens.dp(this, 20), UiTokens.dp(this, 20),
                    UiTokens.dp(this, 20), UiTokens.dp(this, 20));
            rootView.addView(err);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }
        // 更新检查统一放到 onResume：冷启动与“从后台回到前台”都会触发，真正做到每次打开 App 都查
    }

    /**
     * 每次打开 App（冷启动或从后台回到前台）静默检查新版本，有新版则提示。
     * 检查在后台线程进行，失败无提示不影响使用；同一次前台内只提示一次，退出到后台后重置可再次提示。
     */
    private void checkForUpdate() {
        // 本次前台已提示过，不再重复打扰
        if (updatePromptedThisForeground) return;
        // 防抖：避免 onResume 因权限弹窗/切屏短时间内多次回调导致重复请求
        long now = System.currentTimeMillis();
        if (now - lastUpdateCheckMs < UPDATE_CHECK_COOLDOWN_MS) return;
        lastUpdateCheckMs = now;
        try {
            Config.appendDiag(this, "[更新检查] 打开App，发起静默查新");
            UpdateChecker.check(this, new UpdateChecker.Callback() {
                @Override public void onResult(UpdateChecker.Result r) {
                    if (r == null || !r.hasNew) {
                        Config.appendDiag(MainActivity.this, "[更新检查] 无新版本或查询失败，静默跳过");
                        return;
                    }
                    // 本次前台会话未提示过才弹；不再做永久"忽略此版本"拦截——
                    // 需求是每次打开有新版本都提示，"稍后再说"只在本次前台有效。
                    if (updatePromptedThisForeground) return;
                    updatePromptedThisForeground = true;
                    Config.appendDiag(MainActivity.this, "[更新检查] 发现新版 " + r.versionName
                            + "(" + r.serverCode + ")，弹出更新提示");
                    showUpdateDialog(r);
                }
            });
        } catch (Throwable t) {
            Config.appendDiag(this, "[更新检查] 发起异常=" + t.getMessage());
        }
    }

    /** 打开蒲公英安装短链（始终指向最新版本） */
    private void openInstallPage() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.INSTALL_URL)));
        } catch (Exception e) {
            toast("无法打开浏览器，请稍后重试");
        }
    }

    /** 发现新版本时的提示弹窗 */
    private void showUpdateDialog(final UpdateChecker.Result r) {
        try {
            String ver = TextUtils.isEmpty(r.versionName) ? ("v" + r.serverCode) : r.versionName;
            String msg = TextUtils.isEmpty(r.changeLog) ? "发现新版本，建议更新。" : r.changeLog;
            new AlertDialog.Builder(this)
                    .setTitle("发现新版本 " + ver)
                    .setMessage(msg)
                    .setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            openInstallPage();
                        }
                    })
                    .setNegativeButton("稍后再说", null)
                    .show();
        } catch (Throwable t) { }
    }

    /** 点击底部版本号：主动查一次最新版本，无论是否有更新都给明确结果 */
    private void checkVersionManually() {
        final AlertDialog waiting = new AlertDialog.Builder(this)
                .setTitle("检查最新版本")
                .setMessage("正在检查最新版本，请稍候…")
                .setCancelable(false)
                .show();
        try {
            UpdateChecker.check(this, new UpdateChecker.Callback() {
                @Override public void onResult(UpdateChecker.Result r) {
                    try { waiting.dismiss(); } catch (Throwable ignored) { }
                    showVersionCheckResult(r);
                }
            });
        } catch (Throwable t) {
            try { waiting.dismiss(); } catch (Throwable ignored) { }
            toast("检查失败，请检查网络后重试");
        }
    }

    /** 手动查新结果：区分「已是最新 / 发现新版 / 查询失败」三种情况 */
    private void showVersionCheckResult(final UpdateChecker.Result r) {
        try {
            String local = "v" + appVersion();
            String body;
            String positive;
            DialogInterface.OnClickListener positiveClick;
            boolean showLater = false;

            if (r == null) {
                body = "当前版本：" + local + "\n最新版本：查询失败\n\n"
                        + "请检查网络后重试。";
                positive = "打开安装页";
                positiveClick = new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { openInstallPage(); }
                };
                showLater = true;
            } else {
                String remote = TextUtils.isEmpty(r.versionName)
                        ? ("v" + r.serverCode) : r.versionName;
                if (r.hasNew) {
                    String log = TextUtils.isEmpty(r.changeLog) ? "" : ("\n\n更新说明：\n" + r.changeLog);
                    body = "当前版本：" + local + "\n最新版本：" + remote + log;
                    positive = "立即更新";
                    positiveClick = new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) { openInstallPage(); }
                    };
                    showLater = true;
                } else {
                    body = "当前版本：" + local + "\n最新版本：" + remote
                            + "\n\n已是最新版本，无需更新。";
                    positive = "知道了";
                    positiveClick = null;
                }
            }

            AlertDialog.Builder b = new AlertDialog.Builder(this)
                    .setTitle("版本检查")
                    .setMessage(body)
                    .setPositiveButton(positive, positiveClick);
            if (showLater) b.setNegativeButton("稍后再说", null);
            b.show();
        } catch (Throwable t) { }
    }

    @Override protected void onResume() {
        super.onResume();
        rebuildUI();
        checkForUpdate(); // 每次打开/回到前台都静默查新，有新版就提示
        // v6.1：按用户要求，打开 App 不再自动查询今日打卡记录，改为只保留手动点击查询。
        // syncOnResumeIfNeeded() 保留方法体但不再调用，后续如给出新逻辑可快速恢复。
        // syncOnResumeIfNeeded();
        // 前台兜底补弹：到点提醒发出后，若锁屏/解锁都没能弹出提醒页（后台启动被系统拦），
        // 待确认标记会一直保留；此时用户打开 App（进入前台，无后台限制）即补弹一次，
        // 保证"提醒不丢"。UnlockReceiver 已成功补弹的会消费标记，这里不会重复。
        try {
            if (Config.isServiceEnabled(this) && Config.hasPendingAlert(this)) {
                Config.appendDiag(this, "[兜底] 打开App发现待确认提醒，补弹提醒页");
                new android.os.Handler(getMainLooper()).postDelayed(new Runnable() {
                    @Override public void run() {
                        try {
                            if (isFinishing() || isDestroyed()) return;
                            if (!Config.consumePendingAlert(MainActivity.this)) return;
                            Intent a = new Intent(MainActivity.this, AlertActivity.class);
                            a.putExtra("title", "打卡提醒");
                            a.putExtra("content", "刚才有一次打卡提醒，请确认是否已打卡。");
                            a.putExtra("fromUnlock", true);
                            a.putExtra("mode", Config.isSimulateCall(MainActivity.this) ? "call" : "flash");
                            startActivity(a);
                        } catch (Throwable ignored) { }
                    }
                }, 400);
            }
        } catch (Throwable ignored) { }
    }

    /**
     * 接口模式下，每次回到前台静默同步一次今日打卡：
     * 用户在 BYD App 打完卡切回来，明细立即刷新为最新。
     * 带 20 秒冷却，避免切屏/权限弹窗导致的 onResume 抖动反复请求；失败静默不影响使用。
     */
    private void syncOnResumeIfNeeded() {
        if (!Config.isApiSource(this)) return;
        if (TextUtils.isEmpty(Config.getAttUsername(this))
                || TextUtils.isEmpty(Config.getAttPassword(this))) return;
        long now = System.currentTimeMillis();
        if (now - lastResumeSyncMs < SYNC_ON_RESUME_COOLDOWN_MS) return;
        lastResumeSyncMs = now;
        AttendanceSync.sync(this, new AttendanceSync.Callback() {
            @Override public void onDone(boolean success, String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        rebuildUI(); // 同步后刷新“今日打卡明细/进度”
                        if (success) Config.appendDiag(MainActivity.this, "[接口] 回前台自动同步完成");
                    }
                });
            }
        });
    }

    @Override protected void onStop() {
        super.onStop();
        // 真正退到后台后重置：下次再打开 App 时允许再次检查并提示
        updatePromptedThisForeground = false;
    }

    private LinearLayout cardContainer() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(UiTokens.dp(this, 16), UiTokens.dp(this, 16),
                UiTokens.dp(this, 16), UiTokens.dp(this, 32));
        return l;
    }

    private void buildUI(LinearLayout root) {
        root.removeAllViews();
        // 卡片级崩溃隔离：任何一张卡片构建失败只记录诊断并跳过，不影响其余卡片与 App 启动。
        // 防止某机型/系统版本上个别控件抛异常导致整个 App 打不开（生产事故级问题）。
        safeCard(root, "Hero", new Runnable() {
            @Override public void run() { addHero(root); }
        });
        safeCard(root, "今日打卡", new Runnable() {
            @Override public void run() { addTodayCard(root); }
        });
        safeCard(root, "数据来源", new Runnable() {
            @Override public void run() { addSourceCard(root); }
        });
        safeCard(root, "前置配置", new Runnable() {
            @Override public void run() { addStatusCard(root); }
        });
        safeCard(root, "考勤窗口", new Runnable() {
            @Override public void run() { addWindowsCard(root); }
        });
        safeCard(root, "提醒设置", new Runnable() {
            @Override public void run() { addReminderCard(root); }
        });
        safeCard(root, "群机器人", new Runnable() {
            @Override public void run() { addBotCard(root); }
        });
        safeCard(root, "操作", new Runnable() {
            @Override public void run() { addActionsCard(root); }
        });
        safeCard(root, "页脚", new Runnable() {
            @Override public void run() { addFooter(root); }
        });
    }

    /** 安全构建单张卡片：异常只记录并尝试回滚该卡片的视图，绝不让 buildUI 中断。 */
    private void safeCard(LinearLayout root, String name, Runnable build) {
        int before = root.getChildCount();
        try {
            build.run();
        } catch (Throwable t) {
            Config.appendDiag(this, "[启动] 卡片「" + name + "」构建失败，已跳过：" + t);
            // 回滚失败卡片可能已经加入的部分视图，保持界面整洁
            try {
                while (root.getChildCount() > before) {
                    root.removeViewAt(root.getChildCount() - 1);
                }
            } catch (Throwable ignored) { }
        }
    }

    // ---------- Hero ----------

    private void addHero(final LinearLayout root) {
        // 卡片外壳：负责裁剪装饰光斑（圆角）
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(UiTokens.gradientTLBR(
                UiTokens.PRIMARY, UiTokens.SECONDARY, 24, this));
        shell.setClipChildren(true);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.bottomMargin = UiTokens.dp(this, 14);
        shell.setLayoutParams(sp);

        // 装饰光斑：两枚柔和半透明圆，营造年轻的光影层次（不遮挡文字）
        FrameLayout stage = new FrameLayout(this);
        View glow1 = new View(this);
        glow1.setBackground(UiTokens.rounded(0x26FFFFFF, 90, this));
        stage.addView(glow1, new FrameLayout.LayoutParams(
                UiTokens.dp(this, 180), UiTokens.dp(this, 180),
                Gravity.TOP | Gravity.END));
        View glow2 = new View(this);
        glow2.setBackground(UiTokens.rounded(0x1AFFFFFF, 80, this));
        FrameLayout.LayoutParams gp2 = new FrameLayout.LayoutParams(
                UiTokens.dp(this, 150), UiTokens.dp(this, 150));
        gp2.gravity = Gravity.BOTTOM | Gravity.END;
        gp2.bottomMargin = -UiTokens.dp(this, 40);
        gp2.rightMargin = UiTokens.dp(this, 60);
        stage.addView(glow2, gp2);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        int pad = UiTokens.dp(this, 22);
        hero.setPadding(pad, pad, pad, pad);
        stage.addView(hero, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 顶部一行：渐变胶囊标签在左、日期星期在右
        LinearLayout top = row();
        TextView tag = tv("毛概打卡助手", 12, Color.WHITE, true);
        tag.setBackground(UiTokens.rounded(0x33FFFFFF, 20, this));
        tag.setPadding(UiTokens.dp(this, 12), UiTokens.dp(this, 5),
                UiTokens.dp(this, 12), UiTokens.dp(this, 5));
        tag.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tag.setClickable(true);
        tag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onDemoTitleTap(); }
        });
        top.addView(tag);
        Date now = new Date();
        String dateText = new SimpleDateFormat("M月d日", Locale.CHINA).format(now)
                + "  ·  " + new SimpleDateFormat("EEEE", Locale.CHINA).format(now);
        TextView date = tv(dateText, 12, Color.WHITE, false);
        date.setAlpha(0.9f);
        date.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        date.setGravity(Gravity.END);
        top.addView(date);
        hero.addView(top);

        TextView title = tv("今天别再忘记打卡", 26, Color.WHITE, true);
        title.setPadding(0, UiTokens.dp(this, 14), 0, UiTokens.dp(this, 4));
        hero.addView(title);
        TextView subtitle = tv("每班到点自动提醒，打卡状态一目了然", 13, Color.WHITE, false);
        subtitle.setAlpha(0.85f);
        hero.addView(subtitle);

        int done = 0, total = 0;
        for (Config.Window w : windows) {
            if (!w.enabled) continue;
            total++;
            if (hasPunch(w)) done++;
        }

        // 完成数：超大数字 + 说明，底部对齐
        LinearLayout stat = new LinearLayout(this);
        stat.setOrientation(LinearLayout.HORIZONTAL);
        stat.setGravity(Gravity.BOTTOM);
        stat.setPadding(0, UiTokens.dp(this, 16), 0, 0);
        final TextView big = tv(String.valueOf(done), 58, Color.WHITE, true);
        stat.addView(big);
        TextView of = tv(" / " + total + " 个考勤收录时间段已完成", 16, Color.WHITE, false);
        of.setPadding(0, 0, 0, UiTokens.dp(this, 10));
        of.setAlpha(0.9f);
        stat.addView(of);
        hero.addView(stat);

        // 分段胶囊进度条：每个班次一段，已完成填充白色、未完成半透明
        LinearLayout segs = new LinearLayout(this);
        segs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sg = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 10));
        sg.topMargin = UiTokens.dp(this, 12);
        segs.setLayoutParams(sg);
        int enabledCount = 0;
        for (Config.Window w : windows) if (w.enabled) enabledCount++;
        if (enabledCount == 0) enabledCount = 1;
        for (Config.Window w : windows) {
            if (!w.enabled) continue;
            View seg = new View(this);
            seg.setBackground(UiTokens.rounded(hasPunch(w) ? Color.WHITE : 0x3DFFFFFF, 5, this));
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            sl.rightMargin = UiTokens.dp(this, 5);
            seg.setLayoutParams(sl);
            segs.addView(seg);
        }
        hero.addView(segs);

        shell.addView(stage);
        root.addView(shell);

        // 一个克制的进场动效：Hero 从下淡入 + 数字轻微上浮（可中断、不重复堆叠）
        shell.setAlpha(0f);
        shell.setTranslationY(UiTokens.dp(this, 18));
        shell.animate().alpha(1f).translationY(0f).setDuration(420)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        big.setAlpha(0f);
        big.setTranslationY(UiTokens.dp(this, 12));
        big.animate().alpha(1f).translationY(0f).setStartDelay(120).setDuration(480)
                .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f)).start();
    }

    // ---------- 今日打卡明细（标题旁放清除） ----------

    private void addTodayCard(LinearLayout root) {
        LinearLayout c = card();
        cardTitleWithAction(c, "今日打卡明细", "真实考勤时间来自 BYD「今日打卡」页",
                Icons.TRASH, new View.OnClickListener() {
                    @Override public void onClick(View v) { clearToday(); }
                });

        if (windows.isEmpty()) {
            addEmpty(c, "暂无考勤收录时间段，请在下方新增");
        }
        for (int i = 0; i < windows.size(); i++) {
            Config.Window w = windows.get(i);
            LinearLayout r = row();
            View dot = new View(this);
            dot.setBackground(UiTokens.rounded(dotColor(w), 6, this));
            dot.setLayoutParams(new LinearLayout.LayoutParams(
                    UiTokens.dp(this, 12), UiTokens.dp(this, 12)));
            ((LinearLayout.LayoutParams) dot.getLayoutParams()).rightMargin = UiTokens.dp(this, 12);
            r.addView(dot);

            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            mid.addView(tv(windowLabel(i), 16, UiTokens.FOREGROUND, true));
            mid.addView(tv(w.start + " - " + w.end, 12, UiTokens.MUTED_FG, false));
            r.addView(mid);
            // 状态药丸固定右对齐、不挤压左侧文字；给一个最小宽度避免被挤窄
            TextView pill = statusPill(shiftStatus(w));
            pill.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            r.addView(pill);
            c.addView(r);
            if (i < windows.size() - 1) c.addView(dividerView());
        }
        TextView recorded = tv("打卡时间（每个卡取最早一次）：" + perWindowSummary(),
                13, UiTokens.MUTED_FG, false);
        recorded.setPadding(0, UiTokens.dp(this, 12), 0, 0);
        c.addView(recorded);
        root.addView(c);
    }

    private int dotColor(Config.Window w) {
        if (!w.enabled) return UiTokens.DISABLED;
        if (hasPunch(w)) return UiTokens.SUCCESS;
        int now = nowMin();
        if (now < Scheduler.toMin(w.start)) return UiTokens.BORDER;
        if (now > Scheduler.toMin(w.end)) return UiTokens.DANGER;
        return UiTokens.WARNING;
    }

    private String shiftStatus(Config.Window w) {
        if (!w.enabled) return "已停用";
        if (hasPunch(w)) return "已完成 " + punchTime(w);
        int now = nowMin();
        if (now < Scheduler.toMin(w.start)) return "未到时间";
        if (now > Scheduler.toMin(w.end)) return "已过点";
        return "未打卡";
    }

    private boolean hasPunch(Config.Window w) {
        return !TextUtils.isEmpty(punchTime(w));
    }

    /** 同一班次打多次卡时取最早一次，避免把第二次打卡当成后面的卡 */
    private String punchTime(Config.Window w) {
        String t = Config.earliestTimeInWindow(this, w);
        return t == null ? "" : t;
    }

    /** 按卡展示各自最早打卡时间，如“卡1 07:12 · 卡2 未打卡 · 卡3 17:35” */
    private String perWindowSummary() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < windows.size(); i++) {
            Config.Window w = windows.get(i);
            if (!w.enabled) continue;
            if (sb.length() > 0) sb.append(" · ");
            String t = punchTime(w);
            sb.append("卡").append(i + 1).append(" ").append(TextUtils.isEmpty(t) ? "未打卡" : t);
        }
        return sb.length() == 0 ? "（尚未记录，请打开 BYD「今日打卡」页）" : sb.toString();
    }

    private TextView statusPill(String text) {
        int fg, bg;
        if (text.startsWith("已完成") || text.equals("已开启") || text.equals("运行中")) {
            fg = UiTokens.SUCCESS; bg = UiTokens.SUCCESS_BG;
        } else if (text.equals("未打卡") || text.equals("已过点")
                || text.equals("未开启") || text.equals("已停止")) {
            fg = UiTokens.DANGER; bg = UiTokens.DANGER_BG;
        } else if (text.equals("未到时间")) {
            fg = UiTokens.WARNING; bg = UiTokens.WARNING_BG;
        } else {
            fg = UiTokens.MUTED_FG; bg = UiTokens.MUTED;
        }
        TextView t = tv(text, 12, fg, true);
        t.setBackground(UiTokens.rounded(bg, 20, this));
        // 前置小圆点：用同色实心圆，语义更清晰（不用 Unicode 符号当图标）
        android.graphics.drawable.GradientDrawable dot =
                new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(fg);
        int ds = UiTokens.dp(this, 6);
        dot.setSize(ds, ds);
        dot.setBounds(0, 0, ds, ds);
        t.setCompoundDrawables(dot, null, null, null);
        t.setCompoundDrawablePadding(UiTokens.dp(this, 5));
        t.setPadding(UiTokens.dp(this, 11), UiTokens.dp(this, 6),
                UiTokens.dp(this, 11), UiTokens.dp(this, 6));
        return t;
    }

    // ---------- 打卡时间来源：无障碍识别 / 账号密码接口 ----------

    /** 接口模式下无需无障碍读屏；无障碍模式才需要它 */
    private boolean needsA11y() {
        return !Config.isApiSource(this);
    }

    private void addSourceCard(LinearLayout root) {
        LinearLayout c = card();
        cardTitle(c, "打卡时间来源", "选择一种方式，界面只显示它的相关配置", Icons.CLOCK);

        final boolean api = Config.isApiSource(this);

        // —— 两个大号模式卡：当前模式高亮描边 + 勾选徽标，未选中弱化 ——
        LinearLayout switcher = new LinearLayout(this);
        switcher.setOrientation(LinearLayout.HORIZONTAL);
        switcher.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 4));

        switcher.addView(modeTile(!api, "无障碍识别", "读屏获取 · 不联网不填账号",
                Icons.TARGET, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (!Config.isApiSource(MainActivity.this)) return;
                        Config.setAttSource(MainActivity.this, 0);
                        toast("已切换到无障碍识别模式");
                        rebuildUI();
                    }
                }));
        switcher.addView(modeTile(api, "账号密码登录", "登录查询 · 免开无障碍",
                Icons.BOLT, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (Config.isApiSource(MainActivity.this)) return;
                        Config.setAttSource(MainActivity.this, 1);
                        toast("已切换到账号密码登录模式");
                        rebuildUI();
                    }
                }));
        c.addView(switcher);

        // —— 仅展示当前模式的相关信息，另一种模式的内容完全隔离 ——
        if (api) {
            // 设备信息条
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.HORIZONTAL);
            info.setGravity(Gravity.CENTER_VERTICAL);
            info.setBackground(UiTokens.rounded(UiTokens.PRIMARY_LT, 14, this));
            info.setPadding(UiTokens.dp(this, 14), UiTokens.dp(this, 12),
                    UiTokens.dp(this, 14), UiTokens.dp(this, 12));
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            infoLp.topMargin = UiTokens.dp(this, 12);
            info.setLayoutParams(infoLp);

            TextView infoIcon = tv("", 16, UiTokens.PRIMARY, false);
            infoIcon.setCompoundDrawables(UiTokens.iconDrawable(Icons.LOCK, UiTokens.PRIMARY, 18, this),
                    null, null, null);
            info.addView(infoIcon, new LinearLayout.LayoutParams(
                    UiTokens.dp(this, 26), UiTokens.dp(this, 26)));
            info.addView(tv("账号密码仅存本机，用于登录考勤系统查询打卡时间，不上传、不外发。",
                    12, UiTokens.PRIMARY_DK, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            c.addView(info);

            String user = Config.getAttUsername(this);
            boolean configured = !TextUtils.isEmpty(user);
            boolean tokenReady = configured && !TextUtils.isEmpty(Config.getAttToken(this));

            // 账号状态卡
            LinearLayout acc = new LinearLayout(this);
            acc.setOrientation(LinearLayout.HORIZONTAL);
            acc.setGravity(Gravity.CENTER_VERTICAL);
            acc.setBackground(UiTokens.outlined(UiTokens.SURFACE, UiTokens.BORDER, 1, 14, this));
            acc.setPadding(UiTokens.dp(this, 14), UiTokens.dp(this, 12),
                    UiTokens.dp(this, 14), UiTokens.dp(this, 12));
            LinearLayout.LayoutParams accLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            accLp.topMargin = UiTokens.dp(this, 8);
            acc.setLayoutParams(accLp);
            acc.addView(UiTokens.iconView(this, Icons.USER, UiTokens.MUTED_FG, 22),
                    new LinearLayout.LayoutParams(UiTokens.dp(this, 26), UiTokens.dp(this, 26)));

            LinearLayout accText = new LinearLayout(this);
            accText.setOrientation(LinearLayout.VERTICAL);
            accText.addView(tv(configured ? maskUser(user) : "尚未填写账号",
                    15, UiTokens.FOREGROUND, true));
            accText.addView(tv(configured
                            ? (tokenReady ? "已登录 · 可自动查询打卡" : "待验证 · 点右侧填写后测试登录")
                            : "填写后即可登录查询打卡记录",
                    12, configured && tokenReady ? UiTokens.SUCCESS : UiTokens.MUTED_FG, false),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
            acc.addView(accText, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            acc.addView(statusPill(configured ? (tokenReady ? "已就绪" : "待验证") : "未设置"));
            c.addView(acc);

            // 操作按钮
            LinearLayout ops = row();
            ops.setPadding(0, UiTokens.dp(this, 12), 0, 0);
            Button cfgBtn = UiTokens.gradientIconButton(this,
                    configured ? "修改账号密码" : "填写账号密码",
                    UiTokens.PRIMARY, UiTokens.PRIMARY_DK, configured ? Icons.REFRESH : Icons.CHECK);
            cfgBtn.setLayoutParams(new LinearLayout.LayoutParams(0,
                    UiTokens.dp(this, 48), 1f));
            cfgBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showCredentialsDialog(); }
            });
            Button syncBtn = UiTokens.iconButton(this, "立即同步",
                    UiTokens.SECONDARY, UiTokens.ON_PRIMARY, Icons.REFRESH);
            LinearLayout.LayoutParams syncLp = new LinearLayout.LayoutParams(0,
                    UiTokens.dp(this, 48), 1f);
            syncLp.leftMargin = UiTokens.dp(this, 12); // 与左侧账号按钮拉开间距
            syncBtn.setLayoutParams(syncLp);
            syncBtn.setPadding(UiTokens.dp(this, 4), 0, UiTokens.dp(this, 4), 0);
            syncBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { syncNow(); }
            });
            ops.addView(cfgBtn);
            ops.addView(syncBtn);
            c.addView(ops);

            c.addView(tv("打完卡切回本 App 会自动同步；到点提醒前也会先查询最新记录。",
                    12, UiTokens.MUTED_FG, false));
        } else {
            // 无障碍模式：彻底不提账号/密码/网络
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.HORIZONTAL);
            info.setGravity(Gravity.CENTER_VERTICAL);
            info.setBackground(UiTokens.rounded(Color.parseColor("#E4F8F4"), 14, this));
            info.setPadding(UiTokens.dp(this, 14), UiTokens.dp(this, 12),
                    UiTokens.dp(this, 14), UiTokens.dp(this, 12));
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            infoLp.topMargin = UiTokens.dp(this, 12);
            info.setLayoutParams(infoLp);
            info.addView(UiTokens.iconView(this, Icons.TARGET, UiTokens.SECONDARY, 18),
                    new LinearLayout.LayoutParams(UiTokens.dp(this, 26), ViewGroup.LayoutParams.WRAP_CONTENT));
            info.addView(tv("开启无障碍后，进入 BYD「今日打卡」页即自动识别真实打卡时间；"
                            + "全程不联网、无需任何账号。",
                    12, UiTokens.FOREGROUND, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            c.addView(info);

            boolean a11yOn = isA11yOn(this);
            LinearLayout st = row();
            st.setPadding(0, UiTokens.dp(this, 12), 0, 0);
            st.addView(tv("无障碍服务", 14, UiTokens.FOREGROUND, true));
            st.addView(statusPill(a11yOn ? "已开启" : "未开启"));
            c.addView(st);
            Button goA11y = UiTokens.iconButton(this,
                    a11yOn ? "无障碍已开启" : "去开启无障碍",
                    a11yOn ? UiTokens.SUCCESS_BG : UiTokens.PRIMARY_LT,
                    a11yOn ? UiTokens.SUCCESS : UiTokens.PRIMARY_DK, Icons.TARGET);
            LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 48));
            goLp.topMargin = UiTokens.dp(this, 8);
            goA11y.setLayoutParams(goLp);
            goA11y.setEnabled(!a11yOn);
            goA11y.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                    catch (Exception e) { toast("请到 设置→辅助功能 手动开启"); }
                }
            });
            c.addView(goA11y);
        }
        root.addView(c);
    }

    /** 单个模式选择卡：选中态高亮描边 + 右上角勾选徽标 */
    private View modeTile(boolean selected, String title, String sub, int icon, View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.HORIZONTAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        int bg = selected ? UiTokens.PRIMARY_LT : UiTokens.SURFACE;
        int stroke = selected ? UiTokens.PRIMARY : UiTokens.BORDER;
        tile.setBackground(UiTokens.outlined(bg, stroke, selected ? 2 : 1, 16, this));
        tile.setPadding(UiTokens.dp(this, 12), UiTokens.dp(this, 14),
                UiTokens.dp(this, 10), UiTokens.dp(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                UiTokens.dp(this, 74), 1f);
        lp.leftMargin = 0;
        lp.rightMargin = UiTokens.dp(this, 6);
        tile.setLayoutParams(lp);
        tile.setOnClickListener(click);

        // v6.2：缩小图标/勾选占位、标题单行显示，确保"账号密码登录"6字在半屏卡片内完整显示，
        // 不再因宽度不足把"登录"两字挤到第二行、视觉上被误看成"账号密码"。
        tile.addView(UiTokens.iconView(this, icon, selected ? UiTokens.PRIMARY : UiTokens.DISABLED, 18),
                new LinearLayout.LayoutParams(UiTokens.dp(this, 24), ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = tv(title, 13, selected ? UiTokens.PRIMARY_DK : UiTokens.MUTED_FG, true);
        titleView.setSingleLine(true);
        txt.addView(titleView);
        txt.addView(tv(sub, 9, selected ? UiTokens.PRIMARY : UiTokens.DISABLED, false));
        tile.addView(txt, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (selected) {
            TextView check = tv("✓", 14, UiTokens.PRIMARY, true);
            check.setGravity(Gravity.CENTER);
            check.setBackground(UiTokens.rounded(UiTokens.PRIMARY, 11, this));
            check.setTextColor(UiTokens.ON_PRIMARY);
            check.setLayoutParams(new LinearLayout.LayoutParams(
                    UiTokens.dp(this, 20), UiTokens.dp(this, 20)));
            tile.addView(check);
        }
        return tile;
    }

    /** 账号密码输入对话框：保存到本机配置并清空旧 token */
    private void showCredentialsDialog() {
        final android.widget.EditText etUser = new android.widget.EditText(this);
        etUser.setHint("工号 / 账号");
        etUser.setSingleLine(true);
        etUser.setText(Config.getAttUsername(this));
        etUser.setTextSize(15);
        etUser.setTextColor(UiTokens.FOREGROUND);
        etUser.setHintTextColor(UiTokens.DISABLED);
        etUser.setBackground(null);
        etUser.setPadding(0, 0, 0, 0);

        final android.widget.EditText etPass = new android.widget.EditText(this);
        etPass.setHint("登录密码");
        etPass.setSingleLine(true);
        etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPass.setText(Config.getAttPassword(this));
        etPass.setTextSize(15);
        etPass.setTextColor(UiTokens.FOREGROUND);
        etPass.setHintTextColor(UiTokens.DISABLED);
        etPass.setBackground(null);
        etPass.setPadding(0, 0, 0, 0);

        // —— 账号输入框：左侧用户图标 + 输入框 ——
        LinearLayout userField = fieldBox(this, Icons.USER, etUser, null);

        // —— 密码输入框：左侧锁图标 + 输入框 + 右侧眼睛显隐 ——
        final android.widget.ImageButton eyeBtn = new android.widget.ImageButton(this);
        eyeBtn.setImageDrawable(Icons.get(Icons.EYE, UiTokens.MUTED_FG));
        eyeBtn.setBackground(UiTokens.ripple(UiTokens.TRANSPARENT_FIELD, 10, this));
        eyeBtn.setPadding(UiTokens.dp(this, 6), UiTokens.dp(this, 6),
                UiTokens.dp(this, 6), UiTokens.dp(this, 6));
        LinearLayout.LayoutParams eyeLp = new LinearLayout.LayoutParams(
                UiTokens.dp(this, 34), UiTokens.dp(this, 34));
        eyeLp.gravity = Gravity.CENTER_VERTICAL;
        eyeBtn.setLayoutParams(eyeLp);
        final boolean[] shown = {false};
        eyeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                shown[0] = !shown[0];
                int pos = etPass.getSelectionStart();
                if (shown[0]) {
                    etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                            | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                    eyeBtn.setImageDrawable(Icons.get(Icons.EYE_OFF, UiTokens.PRIMARY));
                } else {
                    etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    eyeBtn.setImageDrawable(Icons.get(Icons.EYE, UiTokens.MUTED_FG));
                }
                try { etPass.setSelection(pos); } catch (Exception ignored) { }
            }
        });
        LinearLayout passField = fieldBox(this, Icons.LOCK, etPass, eyeBtn);

        // —— 整体表单 ——
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiTokens.dp(this, 22), UiTokens.dp(this, 18),
                UiTokens.dp(this, 22), UiTokens.dp(this, 6));

        TextView subtitle = tv("仅保存在本机，用于登录考勤系统查询打卡时间；不上传、不外发。",
                12, UiTokens.MUTED_FG, false);
        box.addView(subtitle);

        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 52));
        fieldLp.topMargin = UiTokens.dp(this, 16);
        userField.setLayoutParams(fieldLp);
        box.addView(userField);
        LinearLayout.LayoutParams passLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 52));
        passLp.topMargin = UiTokens.dp(this, 10);
        passField.setLayoutParams(passLp);
        box.addView(passField);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("账号密码登录")
                .setView(box)
                .setPositiveButton("保存并测试登录", null) // 点击行为在 OnShowListener 中覆盖，校验失败不关闭
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override public void onShow(DialogInterface di) {
                Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (ok == null) return;
                ok.setTextColor(UiTokens.PRIMARY);
                ok.setAllCaps(false);
                ok.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String u = etUser.getText().toString().trim();
                        String p = etPass.getText().toString();
                        if (TextUtils.isEmpty(u) || TextUtils.isEmpty(p)) {
                            toast("账号和密码都要填写");
                            return;
                        }
                        Config.setAttCredentials(MainActivity.this, u, p);
                        dialog.dismiss();
                        testLogin();
                    }
                });
            }
        });
        dialog.show();
    }

    /** 构造一个圆角描边输入框容器：左侧图标 + 内容区 + 可选右侧操作 */
    private LinearLayout fieldBox(Context c, int icon, android.widget.EditText input, View endAction) {
        LinearLayout f = new LinearLayout(c);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setBackground(UiTokens.outlined(UiTokens.SURFACE, UiTokens.BORDER, 1, 14, c));
        f.setPadding(UiTokens.dp(c, 14), 0, UiTokens.dp(c, 10), 0);
        f.addView(UiTokens.iconView(c, icon, UiTokens.PRIMARY, 22),
                new LinearLayout.LayoutParams(UiTokens.dp(c, 24), UiTokens.dp(c, 24)));
        f.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (endAction != null) f.addView(endAction);
        return f;
    }

    /** 后台测试登录，结果用 Toast + 诊断日志反馈 */
    private void testLogin() {
        toast("正在登录验证…");
        new Thread(new Runnable() {
            @Override public void run() {
                Config.Cred cred = Config.attCred(MainActivity.this);
                String token = AttendanceApi.login(cred);
                final boolean ok = !TextUtils.isEmpty(token);
                if (ok) Config.setAttToken(MainActivity.this, token);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(ok ? "登录成功" : "登录失败，请检查账号密码或查看诊断");
                        rebuildUI();
                    }
                });
            }
        }, "att-login-test").start();
    }

    /** 立即从接口同步今日打卡数据，完成后刷新界面 */
    private void syncNow() {
        toast("正在同步今日打卡数据…");
        AttendanceSync.sync(this, new AttendanceSync.Callback() {
            @Override public void onDone(final boolean success, final String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(message);
                        rebuildUI();
                    }
                });
            }
        });
    }

    private static String maskUser(String s) {
        if (TextUtils.isEmpty(s)) return "";
        if (s.length() <= 2) return "**";
        return s.substring(0, 1) + "**" + s.substring(s.length() - 1);
    }

    /** 带圈序号 ①②③…，用于按实际显示项动态编号 */
    private static String circleNum(int n) {
        if (n >= 1 && n <= 20) return String.valueOf((char) (0x2460 + n - 1));
        return String.valueOf(n) + ".";
    }

    // v7.1：删除 canUseFullScreenIntent()/realFullScreenOp() 两个检测方法。
    // 锁屏弹页真正靠唯一通知ID + HIGH渠道（v7.0已根治），与这些"全屏通知开关"检测无关，
    // 且 USE_FULL_SCREEN_INTENT 在鸿蒙4.2(AOSP12)是 normal 权限、无需授权，检测纯属误导。

    // ---------- 运行状态（已去掉读取诊断段） ----------

    private void addStatusCard(LinearLayout root) {
        LinearLayout c = card();
        boolean apiMode = Config.isApiSource(this);
        cardTitle(c, "前置配置", apiMode
                ? "账号密码登录模式只需一项前置配置" : "两项都开启后，才能开启提醒服务", Icons.SHIELD);

        boolean a11y = isA11yOn(this);
        boolean battery = DeviceInfo.isBatteryWhitelisted(this);
        int idx = 1; // 动态编号：接口模式从①开始只有电池一项，避免跳号困惑

        // 1) 无障碍服务——仅无障碍模式显示，接口模式完全不出现
        if (!apiMode) {
            LinearLayout a11yRow = row();
            TextView a11yLabel = tv(circleNum(idx++) + " 无障碍服务", 15, UiTokens.FOREGROUND, true);
            a11yLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            a11yRow.addView(a11yLabel);
            a11yRow.addView(statusPill(a11y ? "已开启" : "未开启"));
            c.addView(a11yRow);
            c.addView(tv("用于读取 BYD「今日打卡」页的真实时间，不代打卡、不上传。",
                    12, UiTokens.MUTED_FG, false));
            if (!a11y) {
                Button go = UiTokens.gradientIconButton(this, "去开启无障碍服务",
                        UiTokens.PRIMARY, UiTokens.PRIMARY_DK, Icons.TARGET);
                go.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                        catch (Exception e) { toast("请到 设置→辅助功能 手动开启"); }
                    }
                });
                c.addView(go);
            }
        }

        // 电池白名单（保证锁屏闹钟不被冻结）——两种模式都需要
        LinearLayout batRow = row();
        batRow.setPadding(0, UiTokens.dp(this, apiMode ? 0 : 10), 0, 0);
        TextView batLabel = tv(circleNum(idx++) + " 电池白名单", 15, UiTokens.FOREGROUND, true);
        batLabel.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        batRow.addView(batLabel);
        batRow.addView(statusPill(battery ? "已允许" : "未允许"));
        c.addView(batRow);
        c.addView(tv(battery
                        ? "已加入白名单，锁屏闹钟可正常触发。"
                        : "必须设为「不允许优化 / 不优化」，否则锁屏后闹钟被冻结、不提醒。",
                12, UiTokens.MUTED_FG, false));
        if (!battery) {
            Button batGo = UiTokens.gradientIconButton(this, "去设置电池白名单",
                    UiTokens.SUCCESS, UiTokens.SUCCESS, Icons.BATTERY);
            batGo.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmBatteryWhitelist(); }
            });
            c.addView(batGo);
        }

        // 门控提示：接口模式只看电池，无障碍模式看两项
        final boolean prereq = apiMode ? battery : (a11y && battery);
        if (!prereq) {
            TextView gate = tv(apiMode
                            ? "⚠ 请先完成上面电池白名单，才能开启提醒与测试。"
                            : "⚠ 请先完成上面 ① ② 两项，才能开启提醒与测试。",
                    13, UiTokens.DANGER, true);
            gate.setPadding(0, UiTokens.dp(this, 10), 0, 0);
            c.addView(gate);
        }

        // 运行状态（服务本身）
        c.addView(dividerView());
        LinearLayout svcRow = row();
        svcRow.addView(tv("提醒服务", 15, UiTokens.FOREGROUND, true));
        TextView svcState = statusPill(Config.isServiceEnabled(this) ? "运行中" : "已停止");
        svcRow.addView(svcState);
        c.addView(svcRow);

        // 最近检测（保留一行，简洁）
        c.addView(dividerView());
        TextView recentTitle = tv("最近检测", 13, UiTokens.PRIMARY, true);
        UiTokens.iconLeft(recentTitle, Icons.CHECK, UiTokens.PRIMARY, this);
        c.addView(recentTitle);
        TextView log = tv(Config.getLastLog(this), 13, UiTokens.FOREGROUND, false);
        log.setPadding(0, UiTokens.dp(this, 4), 0, 0);
        c.addView(log);

        // 设备自检 / 诊断日志收进弹窗入口，主界面不再堆长文本
        Button envEntry = UiTokens.iconButton(this, "设备与权限自检",
                UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.SHIELD);
        envEntry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showDeviceInfoDialog(); }
        });
        envEntry.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 48)));
        c.addView(envEntry);

        Button diagEntry = UiTokens.iconButton(this, "测试诊断日志",
                UiTokens.MUTED, UiTokens.MUTED_FG, Icons.BOLT);
        diagEntry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showDiagDialog(); }
        });
        LinearLayout.LayoutParams de = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 48));
        de.topMargin = UiTokens.dp(this, 8);
        diagEntry.setLayoutParams(de);
        c.addView(diagEntry);
        root.addView(c);
    }

    /** 弹窗：设备与权限自检（含刷新入口） */
    private void showDeviceInfoDialog() {
        final TextView detail = new TextView(this);
        detail.setText(DeviceInfo.summary(this));
        detail.setTextSize(13);
        detail.setTextColor(UiTokens.FOREGROUND);
        detail.setPadding(UiTokens.dp(this, 20), UiTokens.dp(this, 8),
                UiTokens.dp(this, 20), UiTokens.dp(this, 8));
        final ScrollView sv = new ScrollView(this);
        sv.addView(detail);
        new AlertDialog.Builder(this)
                .setTitle("设备与权限自检")
                .setView(sv)
                .setNeutralButton("刷新", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        detail.setText(DeviceInfo.summary(MainActivity.this));
                        d.dismiss();
                    }
                })
                .setPositiveButton("关闭", null)
                .show();
    }

    /** 弹窗：测试诊断日志（含清空入口） */
    private void showDiagDialog() {
        final TextView detail = new TextView(this);
        detail.setText(Config.getDiag(this));
        detail.setTextSize(12);
        detail.setTextColor(UiTokens.FOREGROUND);
        detail.setPadding(UiTokens.dp(this, 20), UiTokens.dp(this, 8),
                UiTokens.dp(this, 20), UiTokens.dp(this, 8));
        // v5.8：把日志文本 + "模拟到点判定"按钮竖排，点按钮真实走一次判定链路，
        // 立刻看清"到点会不会响、卡在哪一步"，不必再等真实到点干等。
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(detail);
        Button simulate = new Button(this);
        simulate.setText("模拟到点判定（真实走判定链路）");
        simulate.setTextSize(13);
        simulate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                runSimulateCheck();
            }
        });
        box.addView(simulate);
        final ScrollView sv = new ScrollView(this);
        sv.addView(box);

        // v7.1：去掉误导的"全屏通知✓✗"——锁屏弹页真正靠唯一通知ID + HIGH渠道（v7.0已根治），
        // 与这个开关无关。诊断标题只保留真实有用的无障碍弹页通道状态。
        boolean a11y = isA11yOn(this) && ClockService.isRunning();
        String title = "诊断 · 无障碍弹页" + (a11y ? "✓" : "✗未开");

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setNegativeButton("锁屏自检", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        // ★v5.7：一次自检给两个信号，直接分辨"弹页坏了"还是"系统闹钟不触发"。
                        //  ① 5 秒后主线程直发通知（可靠，验证全屏弹页/权限）
                        //  ② 8 秒后走 setAlarmClock 系统闹钟（验证真实到点依赖的闹钟链路）
                        // v5.6 只保留了②，结果连自检都不弹——这恰恰说明 setAlarmClock 在这台
                        // 设备上可能不触发；恢复①作为可靠对照，②的结果写日志即可判断根因。
                        toast("请立即锁屏：5 秒后直发弹页，8 秒后系统闹钟再测一次");
                        Config.appendDiag(MainActivity.this,
                                "[自检] ①5秒后直发(验弹页) ②8秒后系统闹钟(验到点链路)");
                        Config.appendDiag(MainActivity.this, "[自检] 到点链路预演："
                                + PunchChecker.selfCheck(MainActivity.this, true));
                        new android.os.Handler(getMainLooper()).postDelayed(new Runnable() {
                            @Override public void run() {
                                try {
                                    Reminder.fire(getApplicationContext(), "打卡提醒 · 锁屏自检①",
                                            "直发通知：若锁屏弹出全屏页，说明弹页与全屏权限正常。");
                                    Config.appendDiag(MainActivity.this, "[自检] ① 直发已发出，观察是否弹页");
                                } catch (Throwable t) {
                                    Config.appendDiag(MainActivity.this, "[自检] ① 发出失败=" + t);
                                }
                            }
                        }, 5000);
                        try {
                            Scheduler.scheduleTest(getApplicationContext(), 8000);
                        } catch (Throwable t) {
                            Config.appendDiag(MainActivity.this, "[自检] ② 系统闹钟预约失败=" + t);
                        }
                        d.dismiss();
                    }
                })
                .setNeutralButton("复制日志", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        try {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                    getSystemService(CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(android.content.ClipData.newPlainText(
                                        "毛概打卡助手诊断日志", Config.getDiag(MainActivity.this)));
                                toast("日志已复制，可粘贴发给开发者定位");
                            } else {
                                toast("复制失败，请直接截图这个日志");
                            }
                        } catch (Throwable t) { toast("复制失败，请直接截图这个日志"); }
                    }
                })
                .setPositiveButton("关闭", null)
                .show();
    }

    /** v5.8：真实走一次到点判定链路并回显结果，用于立刻验证"到点会不会响"。 */
    private void runSimulateCheck() {
        try {
            Config.appendDiag(this, "[模拟判定] ★ 手动触发到点判定链路");
            String result = PunchChecker.checkNow(getApplicationContext());
            Config.appendDiag(this, "[模拟判定] 结果=" + result.replace("\n", " / "));
            toast("模拟判定结果：" + result);
        } catch (Throwable t) {
            Config.appendDiag(this, "[模拟判定] 异常=" + t);
            toast("模拟判定异常：" + t.getMessage());
        }
    }

    // ---------- 班次卡片 ----------

    private void addWindowsCard(LinearLayout root) {
        LinearLayout c = card();
        cardTitle(c, "考勤收录时间段与提醒", "卡1/2/3 为 BYD App 收录的考勤时间 · 点时间改窗口 · 点提醒改时机", Icons.CLOCK);
        winSwitches = new Switch[windows.size()];
        winTimeLabels = new TextView[windows.size()];
        winRemindLabels = new TextView[windows.size()];
        if (windows.isEmpty()) addEmpty(c, "暂无考勤收录时间段，点击下方新增");

        for (int i = 0; i < windows.size(); i++) {
            final int idx = i;
            final Config.Window w = windows.get(i);

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setBackground(UiTokens.outlined(UiTokens.SURFACE, UiTokens.BORDER, 1, 14, this));
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ip.bottomMargin = UiTokens.dp(this, 10);
            item.setLayoutParams(ip);
            item.setPadding(UiTokens.dp(this, 14), UiTokens.dp(this, 12),
                    UiTokens.dp(this, 14), UiTokens.dp(this, 12));

            // 第一行：状态点 + 卡次N + 开关 + 删除（纯图标方形按钮）
            LinearLayout head = row();
            View dot = new View(this);
            dot.setBackground(UiTokens.rounded(w.enabled ? UiTokens.SUCCESS : UiTokens.DISABLED, 5, this));
            dot.setLayoutParams(new LinearLayout.LayoutParams(
                    UiTokens.dp(this, 10), UiTokens.dp(this, 10)));
            ((LinearLayout.LayoutParams) dot.getLayoutParams()).rightMargin = UiTokens.dp(this, 8);
            head.addView(dot);

            TextView name = tv(windowLabel(i), 16, UiTokens.FOREGROUND, true);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            head.addView(name);

            Switch sw = new Switch(this);
            sw.setChecked(w.enabled);
            sw.setMinHeight(UiTokens.dp(this, 42));
            winSwitches[i] = sw;
            sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                    windows.get(idx).enabled = on;
                }
            });
            head.addView(sw);

            ImageButton del = UiTokens.iconOnlyButton(this, UiTokens.MUTED, UiTokens.DANGER, Icons.TRASH);
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                    UiTokens.dp(this, 40), UiTokens.dp(this, 40));
            dp.leftMargin = UiTokens.dp(this, 6);
            del.setLayoutParams(dp);
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { deleteWindow(idx); }
            });
            head.addView(del);
            item.addView(head);

            // 第二行：时间段（整行可点）
            LinearLayout timeRow = row();
            timeRow.setPadding(0, UiTokens.dp(this, 6), 0, 0);
            timeRow.addView(tv("时间段", 13, UiTokens.MUTED_FG, false));
            TextView tval = tv(w.start + "  →  " + w.end, 16, UiTokens.PRIMARY, true);
            tval.setPadding(UiTokens.dp(this, 10), 0, 0, 0);
            winTimeLabels[i] = tval;
            timeRow.addView(tval);
            timeRow.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pickWindowTime(idx); }
            });
            item.addView(timeRow);

            // 第三行：提醒时机（结束前 / 开始后 N 分钟），整行可点
            LinearLayout remindRow = row();
            remindRow.setPadding(0, UiTokens.dp(this, 6), 0, 0);
            remindRow.addView(tv("提醒时机", 13, UiTokens.MUTED_FG, false));
            TextView rval = tv(remindText(w), 15, UiTokens.ACCENT, true);
            rval.setPadding(UiTokens.dp(this, 10), 0, 0, 0);
            winRemindLabels[i] = rval;
            remindRow.addView(rval);
            remindRow.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pickRemindTiming(idx); }
            });
            item.addView(remindRow);

            c.addView(item);
        }

        Button add = UiTokens.iconButton(this, "新增考勤收录时间段", UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.PLUS);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { addWindow(); }
        });
        c.addView(add);
        root.addView(c);
    }

    // ---------- 提醒设置 ----------

    private void addReminderCard(LinearLayout root) {
        LinearLayout c = card();
        cardTitle(c, "提醒设置", "方式可多选（模拟来电为独占，与其他互斥）；保存后闹钟自动刷新", Icons.BELL);

        boolean[] ways = Config.getWays(this);
        final boolean simcall = ways[Config.WAY_SIMCALL];
        final boolean exclusive = simcall;

        // 互斥规则说明条：让「来电与其他互斥」一眼可见，不必点到才发现问题
        TextView note = tv("互斥规则：「模拟来电」为独占全屏——选它会自动关闭其他方式；"
                + "选其他方式则自动关闭来电。", 12, UiTokens.PRIMARY_DK, false);
        note.setBackground(UiTokens.rounded(UiTokens.PRIMARY_LT, 10, this));
        note.setPadding(UiTokens.dp(this, 12), UiTokens.dp(this, 10),
                UiTokens.dp(this, 12), UiTokens.dp(this, 10));
        c.addView(note);

        // 节假日自动跳过（全局开关，默认开）：法定假日/周末不提醒，调休补班日照常
        c.addView(dividerView());
        swSkipHoliday = toggleRow(c, "节假日自动跳过",
                "开启后法定假日与周末不提醒；调休补班日照常提醒",
                Config.isSkipHoliday(this));
        swSkipHoliday.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setSkipHoliday(MainActivity.this, on);
                toast(on ? "已开启：节假日自动跳过" : "已关闭：节假日照常提醒");
                refreshHolidayHint();
            }
        });
        tvHolidayHint = tv(HolidayChecker.todaySummary(), 12,
                UiTokens.PRIMARY_DK, false);
        tvHolidayHint.setBackground(UiTokens.rounded(UiTokens.PRIMARY_LT, 10, this));
        tvHolidayHint.setPadding(UiTokens.dp(this, 12), UiTokens.dp(this, 8),
                UiTokens.dp(this, 12), UiTokens.dp(this, 8));
        c.addView(tvHolidayHint);
        refreshHolidayHint();

        // 常规方式（可多选叠加）
        TextView g1 = tv("常规方式 · 可多选叠加", 13, UiTokens.MUTED_FG, true);
        g1.setPadding(0, UiTokens.dp(this, 12), 0, UiTokens.dp(this, 2));
        c.addView(g1);
        wayBoxes = new CheckBox[Config.WAY_KEYS.length];
        for (int i = 0; i < Config.WAY_SIMCALL; i++) {
            CheckBox cb = makeWayBox(i, ways);
            cb.setEnabled(!exclusive);
            cb.setAlpha(exclusive ? 0.42f : 1f);
            wayBoxes[i] = cb;
            c.addView(cb);
        }

        // 独占方式（模拟来电）：始终可点，用于从其他方式切换过来
        c.addView(dividerView());
        TextView g2 = tv("独占方式 · 与其他互斥", 13, UiTokens.PRIMARY, true);
        UiTokens.iconLeft(g2, Icons.BOLT, UiTokens.PRIMARY, this);
        g2.setPadding(0, UiTokens.dp(this, 6), 0, UiTokens.dp(this, 2));
        c.addView(g2);
        CheckBox callBox = makeWayBox(Config.WAY_SIMCALL, ways);
        wayBoxes[Config.WAY_SIMCALL] = callBox;
        c.addView(callBox);

        // 闪屏效果：作为提醒方式的一部分常驻显示（来电模式下置灰但保留可见）
        c.addView(dividerView());
        LinearLayout er = row();
        TextView fxLabel = tv("闪屏效果", 15, UiTokens.FOREGROUND, true);
        UiTokens.iconLeft(fxLabel, Icons.BOLT, UiTokens.PRIMARY, this);
        er.addView(fxLabel);
        tvFlashEffect = tv(Config.FLASH_EFFECT_LABELS[Config.getFlashEffect(this)],
                13, UiTokens.ACCENT, true);
        tvFlashEffect.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tvFlashEffect.setGravity(Gravity.END);
        er.addView(tvFlashEffect);
        er.setClickable(true);
        er.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFlashEffect(); }
        });
        if (simcall) er.setAlpha(0.45f); // 来电独占时不生效，但仍可见可点
        c.addView(er);
        c.addView(tv("选一种全屏画面的样式；选中会自动打开“全屏闪屏弹窗”，到点即可见",
                12, UiTokens.MUTED_FG, false));

        c.addView(dividerView());
        swPersistent = toggleRow(c, "常驻状态栏通知", "关闭后状态栏不显示，闹钟仍有效",
                Config.isPersistentNotification(this));
        swPersistent.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setPersistentNotification(MainActivity.this, on);
                if (Config.isServiceEnabled(MainActivity.this)) startMonitorService();
            }
        });
        swAutoRemind = toggleRow(c, "提醒时自动打开 BYD", "锁屏时可能延后到解锁后执行",
                Config.isAutoOpenOnRemind(this));
        swAutoRemind.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setAutoOpenOnRemind(MainActivity.this, on);
            }
        });
        swAutoUnlock = toggleRow(c, "提醒后解锁自动打开 BYD", "仅打开考勤页，不弹提醒页",
                Config.isAutoOpenOnUnlock(this));
        swAutoUnlock.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setAutoOpenOnUnlock(MainActivity.this, on);
            }
        });
        swUnlockAlert = toggleRow(c, "解锁后弹出提醒页", "锁屏错过提醒时，解锁即弹页，可一键去打卡",
                Config.isUnlockAlert(this));
        swUnlockAlert.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setUnlockAlert(MainActivity.this, on);
            }
        });

        // 打卡查询页自动截图留证（仅无障碍模式有效）
        c.addView(dividerView());
        final Switch swCapture = toggleRow(c, "打卡页自动截图留证",
                "进入打卡查询页即自动截一张当前真实画面存入相册（每天一张）",
                Config.isAutoCapture(this));
        swCapture.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (on) {
                    if (needsA11y() && !isA11yOn(MainActivity.this)) {
                        swCapture.setChecked(false);
                        toast("需先开启无障碍读屏服务");
                        return;
                    }
                    Config.setAutoCapture(MainActivity.this, true);
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        // 安卓 14+：无障碍原生截图，无需 MediaProjection 授权，也不启动常驻服务
                        toast("已开启：进入打卡查询页自动截一张，无需授权");
                        rebuildUI();
                    } else {
                        requestScreenCapturePermission();
                    }
                } else {
                    Config.setAutoCapture(MainActivity.this, false);
                    stopService(new Intent(MainActivity.this, ScreenCaptureService.class));
                    Config.setCaptureReady(MainActivity.this, false);
                    toast("已关闭：不再自动截图");
                    rebuildUI();
                }
            }
        });
        TextView capHint = tv(captureStatusText(), 12, UiTokens.MUTED_FG, false);
        capHint.setPadding(UiTokens.dp(this, 4), UiTokens.dp(this, 4), 0, 0);
        capHint.setTag("capture_hint");
        c.addView(capHint);
        root.addView(c);
    }

    /** 截屏授权状态文案：Android 14+ 用无障碍原生截图，零授权无常驻；低版本需一次 MediaProjection 授权 */
    private String captureStatusText() {
        boolean nativeCapture = android.os.Build.VERSION.SDK_INT >= 34;
        if (!Config.isAutoCapture(this)) {
            return nativeCapture
                    ? "关闭状态。开启后进入打卡查询页即自动截一张，无需授权、不常驻录屏。"
                    : "关闭状态。安卓 14 以下需授权一次「屏幕截取」才能自动截图。";
        }
        if (nativeCapture) {
            return "已开启：进入打卡查询页即自动截取当前真实画面存入相册（每天一张，无常驻通知）。";
        }
        return Config.isCaptureReady(this)
                ? "已开启：进入打卡查询页即自动存图。授权若被系统回收，请关闭后重新打开开关授权。"
                : "已开启但尚未授权，请关闭后重新打开开关完成一次「屏幕截取」授权。";
    }

    /** 拉起系统 MediaProjection 授权对话框，结果在 onActivityResult 处理 */
    private void requestScreenCapturePermission() {
        try {
            android.media.projection.MediaProjectionManager mpm =
                    (android.media.projection.MediaProjectionManager) getSystemService(
                            Context.MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_SCREEN_CAPTURE);
        } catch (Throwable t) {
            toast("无法申请截屏授权：" + t.getMessage());
        }
    }

    /** 刷新"今日节假日判定"提示：区分开关开/关，明确告诉用户今天会不会跳过 */
    private void refreshHolidayHint() {
        if (tvHolidayHint == null) return;
        HolidayChecker.Verdict v = HolidayChecker.checkToday();
        boolean skip = Config.isSkipHoliday(this);
        String text;
        int color;
        if (!skip) {
            text = "今日：" + v.reason + "（跳过已关闭，照常提醒）";
            color = UiTokens.MUTED_FG;
        } else if (v.rest) {
            text = "今日：" + v.reason + " → 本次不提醒";
            color = UiTokens.PRIMARY_DK;
        } else {
            text = "今日：" + v.reason + " → 正常提醒";
            color = UiTokens.PRIMARY_DK;
        }
        tvHolidayHint.setText(text);
        tvHolidayHint.setTextColor(color);
    }

    // ---------- 机器人推送（企微 / 钉钉 / 飞书 webhook）----------

    private void addBotCard(LinearLayout root) {
        LinearLayout c = card();
        cardTitle(c, "机器人推送",
                "到点缺卡时，把提醒推送到企业微信 / 钉钉 / 飞书群，需自行填写群机器人地址", Icons.BELL);

        // 总开关
        Switch swBot = toggleRow(c, "启用机器人推送",
                "缺卡提醒时按下方配置推送一次", Config.isBotEnabled(this));
        swBot.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setBotEnabled(MainActivity.this, on);
                toast(on ? "已开启机器人推送" : "已关闭机器人推送");
            }
        });

        // 配置入口行：一行看全「平台 + 地址状态」，点击进入统一配置弹窗
        LinearLayout cfgRow = row();
        TextView cfgLabel = tv("群机器人配置", 15, UiTokens.FOREGROUND, true);
        UiTokens.iconLeft(cfgLabel, Icons.BELL, UiTokens.PRIMARY, this);
        cfgRow.addView(cfgLabel);
        final TextView cfgValue = tv(botConfigSummary(), 13, UiTokens.ACCENT, true);
        cfgValue.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cfgValue.setGravity(Gravity.END);
        cfgRow.addView(cfgValue);
        cfgRow.setBackground(UiTokens.ripple(UiTokens.SURFACE, 10, this));
        cfgRow.setPadding(UiTokens.dp(this, 4), UiTokens.dp(this, 10),
                UiTokens.dp(this, 4), UiTokens.dp(this, 10));
        cfgRow.setClickable(true);
        cfgRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showBotConfigDialog(cfgValue); }
        });
        c.addView(cfgRow);
        c.addView(tv("点击上方配置平台、webhook 地址与显示名；支持签名校验的飞书机器人。",
                12, UiTokens.MUTED_FG, false));

        // 疯狂提醒开关
        Switch swCrazy = toggleRow(c, "疯狂提醒模式",
                "开启后每次推 10 条，1 秒 1 条（受平台限流约束）", Config.isBotCrazy(this));
        swCrazy.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                Config.setBotCrazy(MainActivity.this, on);
                toast(on ? "已开启疯狂提醒：1秒1条×10" : "已关闭疯狂提醒");
            }
        });

        // 测试推送按钮
        Button testBtn = UiTokens.gradientIconButton(this, "测试推送一条",
                UiTokens.SECONDARY, UiTokens.ON_PRIMARY, Icons.BOLT);
        LinearLayout.LayoutParams tb = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 48));
        tb.topMargin = UiTokens.dp(this, 10);
        testBtn.setLayoutParams(tb);
        testBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (TextUtils.isEmpty(Config.getBotWebhook(MainActivity.this))) {
                    toast("请先填写群机器人地址");
                    return;
                }
                toast("正在测试推送…");
                BotNotifier.test(MainActivity.this);
            }
        });
        c.addView(testBtn);

        root.addView(c);
    }

    /** 配置入口右侧摘要：平台简称 + 是否已填地址 */
    private String botConfigSummary() {
        String[] shortNames = {"企微", "钉钉", "飞书"};
        String p = shortNames[Config.getBotPlatform(this)];
        boolean filled = !TextUtils.isEmpty(Config.getBotWebhook(this));
        return p + " · " + (filled ? "已配置" : "未配置");
    }

    /**
     * 统一的群机器人配置弹窗：平台分段选择 + webhook + 显示名 + 飞书密钥（条件显示）
     * + 随平台变化的获取指引。全部复用 App 现有 fieldBox / UiTokens 设计语言。
     */
    private void showBotConfigDialog(final TextView summary) {
        final android.widget.EditText etHook = botInput("群机器人 Webhook 地址",
                Config.getBotWebhook(this), android.text.InputType.TYPE_TEXT_VARIATION_URI);
        final android.widget.EditText etName = botInput("显示名（默认：打卡提醒助手）",
                Config.getBotName(this), android.text.InputType.TYPE_CLASS_TEXT);
        final android.widget.EditText etSecret = botInput("飞书签名密钥（开启签名校验时填写）",
                Config.getBotSecret(this), android.text.InputType.TYPE_CLASS_TEXT);

        final LinearLayout hookField = fieldBox(this, Icons.LOCK, etHook, null);
        final LinearLayout nameField = fieldBox(this, Icons.USER, etName, null);
        final LinearLayout secretField = fieldBox(this, Icons.SHIELD, etSecret, null);

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiTokens.dp(this, 20), UiTokens.dp(this, 16),
                UiTokens.dp(this, 20), UiTokens.dp(this, 4));

        // 平台状态：分段切换与保存都读它，避免靠文字颜色反推
        final int[] chosen = {Config.getBotPlatform(this)};

        // 随平台变化的获取指引（稍后加入 box 底部）
        final TextView guide = tv("", 12, UiTokens.PRIMARY_DK, false);
        guide.setBackground(UiTokens.rounded(UiTokens.PRIMARY_LT, 10, this));
        guide.setPadding(UiTokens.dp(this, 12), UiTokens.dp(this, 10),
                UiTokens.dp(this, 12), UiTokens.dp(this, 10));
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gLp.topMargin = UiTokens.dp(this, 14);
        guide.setLayoutParams(gLp);

        // —— 平台分段控件 ——
        box.addView(tv("目标平台", 13, UiTokens.PRIMARY_DK, true));
        final LinearLayout seg = row();
        seg.setBackground(UiTokens.rounded(UiTokens.MUTED, 12, this));
        seg.setPadding(UiTokens.dp(this, 3), UiTokens.dp(this, 3),
                UiTokens.dp(this, 3), UiTokens.dp(this, 3));
        final TextView[] tabs = new TextView[3];
        final String[] shortNames = {"企业微信", "钉钉", "飞书"};
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            TextView t = tv(shortNames[i], 13, UiTokens.MUTED_FG, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, UiTokens.dp(this, 9), 0, UiTokens.dp(this, 9));
            t.setLayoutParams(new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            t.setClickable(true);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    applyBotPlatform(idx, tabs, secretField, guide, chosen);
                }
            });
            tabs[i] = t;
            seg.addView(t);
        }
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        segLp.topMargin = UiTokens.dp(this, 10);
        seg.setLayoutParams(segLp);
        box.addView(seg);

        // —— 三个输入字段 ——
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 50));
        fLp.topMargin = UiTokens.dp(this, 14);
        hookField.setLayoutParams(fLp);
        box.addView(hookField);

        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 50));
        nLp.topMargin = UiTokens.dp(this, 10);
        nameField.setLayoutParams(nLp);
        box.addView(nameField);

        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 50));
        sLp.topMargin = UiTokens.dp(this, 10);
        secretField.setLayoutParams(sLp);
        box.addView(secretField);

        // —— 随平台变化的获取指引 ——
        box.addView(guide);

        // 初始化为当前平台（applyBotPlatform 会设置 guide 文案）
        applyBotPlatform(chosen[0], tabs, secretField, guide, chosen);

        // ScrollView 包裹：小屏机型上三个输入项 + 指引也不会被裁切
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.addView(box);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("群机器人配置")
                .setView(scroll)
                .setPositiveButton("保存", null) // 点击在 OnShowListener 中覆盖，校验失败不关闭
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override public void onShow(DialogInterface di) {
                Button ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (ok == null) return;
                ok.setTextColor(UiTokens.PRIMARY);
                ok.setAllCaps(false);
                ok.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String hook = etHook.getText().toString().trim();
                        if (TextUtils.isEmpty(hook)) {
                            toast("请填写 webhook 地址");
                            return;
                        }
                        Config.setBotPlatform(MainActivity.this, chosen[0]);
                        Config.setBotWebhook(MainActivity.this, hook);
                        Config.setBotName(MainActivity.this, etName.getText().toString().trim());
                        Config.setBotSecret(MainActivity.this, etSecret.getText().toString().trim());
                        summary.setText(botConfigSummary());
                        dialog.dismiss();
                        toast("已保存群机器人配置");
                    }
                });
            }
        });
        dialog.show();
    }

    /** 供配置弹窗输入用的简洁 EditText（无边框，嵌入 fieldBox） */
    private android.widget.EditText botInput(String hint, String value, int inputType) {
        android.widget.EditText e = new android.widget.EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(14);
        e.setTextColor(UiTokens.FOREGROUND);
        e.setHintTextColor(UiTokens.DISABLED);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setBackground(null);
        e.setPadding(0, 0, 0, 0);
        return e;
    }

    /** 切换平台分段：记录状态、更新选中态、飞书密钥显隐、获取指引文案 */
    private void applyBotPlatform(int idx, TextView[] tabs, LinearLayout secretField,
                                  TextView guide, int[] chosen) {
        chosen[0] = idx;
        for (int i = 0; i < tabs.length; i++) {
            boolean on = i == idx;
            tabs[i].setTextColor(on ? UiTokens.ON_PRIMARY : UiTokens.MUTED_FG);
            tabs[i].setBackground(on
                    ? UiTokens.ripple(UiTokens.PRIMARY, 10, this)
                    : UiTokens.ripple(UiTokens.TRANSPARENT_FIELD, 10, this));
        }
        secretField.setVisibility(idx == Config.BOT_FEISHU ? View.VISIBLE : View.GONE);
        if (idx == Config.BOT_WECOM) {
            guide.setText("企业微信：群设置 → 群机器人 → 添加机器人，复制 Webhook 地址（以 ?key= 结尾）。");
        } else if (idx == Config.BOT_DINGTALK) {
            guide.setText("钉钉：群设置 → 智能群助手 → 添加自定义机器人，复制地址（含 access_token）。若设了“自定义关键词”，请加入“打卡”。");
        } else {
            guide.setText("飞书：群设置 → 群机器人 → 添加自定义机器人，复制 Webhook 地址。若开启“签名校验”，把密钥填到上方；若设了关键词，请加入“打卡”。");
        }
    }

    /** 构造一个提醒方式勾选框，内含来电独占联动；任何勾选变化都重建 UI 以刷新置灰态 */
    private CheckBox makeWayBox(final int idx, boolean[] ways) {
        CheckBox cb = new CheckBox(this);
        cb.setText(Config.WAY_LABELS[idx]);
        cb.setChecked(ways[idx]);
        cb.setTextColor(UiTokens.FOREGROUND);
        cb.setMinHeight(UiTokens.dp(this, 44));
        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton v, boolean on) {
                if (applyingWayExclusive) return;
                // 来电独占：勾"模拟来电"关掉其他全部；勾其他任意一项则关掉"模拟来电"
                if (on && wayBoxes != null) {
                    applyingWayExclusive = true;
                    try {
                        if (idx == Config.WAY_SIMCALL) {
                            for (int j = 0; j < wayBoxes.length; j++) {
                                if (j != Config.WAY_SIMCALL && wayBoxes[j] != null
                                        && wayBoxes[j].isChecked()) wayBoxes[j].setChecked(false);
                            }
                        } else if (wayBoxes[Config.WAY_SIMCALL] != null
                                && wayBoxes[Config.WAY_SIMCALL].isChecked()) {
                            wayBoxes[Config.WAY_SIMCALL].setChecked(false);
                        }
                    } finally {
                        applyingWayExclusive = false;
                    }
                }
                persistWays();                 // 即时保存，避免"改了没点保存"
                rebuildUI();                   // 刷新分组置灰态与样式区显隐
            }
        });
        return cb;
    }

    /** 闪屏效果单选对话框：选中即自动开启“全屏闪屏弹窗”，确保选了效果就会弹页 */
    private void pickFlashEffect() {
        new AlertDialog.Builder(this)
                // 注意：不要再 setMessage——部分 ROM（鸿蒙/EMUI）下 message 与单选列表叠加
                // 会把列表挤到只剩一行，表现为“点不进去、只有一个选项”。说明并入标题。
                .setTitle("选择闪屏效果（选中即开启全屏弹窗）")
                // 用普通列表（点即选中）而非 setSingleChoiceItems，兼容性最好，
                // 避免部分 ROM 下单选列表只渲染一行、看起来“点不进去”。
                .setItems(Config.FLASH_EFFECT_LABELS,
                        new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int which) {
                                Config.setFlashEffect(MainActivity.this, which);
                                // 子效果要在页面上看得到，必须打开弹页总开关；
                                // 同时关闭“模拟来电”独占（两者不会共存）。
                                boolean[] w = Config.getWays(MainActivity.this);
                                w[Config.WAY_SIMCALL] = false;
                                w[Config.WAY_FLASH] = true;
                                Config.setWays(MainActivity.this, w);
                                if (Config.isServiceEnabled(MainActivity.this)) {
                                    Scheduler.scheduleAll(MainActivity.this);
                                }
                                d.dismiss();
                                rebuildUI();
                                toast("已选“" + Config.FLASH_EFFECT_LABELS[which]
                                        + "”，并开启全屏闪屏弹窗");
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 操作（精简：立即检测与测试提醒合并，只留测试提醒） ----------

    private void addActionsCard(LinearLayout root) {
        LinearLayout c = card();
        // 接口模式无需无障碍读屏，前置只需电池白名单
        final boolean prereq = (!needsA11y() || isA11yOn(this))
                && DeviceInfo.isBatteryWhitelisted(this);
        cardTitle(c, "操作", prereq
                ? "前置配置已完成，可开启提醒"
                : (needsA11y() ? "需先在上方开启无障碍 + 电池白名单" : "需先设置电池白名单"), Icons.ROCKET);

        boolean on = Config.isServiceEnabled(this);
        final boolean canStart = prereq || on;   // 服务已开启时允许关闭，不受前置门控
        Button service = on
                ? UiTokens.iconButton(this, "关闭提醒", UiTokens.DANGER_BG, UiTokens.DANGER, Icons.STOP)
                : UiTokens.gradientIconButton(this, "开启提醒",
                        UiTokens.PRIMARY, UiTokens.SECONDARY, Icons.PLAY);
        // 前置未完成时按钮不禁用（禁用会导致点击无响应），而是保持可点、点击弹专门引导
        service.setEnabled(true);
        service.setAlpha(1f);
        service.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!canStart) {
                    // 明确引导：分别指出缺哪一项、一键跳转对应设置
                    showPrereqGuide();
                    return;
                }
                toggleService();
            }
        });
        c.addView(service);

        LinearLayout row = row();
        row.setPadding(0, UiTokens.dp(this, 10), 0, 0);
        Button save = UiTokens.iconButton(this, "保存配置", UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.CHECK);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveAll(); }
        });
        Button test = UiTokens.iconButton(this, "测试提醒", UiTokens.ACCENT, UiTokens.ON_ACCENT, Icons.BOLT);
        test.setEnabled(canStart);
        test.setAlpha(canStart ? 1f : 0.45f);
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!canStart) { toast("请先完成上方两项前置配置"); return; }
                saveAll();
                Config.appendDiag(MainActivity.this, "[手动] 点击“测试提醒”（直接响铃，验证铃声/闪屏/来电硬件）");
                // 到点链路自检：把每个窗口的闹钟/判定预演写入诊断日志，区分"测试直响"与"真实到点判定"
                Config.appendDiag(MainActivity.this, "[自检] 到点链路预演："
                        + PunchChecker.selfCheck(MainActivity.this, true));
                Reminder.fire(MainActivity.this, "打卡提醒 · 测试",
                        "这是一条测试提醒，用于确认闪屏、震动、闪光灯与铃声。真实到点请看诊断日志的[到点]条目。");
            }
        });
        row.addView(withWeight(save));
        row.addView(withWeight(test));
        c.addView(row);

        LinearLayout row2 = row();
        row2.setPadding(0, UiTokens.dp(this, 10), 0, 0);
        // 闹钟声音：打开系统铃声选择器，选中的铃声用于响铃提醒
        Button ringtone = UiTokens.iconButton(this, "闹钟声音", UiTokens.ACCENT, UiTokens.ON_ACCENT, Icons.MUSIC);
        ringtone.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAlarmSound(); }
        });
        // 直达通知设置：鸿蒙/各 ROM 的通知与全屏权限路径不一，直达比描述路径可靠
        Button notif = UiTokens.iconButton(this, "通知设置", UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.BELL);
        notif.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openNotificationSettings(); }
        });
        row2.addView(withWeight(ringtone));
        row2.addView(withWeight(notif));
        c.addView(row2);
        // 当前铃声说明
        TextView rtHint = tv("当前铃声：" + ringtoneName(), 12, UiTokens.MUTED_FG, false);
        rtHint.setPadding(0, UiTokens.dp(this, 6), 0, 0);
        c.addView(rtHint);

        // 来电声音（模拟来电模式专属，独立于闹钟声音）
        LinearLayout row3 = row();
        row3.setPadding(0, UiTokens.dp(this, 10), 0, 0);
        Button callSound = UiTokens.iconButton(this, "来电声音",
                UiTokens.SECONDARY, UiTokens.ON_PRIMARY, Icons.PHONE);
        callSound.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickCallSound(); }
        });
        c.addView(withWeight(callSound));
        TextView csHint = tv("来电声音：" + callSoundName(), 12, UiTokens.MUTED_FG, false);
        csHint.setPadding(0, UiTokens.dp(this, 6), 0, 0);
        c.addView(csHint);
        c.addView(tv("模拟来电为独占提醒，声音由此项单独控制，不受闹钟声音影响。",
                12, UiTokens.MUTED_FG, false));
        root.addView(c);
    }

    /** 当前闹钟铃声的可读名称 */
    private String ringtoneName() {
        String uri = Config.getRingtoneUri(this);
        if (TextUtils.isEmpty(uri)) return "系统默认闹钟音";
        String saved = Config.getRingtoneName(this);
        if (!TextUtils.isEmpty(saved)) return saved;
        try {
            android.media.Ringtone r = RingtoneManager.getRingtone(this, Uri.parse(uri));
            if (r != null) return r.getTitle(this);
        } catch (Exception ignored) { }
        return "已自定义铃声";
    }

    /** 当前来电声音的可读名称 */
    private String callSoundName() {
        if (Config.getCallSoundSrc(this) == Config.CALL_SRC_BUILTIN) {
            return "内置微信风格来电音";
        }
        String saved = Config.getCallSoundName(this);
        if (!TextUtils.isEmpty(saved)) return saved;
        String uri = Config.getCallSoundUri(this);
        if (TextUtils.isEmpty(uri)) return "内置微信风格来电音";
        try {
            android.media.Ringtone r = RingtoneManager.getRingtone(this, Uri.parse(uri));
            if (r != null) return r.getTitle(this);
        } catch (Exception ignored) { }
        return "自定义来电声音";
    }

    /** 来电声音选择：内置仿真音 / 系统铃声 / 本地音频文件 */
    private void pickCallSound() {
        final String[] items = {"内置微信风格来电音（推荐）", "系统铃声…", "本地音频文件…"};
        int cur = Config.getCallSoundSrc(this) == Config.CALL_SRC_BUILTIN ? 0 : 1;
        new AlertDialog.Builder(this)
                .setTitle("选择来电声音")
                .setSingleChoiceItems(items, cur, new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        d.dismiss();
                        if (which == 0) {
                            Config.setCallSoundSrc(MainActivity.this, Config.CALL_SRC_BUILTIN);
                            Config.setCallSoundUri(MainActivity.this, null);
                            Config.setCallSoundName(MainActivity.this, "");
                            rebuildUI();
                            toast("来电声音已改为内置微信风格来电音");
                        } else if (which == 1) {
                            openCallSystemPicker();
                        } else {
                            openCallFilePicker();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 来电声音-系统铃声选择器 */
    private void openCallSystemPicker() {
        try {
            Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE);
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择来电声音（系统铃声）");
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
            String cur = Config.getCallSoundUri(this);
            if (!TextUtils.isEmpty(cur)) {
                try { i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(cur)); }
                catch (Exception ignored) { }
            }
            startActivityForResult(i, REQ_PICK_CALL_SYSTEM);
        } catch (Exception e) {
            toast("无法打开系统铃声选择器");
        }
    }

    /** 来电声音-本地音频文件选择器（授予长期读取权限，避免到点时读不到） */
    private void openCallFilePicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("audio/*");
            i.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_PICK_CALL_FILE);
        } catch (Exception e) {
            toast("无法打开文件选择器，请改用系统铃声");
        }
    }

    /** 打开系统铃声选择器（闹钟类型），结果在 onActivityResult 接收 */
    private void pickAlarmSound() {
        try {
            Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER);
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM);
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "选择闹钟提醒声音");
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
            i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false);
            String cur = Config.getRingtoneUri(this);
            if (!TextUtils.isEmpty(cur)) {
                try { i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(cur)); }
                catch (Exception ignored) { }
            }
            startActivityForResult(i, REQ_PICK_RINGTONE);
        } catch (Exception e) {
            toast("无法打开铃声选择器，请在系统设置中修改默认闹钟音");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SCREEN_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenCaptureService.class);
                svc.putExtra("resultCode", resultCode);
                svc.putExtra("data", data);
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(svc);
                    } else {
                        startService(svc);
                    }
                    toast("截屏授权成功，打卡后自动留证已就绪");
                } catch (Throwable t) {
                    Config.setAutoCapture(this, false);
                    toast("启动截屏服务失败：" + t.getMessage());
                }
            } else {
                // 用户拒绝授权：回滚开关，避免显示"已开启"却不生效
                Config.setAutoCapture(this, false);
                toast("已取消授权，自动截图未开启");
            }
            rebuildUI();
        } else if (requestCode == REQ_PICK_RINGTONE && resultCode == RESULT_OK && data != null) {
            Uri picked = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            Config.setRingtoneUri(this, picked == null ? null : picked.toString());
            // 授权当下读取名字并持久化；尝试长期授权 URI，避免过几天闹钟触发时读不到
            String name = "自定义铃声";
            if (picked != null) {
                try {
                    android.media.Ringtone r = RingtoneManager.getRingtone(this, picked);
                    if (r != null) {
                        String t = r.getTitle(this);
                        if (!TextUtils.isEmpty(t)) name = t;
                    }
                } catch (Exception ignored) { }
                try {
                    getContentResolver().takePersistableUriPermission(picked,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) { }
            }
            Config.setRingtoneName(this, TextUtils.isEmpty(Config.getRingtoneUri(this)) ? "" : name);
            rebuildUI();
            toast("闹钟声音已更新：" + ringtoneName());
        } else if (requestCode == REQ_PICK_CALL_SYSTEM && resultCode == RESULT_OK && data != null) {
            Uri picked = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            if (picked == null) {
                Config.setCallSoundSrc(this, Config.CALL_SRC_BUILTIN);
                Config.setCallSoundUri(this, null);
                Config.setCallSoundName(this, "");
                toast("已恢复内置微信风格来电音");
            } else {
                String name = "系统铃声";
                try {
                    android.media.Ringtone r = RingtoneManager.getRingtone(this, picked);
                    if (r != null) {
                        String t = r.getTitle(this);
                        if (!TextUtils.isEmpty(t)) name = t;
                    }
                } catch (Exception ignored) { }
                try {
                    getContentResolver().takePersistableUriPermission(picked,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) { }
                Config.setCallSoundSrc(this, Config.CALL_SRC_CUSTOM);
                Config.setCallSoundUri(this, picked.toString());
                Config.setCallSoundName(this, name);
                toast("来电声音已更新：" + callSoundName());
            }
            rebuildUI();
        } else if (requestCode == REQ_PICK_CALL_FILE && resultCode == RESULT_OK && data != null) {
            Uri picked = data.getData();
            if (picked != null) {
                try {
                    getContentResolver().takePersistableUriPermission(picked,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) { }
                String name = "本地音频";
                try {
                    android.database.Cursor cur = getContentResolver().query(picked, null, null, null, null);
                    if (cur != null) {
                        int idx = cur.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0 && cur.moveToFirst()) {
                            String n = cur.getString(idx);
                            if (!TextUtils.isEmpty(n)) name = n;
                        }
                        cur.close();
                    }
                } catch (Exception ignored) { }
                Config.setCallSoundSrc(this, Config.CALL_SRC_CUSTOM);
                Config.setCallSoundUri(this, picked.toString());
                Config.setCallSoundName(this, name);
                toast("来电声音已更新：" + callSoundName());
            }
            rebuildUI();
        }
    }

    /** 前置未完成时点击“开启提醒”的引导：列出缺失项并可一键跳转 */
    private void showPrereqGuide() {
        final boolean a11y = isA11yOn(this);
        final boolean battery = DeviceInfo.isBatteryWhitelisted(this);
        final boolean needA11y = needsA11y();
        StringBuilder msg = new StringBuilder("开启提醒前，需要完成以下配置：\n");
        if (needA11y) {
            msg.append("\n① 无障碍服务：").append(a11y ? "已开启 ✓" : "未开启 ✗（读取真实打卡时间）");
            msg.append("\n② 电池白名单：");
        } else {
            msg.append("\n① 电池白名单：");
        }
        msg.append(battery ? "已允许 ✓" : "未设置 ✗（防止锁屏闹钟被冻结，要选“不允许优化”）");
        if (!needA11y) {
            msg.append("\n（当前为账号密码登录模式，无需开启无障碍服务）");
        }

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("还不能开启提醒")
                .setMessage(msg.toString())
                .setNegativeButton("稍后再说", null);
        if (needA11y && !a11y && !battery) {
            b.setNeutralButton("去开无障碍", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                    catch (Exception e) { toast("请到 设置→辅助功能 手动开启"); }
                }
            });
            b.setPositiveButton("去设电池白名单", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { confirmBatteryWhitelist(); }
            });
        } else if (needA11y && !a11y) {
            b.setPositiveButton("去开无障碍", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                    catch (Exception e) { toast("请到 设置→辅助功能 手动开启"); }
                }
            });
        } else {
            b.setPositiveButton("去设电池白名单", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { confirmBatteryWhitelist(); }
            });
        }
        b.show();
    }

    /** 直达本 App 的通知设置页（失败回退到应用详情） */
    // v7.1：清掉 v6.6~v6.9 基于错误判断加的"全屏通知/横幅通知授权引导框"。
    // 真相：锁屏弹页靠唯一通知ID + HIGH 渠道（v7.0已根治），与这些开关无关；
    // "通知设置"按钮保留为直接跳转，不再弹误导说明。
    private void openNotificationSettings() {
        doOpenNotificationSettings();
    }

    /** 真正跳转到通知设置页（含鸿蒙专用 Action 与多级回退） */
    private void doOpenNotificationSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception ignored) {
                toast(DeviceInfo.isHuaweiOrHarmony()
                        ? "鸿蒙请到 设置→应用和服务→应用管理→本App→通知管理，全部允许"
                        : "请在系统设置→应用→通知里允许本 App 发送通知");
            }
        }
    }

    /** 先讲清"选不允许"再跳转，避免用户被字面意思误导选反 */
    private void confirmBatteryWhitelist() {
        boolean hm = DeviceInfo.isHuaweiOrHarmony();
        String path = hm
                ? "鸿蒙/华为：跳转后找到本 App，选择【不允许】电池优化；\n"
                  + "若没有该开关，请到 设置→应用和服务→应用管理→本App→耗电详情，"
                  + "关闭“智能省电/电池优化”，并打开“允许后台活动、自启动、关联启动”。"
                : "跳转后在列表里找到本 App，选择【不允许】（即不优化）；\n"
                  + "不要选“允许优化”，否则锁屏后闹钟会被系统冻结、不会提醒。";
        new AlertDialog.Builder(this)
                .setTitle("电池白名单怎么设")
                .setMessage("关键点：要点【不允许 / 不优化】——\n\n" + path)
                .setNegativeButton("取消", null)
                .setPositiveButton("知道了，去设置", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        openBatteryWhitelist();
                    }
                }).show();
    }

    /** 跳转到电池优化白名单设置（鸿蒙/各安卓 ROM 通用，失败回退到应用详情） */
    private void openBatteryWhitelist() {
        try {
            Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(android.net.Uri.parse("package:" + getPackageName()));
                startActivity(i);
                if (DeviceInfo.isHuaweiOrHarmony()) {
                    toast("鸿蒙：请在应用详情里关闭“电池优化/智能省电”，并允许后台活动与自启动");
                }
            } catch (Exception ignored) {
                toast(DeviceInfo.isHuaweiOrHarmony()
                        ? "鸿蒙请到 设置→应用和服务→应用管理→本App→耗电/启动管理，设为手动并全开"
                        : "请在系统设置中手动将本 App 加入电池优化白名单");
            }
        }
    }

    private View withWeight(Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                UiTokens.dp(this, 48), 1f);
        lp.rightMargin = UiTokens.dp(this, 4);
        b.setLayoutParams(lp);
        return b;
    }

    private void addFooter(LinearLayout root) {
        TextView privacy = tv("只在你进入 BYD「今日打卡」页时读取屏幕时间；不代打卡、不上传数据。",
                12, UiTokens.MUTED_FG, false);
        privacy.setGravity(Gravity.CENTER);
        privacy.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        privacy.setPadding(0, UiTokens.dp(this, 16), 0, 0);
        root.addView(privacy);

        // 版本号底部居中，只显示 vX.Y；点击可主动查询蒲公英最新版本（下划线提示可点）
        TextView ver = tv("v" + appVersion(), 12, UiTokens.PRIMARY, false);
        ver.setGravity(Gravity.CENTER);
        ver.setPaintFlags(ver.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        ver.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ver.setPadding(0, UiTokens.dp(this, 6), 0, 0);
        ver.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { checkVersionManually(); }
        });
        root.addView(ver);
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) { return "1.0"; }
    }

    // ---------- 行为 ----------

    private void toggleService() {
        captureWindowInputs();
        boolean turnOn = !Config.isServiceEnabled(this);
        Config.setServiceEnabled(this, turnOn);
        if (turnOn) {
            Scheduler.scheduleAll(this);
            startMonitorService();
            toast("提醒已开启，闹钟已设置");
        } else {
            Scheduler.cancelAll(this);
            Reminder.stop(this);
            stopService(new Intent(this, MonitorService.class));
            toast("提醒已关闭，闹钟已取消");
        }
        rebuildUI();
    }

    private void startMonitorService() {
        Intent svc = new Intent(this, MonitorService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc);
            else startService(svc);
        } catch (Exception e) { toast("服务启动失败: " + e.getMessage()); }
    }

    /** 采集启用开关；提醒时机（模式/分钟）由独立配置弹窗写入，不在这里覆盖 */
    private void captureWindowInputs() {
        for (int i = 0; i < windows.size(); i++) {
            if (winSwitches == null || i >= winSwitches.length) break;
            windows.get(i).enabled = winSwitches[i].isChecked();
        }
    }

    /** 把当前提醒方式勾选即时写入配置 */
    private void persistWays() {
        if (wayBoxes == null) return;
        boolean[] w = new boolean[wayBoxes.length];
        for (int i = 0; i < wayBoxes.length; i++) w[i] = wayBoxes[i].isChecked();
        Config.setWays(this, w);
    }

    private void saveAll() {
        captureWindowInputs();
        Config.saveWindows(this, windows);
        // v5.8：改了班次时间/提醒方式后，清掉当天旧的"判定/补发/响铃"标记，
        // 否则残留标记会让新的到点判定被轮询/闹钟误判为"今日已提醒"而永久跳过。
        Config.clearAllNotified(this);
        persistWays();
        if (swPersistent != null) Config.setPersistentNotification(this, swPersistent.isChecked());
        if (swAutoRemind != null) Config.setAutoOpenOnRemind(this, swAutoRemind.isChecked());
        if (swAutoUnlock != null) Config.setAutoOpenOnUnlock(this, swAutoUnlock.isChecked());
        if (swUnlockAlert != null) Config.setUnlockAlert(this, swUnlockAlert.isChecked());
        Scheduler.scheduleAll(this);
        MonitorService.refreshPersistentNotification(this);
        toast("配置已保存，闹钟已刷新");
    }

    private void rebuildUI() {
        if (rootView != null) {
            rootView.removeAllViews();
            buildUI(rootView);
        }
    }

    /** 清除今日记录：提醒标记 + 已记录时间（与明细标题在一起） */
    private void clearToday() {
        Config.clearAllNotified(this);
        Config.clearTodayTimes(this);
        Config.setPendingUnlockOpen(this, false);
        Config.setPendingAlert(this, false);
        toast("今日提醒记录与已记录时间已清除");
        rebuildUI();
    }

    private void addWindow() {
        captureWindowInputs();
        int n = windows.size() + 1;
        windows.add(new Config.Window("custom_" + System.currentTimeMillis(),
                "卡" + n, "09:00", "09:30", DEFAULT_OFFSET, true));
        Config.saveWindows(this, windows);
        Scheduler.scheduleAll(this);
        MonitorService.refreshPersistentNotification(this);
        rebuildUI();
    }

    private void deleteWindow(final int idx) {
        if (idx < 0 || idx >= windows.size()) return;
        new AlertDialog.Builder(this)
                .setTitle("删除考勤收录时间段")
                .setMessage("确定删除“" + windowLabel(idx) + "”？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        captureWindowInputs();
                        windows.remove(idx);
                        Config.saveWindows(MainActivity.this, windows);
                        Scheduler.scheduleAll(MainActivity.this);
                        MonitorService.refreshPersistentNotification(MainActivity.this);
                        rebuildUI();
                    }
                }).show();
    }

    private void pickWindowTime(final int idx) {
        final Config.Window w = windows.get(idx);
        final int[] sh = parseTime(w.start), eh = parseTime(w.end);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = UiTokens.dp(this, 20);
        box.setPadding(pad, UiTokens.dp(this, 12), pad, UiTokens.dp(this, 4));

        TextView tip = tv("上下滑动选择「" + windowLabel(idx) + "」时段（24 小时制）",
                14, UiTokens.FOREGROUND, false);
        tip.setPadding(0, 0, 0, UiTokens.dp(this, 4));
        box.addView(tip);

        final Wheel start = new Wheel(this, sh[0], sh[1], UiTokens.PRIMARY, "开始");
        final Wheel end = new Wheel(this, eh[0], eh[1], UiTokens.ACCENT, "结束");
        box.addView(start.view);
        box.addView(dividerView());
        box.addView(end.view);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("打卡时段")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        int sh2 = start.hour(), sm2 = start.minute();
                        int eh2 = end.hour(), em2 = end.minute();
                        int startMin = sh2 * 60 + sm2, endMin = eh2 * 60 + em2;
                        if (endMin <= startMin) {
                            toast("结束时间需晚于开始时间，已自动设为开始后 30 分钟");
                            endMin = (startMin + 30) % 1440;
                            eh2 = endMin / 60; em2 = endMin % 60;
                        }
                        w.start = String.format(Locale.CHINA, "%02d:%02d", sh2, sm2);
                        w.end = String.format(Locale.CHINA, "%02d:%02d", eh2, em2);
                        saveAll();
                        rebuildUI();
                    }
                }).create();
        dlg.show();
    }

    private String remindText(Config.Window w) {
        String mode = w.remindMode == Config.Window.MODE_AFTER_START ? "开始后 " : "结束前 ";
        return mode + w.offsetMin + " 分钟 → " + Scheduler.minToHms(Scheduler.remindMin(w));
    }

    /** 配置本班次的提醒时机：结束前 / 开始后 N 分钟（滚轮） */
    private void pickRemindTiming(final int idx) {
        final Config.Window w = windows.get(idx);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = UiTokens.dp(this, 20);
        box.setPadding(pad, UiTokens.dp(this, 12), pad, UiTokens.dp(this, 4));

        box.addView(tv("「" + windowLabel(idx) + "」在什么时候提醒？", 14, UiTokens.FOREGROUND, true));

        final android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        rg.setOrientation(android.widget.RadioGroup.HORIZONTAL);
        android.widget.RadioButton rbEnd = new android.widget.RadioButton(this);
        rbEnd.setText("结束前");
        rbEnd.setId(1);
        android.widget.RadioButton rbStart = new android.widget.RadioButton(this);
        rbStart.setText("开始后");
        rbStart.setId(2);
        rbEnd.setTextColor(UiTokens.FOREGROUND);
        rbStart.setTextColor(UiTokens.FOREGROUND);
        rg.addView(rbEnd, new android.widget.LinearLayout.LayoutParams(
                UiTokens.dp(this, 130), ViewGroup.LayoutParams.WRAP_CONTENT));
        rg.addView(rbStart, new android.widget.LinearLayout.LayoutParams(
                UiTokens.dp(this, 130), ViewGroup.LayoutParams.WRAP_CONTENT));
        rg.check(w.remindMode == Config.Window.MODE_AFTER_START ? 2 : 1);
        box.addView(rg);

        final NumberPicker np = new NumberPicker(this);
        np.setMinValue(0);
        np.setMaxValue(120);
        np.setValue(w.offsetMin);
        np.setWrapSelectorWheel(false);
        np.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        box.addView(np, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView unit = tv("分钟（0 = 准点提醒）", 12, UiTokens.MUTED_FG, false);
        unit.setGravity(Gravity.CENTER);
        box.addView(unit);

        new AlertDialog.Builder(this)
                .setTitle("提醒时机")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        captureWindowInputs();
                        w.remindMode = (rg.getCheckedRadioButtonId() == 2)
                                ? Config.Window.MODE_AFTER_START
                                : Config.Window.MODE_BEFORE_END;
                        w.offsetMin = np.getValue();
                        Config.saveWindows(MainActivity.this, windows);
                        Config.clearAllNotified(MainActivity.this); // v5.8 改时机后清旧标记
                        Scheduler.scheduleAll(MainActivity.this);
                        MonitorService.refreshPersistentNotification(MainActivity.this);
                        rebuildUI();
                    }
                }).show();
    }

    /** iOS 风格时间滚轮：一列小时 + 一列分钟，无分隔线、循环滚动 */
    private static class Wheel {
        final LinearLayout view;
        private final NumberPicker npHour, npMinute;

        Wheel(Context c, int hour, int minute, int accent, String label) {
            view = new LinearLayout(c);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(0, UiTokens.dp(c, 4), 0, UiTokens.dp(c, 4));

            TextView lab = new TextView(c);
            lab.setText(label);
            lab.setTextSize(13);
            lab.setTextColor(accent);
            lab.setGravity(Gravity.CENTER);
            lab.setTypeface(Typeface.DEFAULT_BOLD);
            view.addView(lab);

            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            npHour = wheel(c, 0, 23, hour);
            npMinute = wheel(c, 0, 59, minute);
            TextView colon = new TextView(c);
            colon.setText(":");
            colon.setTextSize(26);
            colon.setTextColor(UiTokens.FOREGROUND);
            colon.setGravity(Gravity.CENTER);
            colon.setPadding(UiTokens.dp(c, 4), 0, UiTokens.dp(c, 4), 0);
            row.addView(npHour, new LinearLayout.LayoutParams(UiTokens.dp(c, 72),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(colon);
            row.addView(npMinute, new LinearLayout.LayoutParams(UiTokens.dp(c, 72),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            view.addView(row);
        }

        int hour() { return npHour.getValue(); }
        int minute() { return npMinute.getValue(); }

        private NumberPicker wheel(Context c, int min, int max, int value) {
            NumberPicker np = new NumberPicker(c);
            np.setMinValue(min);
            np.setMaxValue(max);
            np.setValue(value);
            np.setWrapSelectorWheel(true);
            np.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
            String[] vals = new String[max - min + 1];
            for (int i = min; i <= max; i++) vals[i - min] = String.format(Locale.CHINA, "%02d", i);
            np.setDisplayedValues(vals);
            try {
                java.lang.reflect.Field f = NumberPicker.class.getDeclaredField("mSelectionDivider");
                f.setAccessible(true);
                f.set(np, new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            } catch (Throwable ignored) { }
            return np;
        }
    }

    private int[] parseTime(String hhmm) {
        int[] r = {0, 0};
        try { String[] p = hhmm.split(":"); r[0] = Integer.parseInt(p[0]); r[1] = Integer.parseInt(p[1]); }
        catch (Exception ignored) { }
        return r;
    }

    /** 班次统一按序展示为“卡1 / 卡2…”，不再使用自定义名称 */
    private String windowLabel(int idx) { return "卡" + (idx + 1); }

    // ---------- UI 辅助 ----------

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiTokens.cardBg(this, 20));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, UiTokens.dp(this, 14));
        c.setLayoutParams(lp);
        c.setPadding(UiTokens.dp(this, 16), UiTokens.dp(this, 16),
                UiTokens.dp(this, 16), UiTokens.dp(this, 16));
        return c;
    }

    private void cardTitle(LinearLayout parent, String title, String hint) {
        cardTitle(parent, title, hint, -1);
    }

    /** 带线性图标的卡片标题，年轻有记忆点 */
    private void cardTitle(LinearLayout parent, String title, String hint, int icon) {
        TextView t = tv(title, 18, UiTokens.FOREGROUND, true);
        if (icon >= 0) UiTokens.iconLeft(t, icon, UiTokens.PRIMARY, this);
        parent.addView(t);
        if (!TextUtils.isEmpty(hint)) {
            TextView h = tv(hint, 12, UiTokens.MUTED_FG, false);
            h.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 12));
            parent.addView(h);
        }
    }

    /** 标题行右侧带一个纯图标操作按钮（如“清除”），图标方形不被裁切 */
    private void cardTitleWithAction(LinearLayout parent, String title, String hint,
                                     int icon, View.OnClickListener click) {
        LinearLayout head = row();
        TextView t = tv(title, 18, UiTokens.FOREGROUND, true);
        UiTokens.iconLeft(t, iconForTitle(title), UiTokens.PRIMARY, this);
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(t);
        ImageButton b = UiTokens.iconOnlyButton(this, UiTokens.MUTED, UiTokens.DANGER, icon);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                UiTokens.dp(this, 40), UiTokens.dp(this, 40));
        b.setLayoutParams(bp);
        b.setOnClickListener(click);
        head.addView(b);
        parent.addView(head);
        if (!TextUtils.isEmpty(hint)) {
            TextView h = tv(hint, 12, UiTokens.MUTED_FG, false);
            h.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 12));
            parent.addView(h);
        }
    }

    /** 为卡片标题挑选一个语义图标 */
    private int iconForTitle(String title) {
        if (title.contains("明细")) return Icons.CLOCK;
        if (title.contains("自检")) return Icons.SHIELD;
        if (title.contains("日志")) return Icons.BOLT;
        return Icons.FLAG;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private View dividerView() {
        View v = new View(this);
        v.setBackgroundColor(UiTokens.BORDER);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    private Switch toggleRow(LinearLayout parent, String title, String hint, boolean checked) {
        LinearLayout r = row();
        r.setPadding(0, UiTokens.dp(this, 8), 0, UiTokens.dp(this, 8));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        left.addView(tv(title, 15, UiTokens.FOREGROUND, true));
        left.addView(tv(hint, 12, UiTokens.MUTED_FG, false));
        r.addView(left);
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setMinHeight(UiTokens.dp(this, 48));
        r.addView(sw);
        parent.addView(r);
        return sw;
    }

    private void addEmpty(LinearLayout parent, String text) {
        TextView empty = tv(text, 14, UiTokens.MUTED_FG, false);
        empty.setPadding(0, UiTokens.dp(this, 10), 0, UiTokens.dp(this, 10));
        parent.addView(empty);
    }

    private TextView tv(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private int nowMin() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    private boolean isA11yOn(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (flat == null) return false;
            return flat.contains("com.byd.reminder/.ClockService")
                    || flat.contains("com.byd.reminder/com.byd.reminder.ClockService");
        } catch (Exception e) { return false; }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
