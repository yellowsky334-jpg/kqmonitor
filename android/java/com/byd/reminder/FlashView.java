package com.byd.reminder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 闪屏效果画布（内部自驱动动画，每种效果独立节奏）：
 *  1=光轨流光（原边缘跑马灯，重制为沿圆角轨道奔跑的多色拖尾）
 *  2=逐字闪：一个字占满整屏，逐字切换（带呼吸与四角装饰）
 *  3=《工程师之魂》书页质感：书名 + 副题 + 金线 + 引号水印 + 语录正文 + 页码进度
 *
 * v3.5 统一改为 30fps 渲染循环：帧内容按 frameMs() 切换，帧内 phase 用于淡入与呼吸，
 * 因此画面从"跳变"变为"有节奏的呼吸"，同时保留首帧即显示第一条内容的行为。
 */
public class FlashView extends View {
    public static final int EFFECT_MARQUEE = 1;
    public static final int EFFECT_TEXT = 2;
    public static final int EFFECT_FUN = 3;

    private final int effect;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int frame = 0;
    private boolean running = true;
    private long frameStart;
    private long frameDuration = 2000L;
    private final long loopStart = System.currentTimeMillis();

    /** 逐字闪：一字一屏，逐个切换 */
    private static final String BIG_CHARS = "牛马打卡啦！不打卡绩效扣5%快去打卡";

