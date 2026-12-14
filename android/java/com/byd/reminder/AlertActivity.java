package com.byd.reminder;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 锁屏可见的全屏提醒：
 *  - 来电模式（mode=call）：模拟语音来电，头像 + "打卡提醒 正在呼叫" + 接听/挂断圆形按钮；
 *  - 闪屏模式（默认）：经典红屏 / 边缘跑马灯 / 循环闪动文字 / 趣味打工魂（单选效果）。
 * 两种模式都只有一个"关闭提醒并去打卡"按钮：点它即停铃/震/闪光并打开 BYD。
 * 空白点击、返回键、超时自动关闭，一律等同该按钮（关闭即去打卡）。
 */
public class AlertActivity extends Activity {
    private final Handler h = new Handler();
    private FrameLayout root;
    private int tick = 0;
    private boolean fromUnlock = false;
    private boolean callMode = false;
    private int flashEffect = 0;
    private FlashView flashView;
    private Runnable anim;
    private PowerManager.WakeLock screenWakeLock;

    @Override protected void onCreate(Bundle b) {
        // ★关键：setTurnScreenOn/setShowWhenLocked 必须在 super.onCreate 之前调用，
        // 窗口创建前设置才会被系统写入 WindowManager 标志；放 super 之后在部分 ROM 上失效。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        super.onCreate(b);

        // 主动强制点亮屏幕（幂等，前台时机由 onResume/onWindowFocusChanged 再请求）
        wakeUpScreen("onCreate");

        String title = getIntent().getStringExtra("title");
        String content = getIntent().getStringExtra("content");
        if (title == null) title = "打卡提醒";
        if (content == null) content = "";
        fromUnlock = getIntent().getBooleanExtra("fromUnlock", false);
        String mode = getIntent().getStringExtra("mode");
        callMode = "call".equals(mode)
                || (mode == null && Config.isSimulateCall(this));
        flashEffect = Config.getFlashEffect(this);

        // 锁屏点亮 + 屏幕常亮：确保锁屏也能看到闪屏/来电页
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);

        // ★v6.5：区分页面是被系统 fullScreenIntent 代弹（微信来电通道，锁屏可穿透）
        // 还是 App 自己 startActivity 拉起（后台启动限制可能被拦/盖在键盘锁下）。
        boolean fromFullScreen = getIntent().getBooleanExtra("fromFullScreen", false);
        Config.appendDiag(getApplicationContext(),
                "[页面] 启动来源=" + (fromFullScreen ? "★系统fullScreenIntent代弹" : "App自行拉起")
                        + " 键盘锁=" + isKeyguardLockedNow());

        root = new FrameLayout(this);
        root.setClickable(true);
        // 点任意空白处 = 关闭提醒并去打卡（单一语义）
        root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeAll(true); }
        });

        if (callMode) buildCallUI(title);
        else buildFlashUI(title, content);

        setContentView(root);
        Config.appendDiag(getApplicationContext(),
                "[页面] 提醒页已显示（" + (callMode ? "来电式" : "闪屏式") + "）");

        boolean[] ways = Config.getWays(this);
        final boolean backlight = ways[Config.WAY_BACKLIGHT];
        anim = new Runnable() {
            @Override public void run() {
                boolean dark = tick % 2 == 1;
                if (!callMode && flashEffect == 0) {
                    root.setBackgroundColor(dark ? Color.parseColor("#7F1D1D") : UiTokens.DANGER);
                }
                if (flashView != null) flashView.setTick(tick);
                if (backlight) {
                    try {
                        WindowManager.LayoutParams lp = getWindow().getAttributes();
                        lp.screenBrightness = dark ? 0.25f : 1.0f;
                        getWindow().setAttributes(lp);
                    } catch (Exception ignored) { }
                }
                tick++;
                h.postDelayed(this, 480);
            }
        };
        h.postDelayed(anim, 300);
        h.postDelayed(new Runnable() {
            @Override public void run() { closeAll(true); }
        }, 30000); // 30 秒自动关闭并去打卡（来电式给足接听时间）
    }

    /**
     * 来电式界面（v3.6 重制）：深空氛围背景 + 品牌标识 + 双层呼吸光环头像 +
     * 来电声波（唯一主动效）+ 标题/呼叫态 + 带偏移阴影的话筒接听按钮。
     * 仍严格保持"单一按钮"：点按钮/任意处/返回/超时都=关闭并去打卡。
     */
    private void buildCallUI(String title) {
        // 深空紫 → 墨青斜向渐变，比旧版更沉稳，衬托青绿来电主体
        root.setBackground(UiTokens.gradientTLBR(
                Color.parseColor("#120A2E"), Color.parseColor("#082C38"), 0, this));

        // 顶部柔光斑：大范围半透明青色，给深色底一点纵深（不是装饰性渐变文字）
        View glow = new View(this);
        android.graphics.drawable.GradientDrawable glowBg =
                new android.graphics.drawable.GradientDrawable();
        glowBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        glowBg.setColor(Color.parseColor("#124A62"));
        glow.setBackground(glowBg);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(
                UiTokens.dp(this, 420), UiTokens.dp(this, 420));
        gp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        gp.topMargin = -UiTokens.dp(this, 150);
        root.addView(glow, gp);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        root.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 品牌标识：细字 + 字距，下方一条青色短线收口
        TextView brand = new TextView(this);
        brand.setText("B Y D   ·   打 卡 提 醒");
        brand.setTextColor(Color.parseColor("#5EE7D6"));
        brand.setTextSize(12);
        brand.setLetterSpacing(0.14f);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setGravity(Gravity.CENTER);
        brand.setPadding(0, 0, 0, UiTokens.dp(this, 10));
        box.addView(brand);

        View brandLine = new View(this);
        brandLine.setBackgroundColor(Color.parseColor("#3A6E77"));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                UiTokens.dp(this, 40), Math.max(1, UiTokens.dp(this, 1)));
        blp.bottomMargin = UiTokens.dp(this, 42);
        brandLine.setLayoutParams(blp);
        box.addView(brandLine);

        // 头像区：外扩散环 + 内呼吸光 + 圆角头像，三者同心（统一圆角矩形，视觉一致）
        final int av = UiTokens.dp(this, 132);
        final float avCorner = UiTokens.dp(this, 36);      // 头像/光环统一圆角半径
        final FrameLayout avatarWrap = new FrameLayout(this);
        LinearLayout.LayoutParams awp = new LinearLayout.LayoutParams(av, av);
        awp.bottomMargin = UiTokens.dp(this, 26);
        avatarWrap.setLayoutParams(awp);

        final View ring = new View(this);                 // 向外扩散的描边环（圆角雷达式）
        android.graphics.drawable.GradientDrawable ringBg =
                new android.graphics.drawable.GradientDrawable();
        ringBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        ringBg.setCornerRadius(avCorner);
        ringBg.setStroke(Math.max(2, UiTokens.dp(this, 2)), Color.parseColor("#5EE7D6"));
        ring.setBackground(ringBg);
        avatarWrap.addView(ring, new FrameLayout.LayoutParams(av, av, Gravity.CENTER));

        final View halo = new View(this);                 // 头像背后的呼吸柔光（圆角）
        android.graphics.drawable.GradientDrawable haloBg =
                new android.graphics.drawable.GradientDrawable();
        haloBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        haloBg.setCornerRadius(avCorner);
        haloBg.setColor(Color.parseColor("#335D5FEF"));
        halo.setBackground(haloBg);
        avatarWrap.addView(halo, new FrameLayout.LayoutParams(av, av, Gravity.CENTER));

        ImageView avatar = new ImageView(this);
        avatar.setImageResource(R.mipmap.ic_launcher);
        avatar.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // 白色圆角卡片 + 青绿描边，图标本身用圆角轮廓裁切，避免方角图标盖住圆角
        android.graphics.drawable.GradientDrawable avBg =
                new android.graphics.drawable.GradientDrawable();
        avBg.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        avBg.setCornerRadius(avCorner);
        avBg.setColor(Color.WHITE);
        avBg.setStroke(UiTokens.dp(this, 3), Color.parseColor("#06C7B2"));
        avatar.setBackground(avBg);
        if (Build.VERSION.SDK_INT >= 21) {
            avatar.setClipToOutline(true);               // 图标随圆角背景一起裁切
        }
        int inner = UiTokens.dp(this, 118);
        avatarWrap.addView(avatar, new FrameLayout.LayoutParams(inner, inner, Gravity.CENTER));
        box.addView(avatarWrap);

        // 来电声波：5 根竖线错峰跳动，是这一页唯一的主动效
        final LinearLayout wave = new LinearLayout(this);
        wave.setOrientation(LinearLayout.HORIZONTAL);
        wave.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams wvp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiTokens.dp(this, 26));
        wvp.bottomMargin = UiTokens.dp(this, 16);
        wave.setLayoutParams(wvp);
        final View[] bars = new View[5];
        for (int i = 0; i < bars.length; i++) {
            View bar = new View(this);
            android.graphics.drawable.GradientDrawable bb =
                    new android.graphics.drawable.GradientDrawable();
            bb.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            bb.setColor(Color.parseColor("#5EE7D6"));
            bb.setCornerRadius(UiTokens.dp(this, 2));
            bar.setBackground(bb);
            LinearLayout.LayoutParams bp2 = new LinearLayout.LayoutParams(
                    UiTokens.dp(this, 3), UiTokens.dp(this, 26));
            bp2.leftMargin = UiTokens.dp(this, 3);
            bp2.rightMargin = UiTokens.dp(this, 3);
            bar.setLayoutParams(bp2);
            wave.addView(bar);
            bars[i] = bar;
        }
        box.addView(wave);

        // 单一动画循环：同时驱动光环呼吸、扩散环、声波与呼叫省略号
        final TextView[] subRef = new TextView[1];
        final Runnable pulse = new Runnable() {
            int t = 0;
            @Override public void run() {
                // 内光晕柔和呼吸
                float s = 1.0f + 0.14f * (float) Math.sin(t * Math.PI / 18.0);
                halo.setScaleX(s); halo.setScaleY(s);
                halo.setAlpha(0.9f - (s - 1.0f) * 1.6f);
                // 外环扩散：0→1 循环，越大越淡
                float q = (t % 36) / 36f;
                float rs = 1.0f + 0.55f * q;
                ring.setScaleX(rs); ring.setScaleY(rs);
                ring.setAlpha(0.75f * (1f - q));
                // 声波错峰跳动
                for (int i = 0; i < bars.length; i++) {
                    float v = 0.35f + 0.65f * (float) Math.abs(
                            Math.sin((t - i * 2) * Math.PI / 11.0));
                    bars[i].setScaleY(v);
                }
                // 呼叫省略号循环
                if (subRef[0] != null) {
                    int dots = (t / 12) % 4;
                    StringBuilder sb = new StringBuilder("正在呼叫");
                    for (int i = 0; i < dots; i++) sb.append('·');
                    subRef[0].setText(sb.toString());
                }
                t++;
                h.postDelayed(this, 55);
            }
        };
        h.post(pulse);

        TextView who = new TextView(this);
        who.setText(title);
        who.setTextColor(Color.WHITE);
        who.setTextSize(30);
        who.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        who.setGravity(Gravity.CENTER);
        box.addView(who);

        TextView sub = new TextView(this);
        sub.setText("正在呼叫");
        sub.setTextColor(Color.parseColor("#A8BFE0"));
        sub.setTextSize(15);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, UiTokens.dp(this, 6), 0, UiTokens.dp(this, 44));
        box.addView(sub);
        subRef[0] = sub;

        // 接听按钮：青绿渐变胶囊 + 话筒图标 + 真实偏移阴影
        Button answer = new Button(this);
        answer.setText("接听并去打卡");
        answer.setAllCaps(false);
        answer.setTextColor(Color.WHITE);
        answer.setTextSize(17);
        answer.setTypeface(answer.getTypeface(), Typeface.BOLD);
        answer.setPadding(UiTokens.dp(this, 16), 0, UiTokens.dp(this, 16), 0);
        answer.setBackground(callButtonBg());
        if (Build.VERSION.SDK_INT >= 21) answer.setStateListAnimator(null);
        int iconSize = UiTokens.dp(this, 20);
        android.graphics.drawable.Drawable phone = Icons.get(Icons.PHONE, Color.WHITE);
        phone.setBounds(0, 0, iconSize, iconSize);
        answer.setCompoundDrawables(phone, null, null, null);
        answer.setCompoundDrawablePadding(UiTokens.dp(this, 10));
        answer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeAll(true); }
        });
        box.addView(answer, new LinearLayout.LayoutParams(
                UiTokens.dp(this, 280), UiTokens.dp(this, 60)));

        TextView tip = new TextView(this);
        tip.setText("点击即关闭提醒并打开 BYD 打卡 · 30 秒后自动执行");
        tip.setTextColor(Color.parseColor("#8093B0"));
        tip.setTextSize(12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, UiTokens.dp(this, 20), 0, 0);
        box.addView(tip);
    }

    /** 来电接听按钮背景：偏移柔和阴影层 + 青绿渐变面 + 按压 ripple */
    private android.graphics.drawable.Drawable callButtonBg() {
        int r = UiTokens.dp(this, 30);
        android.graphics.drawable.GradientDrawable shadow =
                new android.graphics.drawable.GradientDrawable();
        shadow.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        shadow.setColor(Color.parseColor("#663AF0D8"));
        shadow.setCornerRadius(r);

        android.graphics.drawable.GradientDrawable face =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{Color.parseColor("#12D9C0"), Color.parseColor("#06A98F")});
        face.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        face.setCornerRadius(r);

        android.content.res.ColorStateList sl = new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{Color.parseColor("#33FFFFFF"), Color.TRANSPARENT});
        android.graphics.drawable.RippleDrawable ripple =
                new android.graphics.drawable.RippleDrawable(sl, face, face);

        android.graphics.drawable.LayerDrawable ld =
                new android.graphics.drawable.LayerDrawable(
                        new android.graphics.drawable.Drawable[]{shadow, ripple});
        ld.setLayerInset(0, UiTokens.dp(this, 2), UiTokens.dp(this, 5),
                UiTokens.dp(this, 2), 0);
        ld.setLayerInset(1, 0, 0, 0, UiTokens.dp(this, 5));
        return ld;
    }

    /** 闪屏式界面：按单选效果渲染；画布铺满全屏，底部浮半透明控制条 */
    private void buildFlashUI(String title, String content) {
        root.setBackgroundColor(UiTokens.DANGER);

        if (flashEffect >= 1) {
            // 跑马灯 / 逐字闪 / 打工魂：画布铺满整个屏幕（真正全屏强提醒）
            flashView = new FlashView(this, flashEffect);
            root.addView(flashView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // 底部控制条：标题 + 唯一按钮，半透明底不挡住全屏效果
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setGravity(Gravity.CENTER);
        // 竖直渐变蒙层：上透下深，既露出全屏画面，又托住文字与按钮
        android.graphics.drawable.GradientDrawable barGrad =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{Color.TRANSPARENT, Color.parseColor("#E6000000")});
        bar.setBackground(barGrad);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.gravity = Gravity.BOTTOM;
        bar.setLayoutParams(bp);
        bar.setPadding(0, UiTokens.dp(this, 14), 0, UiTokens.dp(this, 20));
        bar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeAll(true); }
        });

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(Color.WHITE);
        t1.setTextSize(flashEffect >= 1 ? 18 : 28);
        t1.setGravity(Gravity.CENTER);
        t1.setPadding(UiTokens.dp(this, 20), 0, UiTokens.dp(this, 20), UiTokens.dp(this, 6));
        bar.addView(t1);

        if (flashEffect == 0) {
            TextView t2 = new TextView(this);
            t2.setText(content);
            t2.setTextColor(Color.WHITE);
            t2.setTextSize(17);
            t2.setGravity(Gravity.CENTER);
            t2.setPadding(UiTokens.dp(this, 22), UiTokens.dp(this, 6),
                    UiTokens.dp(this, 22), UiTokens.dp(this, 12));
            bar.addView(t2);
        }

        // 唯一按钮：关闭提醒并去打卡（点空白/返回/超时也走同一逻辑）
        // 渐变胶囊主按钮，在深色蒙层上更聚焦、更有质感
        Button primary = UiTokens.gradientIconButton(this, "关闭提醒 · 去打卡",
                UiTokens.DANGER, Color.parseColor("#FF7A45"), Icons.ROCKET);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                UiTokens.dp(this, 300), UiTokens.dp(this, 56));
        pp.topMargin = UiTokens.dp(this, 8);
        pp.gravity = Gravity.CENTER;
        primary.setLayoutParams(pp);
        primary.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeAll(true); }
        });
        bar.addView(primary);

        TextView hint = new TextView(this);
        hint.setText("点任意处关闭并去打卡 · 30 秒后自动执行");
        hint.setTextColor(flashEffect >= 1 ? Color.parseColor("#CCCCCC") : Color.WHITE);
        hint.setTextSize(12);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, UiTokens.dp(this, 12), 0, 0);
        bar.addView(hint);

        root.addView(bar);
    }

    /**
     * 强制点亮屏幕并尝试解开键盘锁——锁屏能看到全屏提醒的关键。
     * 幂等：可被 onCreate/onResume/onWindowFocusChanged 多次调用，只在未持有时 acquire。
     * 记录 isInteractive() 屏幕真实状态，便于日志直接判断到底亮没亮。
     */
    private void wakeUpScreen(String from) {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                boolean before = pm.isInteractive();
                if (screenWakeLock == null) {
                    screenWakeLock = pm.newWakeLock(
                            PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                    | PowerManager.ACQUIRE_CAUSES_WAKEUP
                                    | PowerManager.ON_AFTER_RELEASE,
                            "bydreminder:alert_screen");
                    screenWakeLock.setReferenceCounted(false);
                }
                if (!screenWakeLock.isHeld()) screenWakeLock.acquire(35000L);
                boolean after = pm.isInteractive();
                Config.appendDiag(getApplicationContext(), "[亮屏] " + from
                        + " before=" + before + " after=" + after
                        + " held=" + (screenWakeLock != null && screenWakeLock.isHeld()));
            }
        } catch (Throwable t) {
            Config.appendDiag(getApplicationContext(), "[亮屏] " + from + " 点亮失败=" + t);
        }
        // ★v6.4：绝不主动 dismiss 键盘锁！用户反馈"锁屏自检弹出的是手机解锁密码界面"——
        // requestDismissKeyguard 在设了密码/PIN的锁屏上会先弹出系统密码解锁界面，
        // 把我们的提醒页盖在下面，用户看到的是密码盘而不是闪屏。
        // 正确做法：只用 showWhenLocked（Manifest + setShowWhenLocked）让 Activity 直接
        // 显示在锁屏之上，完全不碰键盘锁，让密码盘没有机会被触发。
        // 仅记录锁屏状态用于诊断，不做任何解锁动作。
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
                if (km != null) {
                    Config.appendDiag(getApplicationContext(), "[亮屏] " + from
                            + " 键盘锁=" + km.isKeyguardLocked()
                            + " 安全锁=" + km.isKeyguardSecure()
                            + "（仅记录，不主动解锁）");
                }
            }
        } catch (Throwable t) {
            Config.appendDiag(getApplicationContext(), "[亮屏] " + from + " 读锁屏状态失败=" + t);
        }
    }

    /** 读取当前键盘锁状态（v6.5 日志用，不改任何锁屏行为） */
    private boolean isKeyguardLockedNow() {
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (Throwable t) { return false; }
    }

    // ★前台焦点时机再次请求亮屏：onCreate 阶段的 acquire 常被系统判定为后台请求而忽略，
    // 页面真正进入前台/获得焦点时再请求一次，命中率最高（来电类 App 通用做法）。
    @Override protected void onResume() {
        super.onResume();
        wakeUpScreen("onResume");
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) wakeUpScreen("onFocus");
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        wakeUpScreen("onNewIntent");
    }

    /** 关闭页面并停止所有提醒，随后打开打卡APP */
    private void closeAll(boolean openByd) {
        try { Reminder.stop(getApplicationContext()); } catch (Exception ignored) { }
        Config.setPendingAlert(this, false);
        Config.appendDiag(getApplicationContext(), "[按钮] 关闭提醒，openByd=" + openByd);
        if (openByd) {
            // 关键：用前台 Activity 自身作为 context 启动 BYD，后台限制最松；
            // 必须在 finish() 之前调用，Activity 还处于前台才有豁免。
            AppLauncher.open(this);
        }
        finish();
    }

    @Override public void onBackPressed() { closeAll(true); }

    @Override protected void onDestroy() {
        h.removeCallbacksAndMessages(null);
        try {
            if (screenWakeLock != null && screenWakeLock.isHeld()) screenWakeLock.release();
            screenWakeLock = null;
        } catch (Throwable ignored) { }
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
        } catch (Exception ignored) { }
        super.onDestroy();
    }
}