    /**
     * 《工程师之魂——比亚迪三十而立(1994-2024)》（中信出版集团，比亚迪官方唯一授权图书）
     * 书中原文，共 25 条。逐条来源：
     *  - 用户指定两段落（叙事原文）
     *  - "迪窝"公众号书摘（含配书页图）：落泪段、"羞答答的玫瑰"段
     *  - QQ阅读官方正版连载：王传方早年段落
     *  - "全球资产配置管家"公众号整理的《工程师之魂》94 条原文摘编（金句与叙事）
     *  - 黄金屋/三民书店书摘、"周末读书"书摘（股东大会讲话、总工程师自述）
     *  - 用户指定："这是员工食堂做出来的饭菜？…这饭菜特别好吃"
     * 前 16 条为叙事原文（较长），其后为金句。自动折行由 drawBook 处理。
     */
    private static final String[] BYD_QUIPS = {
            // —— 叙事原文（16 段）——
            "比如某个年度业绩不理想，整个奖金比例压缩，员工的收入都低于预期。他觉得作为领头人没有尽到责任，想到这一点，看到一些场景，他会流泪。这是他真实而脆弱的一面，虽然很少流露。",
            "哥哥王传方比王传福大5岁。他读书时成绩不错，但父亲去世后，为了养家，只能辍学，顶替父亲的岗位进了榨油厂。工作一年多后，为了挣更多钱，他出来做木工。因为从小耳濡目染，又师从父亲的徒弟，所以学了一身本领。做一整天的工，能挣两块六毛钱。",
            "比亚迪监事会主席李永钊与王传福相识20多年。在他的眼里，王传福在技术上很张扬、硬气，做事果断、坚毅，但内心柔软、重情义。李永钊说：“王总会一直记着你、想着你，时常为人考虑，让人在不经意间被感动。他有柔情的一面，就像羞答答的玫瑰在静悄悄地开。”",
            "王传福在创办公司之初就说，企业家对技术人员要有耐心，不能今天投入，6个月就要获得利润；技术人员不会拍马屁，对他们的想法要以支持为主，失败了也没关系，再试一次可能就成功了。",
            "王传福喜欢与研发人员交流，经常带着他们去车间，边走边讨论技术。他也经常请研发人员吃饭，不是到大排档随便炒几个菜，而是去安静优雅的酒店包厢，边吃边让每个人谈技术、谈问题。",
            "比亚迪买了一辆搭载AMT的奔驰车，放在办公楼前，供大家拆解学习。大家舍不得拆。王传福拿起一把钥匙在车身上用力划了几道说：“这下你们就敢拆了！拆下来做研究，反复拆几次不就会了吗？”",
            "今天在很多大型企业，普通员工要见到总裁并不容易。不过在比亚迪，也有入职仅8周的新员工就有机会当面向他汇报。汇报前，轨道交通事业部内部做过4次预演。如果粗枝大叶，几乎没有可能逃脱他的“法眼”。",
            "在创业之初那个机会遍地的时代，比亚迪的选择不是什么赚钱就做什么，也不只是擅长做什么就做什么，还包含了该做什么就做什么的初心。",
            "2021年全球缺芯，制动专用芯片严重缺货。当时很多家汽车企业的一把手亲自到比亚迪借芯片。为了减少中国汽车行业的损失，比亚迪将自己节省出来的各类芯片无偿借给长城、一汽、长安、广汽、蔚来、小鹏、理想、奇瑞、吉利等十多家车企救急。",
            "在确保企业活下去的同时，在关键技术领域不懈地投入研发，哪怕有的技术一时用不上也不放弃，而是放到鱼池里继续养，由此形成技术鱼池。技术是要养的，要一直养，当需要时再捞出来。",
            "王传福不用开会、不到市场、不在工厂的时候，主要在阅读，也常常沉思。他有一个自己的世界，一个自己希望创造的世界。和大家在一起的时候，共创这个世界；独处的时候，独创这个世界。",
            "在2024年的股东大会上，巴菲特谈起与老友芒格的往事时说：“在做出投资决定时，芒格只有两次和我拍了桌子，让我买买买，一次是入股比亚迪，另一次是入股Costco。在投资这两家公司的重要时刻，芒格都是对的。”",
            "2016年年底，在墨西哥举行的C40城市气候领导小组市长峰会上，王传福再谈竞争。他说：“市场经济的核心就是竞争，竞争才能产生繁荣。竞争是自然规律，只有积极拥抱，积极参与才能真正走出来。”",
            "比亚迪人坚持认为，在因与果的逻辑关系链条中，长期起决定性作用的因素是技术。技术就是比亚迪的基因。从生产到管理，从大战略到小项目，一切都可以技术化，也就是用科学的态度，找出事物之间严密的因果关系，循此而行。",
            "在把产品打造成国际一流品牌的过程中，我们把各种参差不齐的变量，通过聪明的设计、聪明的控制，通过小米加步枪的设备，加以克服，最后做出一致性的产品。比亚迪不仅理解什么叫品质，更懂什么是品质的敌人。",
            "这是员工食堂做出来的饭菜？对对对是的。这饭菜特别好吃。",
            // —— 金句（9 条）——
            "我首先是一个工程师，然后才是一个企业家",
            "真正的资产，是会计师和报表上看不到的",
            "技术，它一就是一，二就是二；有就有，没有就没有；行就行，不行就不行",
            "把管理技术化，把战略技术化，把每个问题的解决方法技术化",
            "战略不能赌，每一步都是经过大量的数据分析、科学验证的",
            "技术壁垒都是给后来者营造的一种恐惧，逼你放弃。一旦真正打死了一只老虎，剩下的老虎就会都变成纸老虎",
            "长期来看，无错可犯或许才是悲哀，因为一切早已固化",
            "技术可以改变世界。只不过，往往越是重要的改变，越是不合常规。但如果半途而废，梦想和泡影无异",
            "我们的梦想很简单，就是要真的让人类、让环境、让社会持续、更环保"
    };

    private static final int[] COLORS = {
            Color.parseColor("#FF1744"), Color.parseColor("#FFB300"),
            Color.parseColor("#00E676"), Color.parseColor("#2979FF"),
            Color.parseColor("#D500F9"), Color.parseColor("#FF6D00"),
            Color.parseColor("#00E5FF"), Color.parseColor("#FF4081")
    };

    // 书页主题色：墨蓝底 + 暖金装饰 + 米白正文（深色场景，锁屏下足够亮）
    private static final int BOOK_GOLD  = Color.parseColor("#E8C766");
    private static final int BOOK_PAPER = Color.parseColor("#F4EEE0");
    private static final int BOOK_INK   = Color.parseColor("#0A0E1B");
    private static final int BOOK_INK2  = Color.parseColor("#1B2340");

    /** 单一 30fps 循环：到点切内容，其余时间靠 phase 做淡入/呼吸/流光 */
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long now = System.currentTimeMillis();
            if (now - frameStart >= frameDuration) {
                frame++;
                frameStart = now;
                frameDuration = frameMs();
            }
            invalidate();
            postDelayed(this, 33L);
        }
    };

    private long frameMs() {
        if (effect == EFFECT_MARQUEE) return 1700L;   // 光轨：只用于颜色轮换节奏
        if (effect == EFFECT_TEXT) return 900L;       // 逐字：一字一屏，稍慢看得清
        // 书页：短金句约 2.6s；长段落按字数给时间但压到 6.5s 内，
        // 确保 30s 自动关闭前能看到多段（旧版长段落 10s+，像卡在一段）
        String s = BYD_QUIPS[quoteIndex()];
        if (s.length() <= 24) return 2600L;
        return Math.min(6500L, s.length() * 58L);
    }

    /** 当前语录索引：ticker 里先 frame++，故减 1；并做正数取模 */
    private int quoteIndex() {
        int n = BYD_QUIPS.length;
        return ((frame - 1) % n + n) % n;
    }

    public FlashView(Context c, int effect) {
        super(c);
        this.effect = effect;
        setBackgroundColor(BOOK_INK);
        frameStart = System.currentTimeMillis();
        frameDuration = frameMs();
        post(ticker);
    }

    /** 兼容外部调用：动画已内部自驱动，这里只触发重绘 */
    public void setTick(int t) { invalidate(); }

    @Override protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = System.currentTimeMillis();
        float p = frameDuration > 0 ? (float) (now - frameStart) / frameDuration : 1f;
        if (p < 0f) p = 0f;
        if (p > 1f) p = 1f;
        if (effect == EFFECT_MARQUEE) { drawMarquee(cv, w, h, now); return; }
        if (effect == EFFECT_TEXT) { drawOneCharFull(cv, w, h, p, now); return; }
        if (effect == EFFECT_FUN) { drawBook(cv, w, h, p); }
    }

    /** 深色底：上浅下深的斜向渐变，作为三种效果的统一基底 */
    private void inkBackground(Canvas cv, int w, int h, int from, int to) {
        paint.setShader(new LinearGradient(0, 0, w, h, from, to, Shader.TileMode.CLAMP));
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        cv.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }

    /**
     * 效果 1：光轨流光。
     * 一条圆角轨道 + 沿轨道奔跑的多色光点拖尾（连续位移，不再逐格跳），
     * 中心是呼吸的"打卡提醒"与品牌行，兼顾强提醒的亮度与精致度。
     */
    private void drawMarquee(Canvas cv, int w, int h, long now) {
        inkBackground(cv, w, h, Color.parseColor("#0B0714"), Color.parseColor("#1A0D2C"));

        float m = Math.min(w, h) * 0.11f;
        RectF track = new RectF(m, m, w - m, h - m);
        float corner = Math.min(w, h) * 0.13f;
        Path path = new Path();
        path.addRoundRect(track, corner, corner, Path.Direction.CW);
        PathMeasure pm = new PathMeasure(path, true);
        float len = pm.getLength();

        // 轨道底线
        paint.setAlpha(255);
        paint.setColor(Color.parseColor("#2E2347"));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.006f));
        cv.drawPath(path, paint);

        // 拖尾光点：head 连续前进，尾点沿路径后退并衰减
        float cycle = 1700L;
        float head = ((now - loopStart) % 1700L) / cycle;
        int tail = 16;
        float[] pos = new float[2];
        float dot = Math.min(w, h) * 0.034f;
        paint.setStyle(Paint.Style.FILL);
        for (int i = tail - 1; i >= 0; i--) {
            float t = head - i * 0.015f;
            t = ((t % 1f) + 1f) % 1f;
            pm.getPosTan(t * len, pos, null);
            float k = 1f - (float) i / tail;
            int col = COLORS[(i + frame) % COLORS.length];
            paint.setColor(col);
            paint.setAlpha((int) (235 * k * k));
            paint.setShadowLayer(dot * 1.7f * k, 0, 0, col);
            cv.drawCircle(pos[0], pos[1], dot * (0.45f + 0.55f * k), paint);
        }
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setAlpha(255);

        // 中心呼吸文字
        float pulse = 0.5f + 0.5f * (float) Math.sin((now - loopStart) / 260.0);
        float ts = Math.min(w * 0.13f, h * 0.10f) * (0.96f + 0.04f * pulse);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextSize(ts);
        paint.setFakeBoldText(true);
        paint.setColor(Color.WHITE);
        paint.setShadowLayer(ts * 0.45f, 0, 0, Color.parseColor("#5D5FEF"));
        Paint.FontMetrics fm = paint.getFontMetrics();
        cv.drawText("打卡提醒", w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, paint);
        paint.setShadowLayer(0, 0, 0, 0);

        paint.setTypeface(Typeface.DEFAULT);
        paint.setFakeBoldText(false);
        paint.setTextSize(ts * 0.30f);
        paint.setColor(Color.parseColor("#C3B6F0"));
        cv.drawText("B Y D   ·   该 去 打 卡 了", w / 2f, h / 2f + ts * 0.85f, paint);
    }

    /** 效果 2：逐字闪。一字一屏 + 呼吸缩放 + 四角角标，保留高对比大字 */
    private void drawOneCharFull(Canvas cv, int w, int h, float p, long now) {
        inkBackground(cv, w, h, Color.parseColor("#0C0A1A"), Color.parseColor("#1D1033"));

        char ch = BIG_CHARS.charAt(frame % BIG_CHARS.length());
        int c = COLORS[frame % COLORS.length];
        float scale = 1f + 0.035f * (float) Math.sin((now - loopStart) / 200.0);
        float fade = p < 0.15f ? p / 0.15f : 1f;

        paint.setColor(c);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextSize(Math.min(w, h) * 0.72f * scale);
        paint.setFakeBoldText(true);
        paint.setAlpha((int) (255 * fade));
        paint.setShadowLayer(Math.min(w, h) * 0.10f, 0, 0, c);
        Paint.FontMetrics fm = paint.getFontMetrics();
        cv.drawText(String.valueOf(ch), w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, paint);
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setAlpha(255);

        // 四角角标：让"闪"有设计框，而不是裸大字
        paint.setColor(Color.parseColor("#6C63FF"));
        paint.setAlpha(190);
        paint.setStrokeWidth(Math.max(2f, Math.min(w, h) * 0.004f));
        float m = Math.min(w, h) * 0.06f, L = Math.min(w, h) * 0.075f;
        cv.drawLine(m, m, m + L, m, paint); cv.drawLine(m, m, m, m + L, paint);
        cv.drawLine(w - m - L, m, w - m, m, paint); cv.drawLine(w - m, m, w - m, m + L, paint);
        cv.drawLine(m, h - m, m + L, h - m, paint); cv.drawLine(m, h - m - L, m, h - m, paint);
        cv.drawLine(w - m - L, h - m, w - m, h - m, paint);
        cv.drawLine(w - m, h - m - L, w - m, h - m, paint);
        paint.setAlpha(255);

        paint.setTypeface(Typeface.DEFAULT);
        paint.setFakeBoldText(false);
        paint.setTextSize(Math.min(w, h) * 0.034f);
        paint.setColor(Color.parseColor("#C9C2F0"));
        cv.drawText("B Y D   ·   打 卡 提 醒", w / 2f, h - Math.min(w, h) * 0.10f, paint);
    }

    /**
     * 书页顶部的迷你书封图（纯 Canvas 自绘，无外部图片依赖）：
     * 深红封面 + 烫金双线边框 + 左侧书脊 + 竖排书名"工程师之魂" + 年份。
     * 带柔和偏移阴影，让小封面在墨蓝底上有实体书的厚度感。
     */
    private void drawBookCover(Canvas cv, float cx, float top, float cw, float ch) {
        float left = cx - cw / 2f;
        float right = left + cw;
        float bottom = top + ch;
        float radius = Math.max(2f, cw * 0.045f);
        float spineW = cw * 0.13f;

        // 柔和偏移阴影（有 offset + blur，不是零偏移光晕）
        paint.setStyle(Paint.Style.FILL);
        paint.setShadowLayer(radius * 1.6f, radius * 0.5f, radius * 0.9f,
                Color.parseColor("#99000000"));
        paint.setColor(Color.parseColor("#6E1020"));
        cv.drawRoundRect(new RectF(left, top, right, bottom), radius, radius, paint);
        paint.setShadowLayer(0, 0, 0, 0);

        // 封面深红竖向渐变
        paint.setShader(new LinearGradient(left, top, right, bottom,
                Color.parseColor("#9E2434"), Color.parseColor("#4A0C18"),
                Shader.TileMode.CLAMP));
        cv.drawRoundRect(new RectF(left, top, right, bottom), radius, radius, paint);
        paint.setShader(null);

        // 左侧书脊：更深的红 + 上下两道烫金横箍
        paint.setColor(Color.parseColor("#360810"));
        cv.drawRect(left, top, left + spineW, bottom, paint);
        paint.setColor(BOOK_GOLD);
        paint.setAlpha(210);
        float bandH = Math.max(1.5f, ch * 0.012f);
        cv.drawRect(left, top + ch * 0.10f, left + spineW, top + ch * 0.10f + bandH, paint);
        cv.drawRect(left, bottom - ch * 0.10f - bandH, left + spineW,
                bottom - ch * 0.10f, paint);
        paint.setAlpha(255);

        // 烫金双线边框
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(BOOK_GOLD);
        paint.setAlpha(225);
        paint.setStrokeWidth(Math.max(1f, cw * 0.012f));
        cv.drawRoundRect(new RectF(left + cw * 0.05f, top + ch * 0.035f,
                right - cw * 0.05f, bottom - ch * 0.035f), radius * 0.6f, radius * 0.6f, paint);
        paint.setAlpha(120);
        paint.setStrokeWidth(Math.max(0.8f, cw * 0.006f));
        cv.drawRoundRect(new RectF(left + cw * 0.09f, top + ch * 0.065f,
                right - cw * 0.09f, bottom - ch * 0.065f), radius * 0.5f, radius * 0.5f, paint);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);

        // 封面文字：顶部英文标识，中部竖排书名，底部年份
        float textCx = left + spineW + (cw - spineW) / 2f;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(BOOK_GOLD);
        paint.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));

        paint.setTextSize(Math.max(7f, cw * 0.10f));
        Paint.FontMetrics bm = paint.getFontMetrics();
        cv.drawText("BYD", textCx, top + ch * 0.13f - (bm.ascent + bm.descent) / 2f, paint);

        float nameSize = Math.max(9f, cw * 0.175f);
        paint.setTextSize(nameSize);
        String name = "工程师之魂";
        float charGap = nameSize * 1.04f;
        float blockH = charGap * name.length();
        float startY = top + ch * 0.50f - blockH / 2f + nameSize * 0.34f;
        for (int i = 0; i < name.length(); i++) {
            cv.drawText(String.valueOf(name.charAt(i)), textCx, startY + charGap * i, paint);
        }

        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(Math.max(6f, cw * 0.075f));
        paint.setAlpha(210);
        cv.drawText("1994—2024", textCx, bottom - ch * 0.10f, paint);
        paint.setAlpha(255);
    }

    /**
     * 效果 3：《工程师之魂》书页。
     * 墨蓝底 + 中心暖光 → 迷你书封 + 金色书名与副题 → 金线 →
     * 引号水印 + 米白语录正文（淡入淡出）→ 底部页码与阅读进度条。
     */
    private void drawBook(Canvas cv, int w, int h, float p) {
        inkBackground(cv, w, h, BOOK_INK, BOOK_INK2);
        paint.setAlpha(255);
        paint.setShader(new RadialGradient(w / 2f, h * 0.44f, Math.max(w, h) * 0.62f,
                Color.parseColor("#3A321A"), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        float pad = Math.min(w, h) * 0.085f;
        float cx = w / 2f;

        // —— 顶部：迷你书封图 + 书名 + 副题 + 金线 ——
        float coverH = Math.min(w, h) * 0.17f;
        float coverW = coverH * 0.72f;
        float coverTop = pad * 0.35f;
        drawBookCover(cv, cx, coverTop, coverW, coverH);

        float titleSize = Math.min(w * 0.082f, UiTokens.dp(getContext(), 34));
        paint.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        paint.setTextSize(titleSize);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        paint.setColor(BOOK_GOLD);
        paint.setAlpha(255);
        paint.setShadowLayer(titleSize * 0.30f, 0, 0, Color.parseColor("#806B2E"));
        float titleY = coverTop + coverH + titleSize * 0.95f;
        cv.drawText("《工程师之魂》", cx, titleY, paint);
        paint.setShadowLayer(0, 0, 0, 0);

        paint.setTypeface(Typeface.DEFAULT);
        paint.setFakeBoldText(false);
        paint.setTextSize(Math.max(13f, titleSize * 0.32f));
        paint.setColor(BOOK_PAPER);
        paint.setAlpha(195);
        Paint.FontMetrics sfm = paint.getFontMetrics();
        float subY = titleY - (sfm.ascent + sfm.descent) / 2f + titleSize * 0.82f;
        cv.drawText("BYD · 三十而立　1994—2024", cx, subY, paint);
        paint.setAlpha(255);

        float lineY = subY + titleSize * 0.55f;
        float halfLine = Math.min(w * 0.30f, titleSize * 4.5f);
        paint.setColor(BOOK_GOLD);
        paint.setAlpha(155);
        paint.setStrokeWidth(Math.max(1.5f, titleSize * 0.035f));
        paint.setStyle(Paint.Style.STROKE);
        cv.drawLine(cx - halfLine, lineY, cx - halfLine * 0.14f, lineY, paint);
        cv.drawLine(cx + halfLine * 0.14f, lineY, cx + halfLine, lineY, paint);
        paint.setStyle(Paint.Style.FILL);
        cv.drawCircle(cx, lineY, Math.max(2f, titleSize * 0.055f), paint);
        paint.setAlpha(255);

        // —— 正文区尺寸 ——
        String s = BYD_QUIPS[quoteIndex()];
        int maxPer = s.length() > 24 ? 13 : 9;
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < s.length(); i += maxPer) {
            lines.add(s.substring(i, Math.min(i + maxPer, s.length())));
        }
        float quoteTop = lineY + titleSize * 0.95f;
        float quoteBottom = h - pad - titleSize * 1.45f;
        float availH = Math.max(titleSize, quoteBottom - quoteTop);
        int maxChars = 1;
        for (String ln : lines) maxChars = Math.max(maxChars, ln.length());
        float size = Math.min(w * 0.90f / maxChars, availH / lines.size());
        size = Math.min(size, Math.min(w, h) * 0.085f);

        // 引号水印（正文背后，低透明度）
        paint.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));
        paint.setTextSize(Math.min(w, h) * 0.30f);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(BOOK_GOLD);
        paint.setAlpha(26);
        cv.drawText("“", pad * 0.55f, quoteTop + size * 1.5f, paint);
        paint.setAlpha(255);

        // 正文淡入 → 停留 → 淡出，切换不再硬跳
        float fade = p < 0.12f ? p / 0.12f : (p > 0.90f ? (1f - p) / 0.10f : 1f);
        fade = Math.max(0.15f, Math.min(1f, fade));
        paint.setTypeface(Typeface.create(Typeface.SERIF, Typeface.NORMAL));
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(BOOK_PAPER);
        paint.setFakeBoldText(false);
        paint.setAlpha((int) (255 * fade));
        paint.setShadowLayer(size * 0.22f, 0, 0, Color.BLACK);
        Paint.FontMetrics fm = paint.getFontMetrics();
        float lh = size * 1.32f;
        float blockTop = quoteTop + (availH - lh * lines.size()) / 2f;
        float baseOffset = -(fm.ascent + fm.descent) / 2f;
        for (int i = 0; i < lines.size(); i++) {
            cv.drawText(lines.get(i), cx,
                    blockTop + lh * i + lh / 2f + baseOffset, paint);
        }
        paint.setShadowLayer(0, 0, 0, 0);
        paint.setAlpha(255);

        // —— 底部：页码 + 阅读进度 ——
        int total = BYD_QUIPS.length;
        int cur = quoteIndex() + 1;
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(Math.max(13f, titleSize * 0.32f));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setColor(BOOK_GOLD);
        paint.setAlpha(215);
        // 以进度条为锚点放在底部内，页码在其上方，二者都不会越出屏幕
        float barY = h - pad - titleSize * 0.35f;
        float footerY = barY - titleSize * 0.62f;
        cv.drawText(cur + " / " + total, cx, footerY, paint);
        paint.setAlpha(255);

        float barW = Math.min(w * 0.42f, titleSize * 9f);
        paint.setStrokeWidth(Math.max(2f, titleSize * 0.05f));
        paint.setColor(Color.parseColor("#4A3F22"));
        cv.drawLine(cx - barW / 2f, barY, cx + barW / 2f, barY, paint);
        paint.setColor(BOOK_GOLD);
        cv.drawLine(cx - barW / 2f, barY,
                cx - barW / 2f + barW * ((float) cur / total), barY, paint);
    }
}
