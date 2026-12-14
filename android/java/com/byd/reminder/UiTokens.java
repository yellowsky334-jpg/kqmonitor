package com.byd.reminder;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.TextView;

/**
 * v2.0 设计令牌：年轻化配色 —— 保留紫青渐变品牌根基，
 * 提高饱和度、引入暖粉撞色，中性色带紫调，卡片带柔和分层阴影。
 * 所有触控目标 48dp+、带 ripple 反馈。
 */
public final class UiTokens {
    // 品牌色：紫青渐变（来自牛头 logo）略微提饱和
    public static final int PRIMARY      = Color.parseColor("#5D5FEF"); // 靛蓝紫（更亮）
    public static final int PRIMARY_DK   = Color.parseColor("#4338CA");
    public static final int PRIMARY_LT   = Color.parseColor("#EEF0FF");
    public static final int SECONDARY    = Color.parseColor("#06C7B2"); // 青绿（更鲜）
    public static final int ON_PRIMARY   = Color.parseColor("#FFFFFF");

    // 撞色：暖粉/暖橙，用于强调与年轻活力
    public static final int PINK         = Color.parseColor("#FF5C8A"); // 草莓粉
    public static final int PINK_LT      = Color.parseColor("#FFE8F0");
    public static final int ACCENT       = Color.parseColor("#FF7A45"); // 活力橙
    public static final int ON_ACCENT    = Color.parseColor("#FFFFFF");

    // 语义色
    public static final int SUCCESS      = Color.parseColor("#0FB98A"); // 薄荷绿
    public static final int SUCCESS_BG   = Color.parseColor("#E2F9F1");
    public static final int WARNING      = Color.parseColor("#F5A524");
    public static final int WARNING_BG   = Color.parseColor("#FFF3DC");
    public static final int DANGER       = Color.parseColor("#F0455B"); // 活力珊瑚红
    public static final int DANGER_BG    = Color.parseColor("#FFE9ED");
    public static final int ON_DANGER    = Color.parseColor("#FFFFFF");

    // 中性（带极淡紫调，不再是死灰）
    public static final int BACKGROUND   = Color.parseColor("#F5F6FC");
    public static final int SURFACE      = Color.parseColor("#FFFFFF");
    public static final int FOREGROUND   = Color.parseColor("#1E2140");
    public static final int MUTED        = Color.parseColor("#F0F1F9");
    public static final int MUTED_FG     = Color.parseColor("#6B7194");
    public static final int BORDER       = Color.parseColor("#E7E9F5");
    public static final int DISABLED     = Color.parseColor("#A8ACCB");
    public static final int TRANSPARENT_FIELD = Color.parseColor("#00000000");

    private UiTokens() { }

    public static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static int shade(int color, float f) {
        int r = Math.max(0, Math.min(255, Math.round(Color.red(color) * f)));
        int g = Math.max(0, Math.min(255, Math.round(Color.green(color) * f)));
        int b = Math.max(0, Math.min(255, Math.round(Color.blue(color) * f)));
        return Color.rgb(r, g, b);
    }

    /** 圆角实色 drawable */
    public static GradientDrawable rounded(int color, int radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** 圆角描边 drawable */
    public static GradientDrawable outlined(int bg, int strokeColor, int strokeDp, int radiusDp, Context c) {
        GradientDrawable g = rounded(bg, radiusDp, c);
        g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    /** 渐变 drawable（从左到右） */
    public static GradientDrawable gradient(int from, int to, int radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{from, to});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /** 斜向渐变 drawable（左上→右下，更有动感） */
    public static GradientDrawable gradientTLBR(int from, int to, int radiusDp, Context c) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{from, to});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    /**
     * v2.0 卡片背景：柔和分层阴影（偏移 + 模糊）+ 圆角白面。
     * 用 LayerDrawable 叠一层半透明柔和投影，替代扁平无阴影卡片。
     */
    public static Drawable cardBg(Context c, int radiusDp) {
        int r = dp(c, radiusDp);
        GradientDrawable shadow = new GradientDrawable();
        shadow.setShape(GradientDrawable.RECTANGLE);
        shadow.setColor(Color.parseColor("#0A000000")); // 更淡：#14→#0A，避免脏黑边
        shadow.setCornerRadius(r + dp(c, 2));

        GradientDrawable face = new GradientDrawable();
        face.setShape(GradientDrawable.RECTANGLE);
        face.setColor(SURFACE);
        face.setCornerRadius(r);
        face.setStroke(dp(c, 1), BORDER);

        LayerDrawable ld = new LayerDrawable(new Drawable[]{shadow, face});
        int off = dp(c, 3);
        ld.setLayerInset(0, dp(c, 1), dp(c, 2), dp(c, 1), off);
        ld.setLayerInset(1, 0, 0, 0, dp(c, 3));
        return ld;
    }

    /** 带 ripple 的圆角背景 */
    public static Drawable ripple(int color, int radiusDp, Context c) {
        GradientDrawable shape = rounded(color, radiusDp, c);
        ColorStateList sl = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{shade(color, 0.86f), color});
        return new RippleDrawable(sl, shape, null);
    }

    /** 统一按钮：圆角、48dp 高、ripple 按压反馈 */
    public static Button button(Context c, String text, int bg, int fg) {
        Button b = new Button(c);
        b.setText(text);
        b.setTextSize(16);
        b.setAllCaps(false);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setTextColor(fg);
        b.setMinHeight(dp(c, 52));
        b.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        b.setBackground(ripple(bg, 14, c));
        // Material 主题下 Button 默认带 stateListAnimator + elevation，
        // 会渲染出一圈投影、按下时抬升，表现为“按钮底部有阴影/被遮挡”。
        // 我们已用自定义 ripple + 圆角背景，这里关掉系统默认阴影（API 21+）。
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            b.setStateListAnimator(null);
            b.setElevation(0f);
        }
        ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b.setLayoutParams(lp);
        return b;
    }

    /** 纯图标正方形按钮（图标居中，无文字，不会被裁切）——用于删除/清除等紧凑操作 */
    public static ImageButton iconOnlyButton(Context c, int bg, int fg, int icon) {
        ImageButton b = new ImageButton(c);
        b.setImageDrawable(Icons.get(icon, fg));
        b.setScaleType(ImageButton.ScaleType.FIT_CENTER);
        b.setBackground(ripple(bg, 12, c));
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            b.setStateListAnimator(null);
            b.setElevation(0f);
        }
        b.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        return b;
    }

    /** 带线性图标的按钮（图标在文字左侧，随文字着色） */
    public static Button iconButton(Context c, String text, int bg, int fg, int icon) {
        Button b = button(c, text, bg, fg);
        int s = dp(c, 22);
        Drawable d = Icons.get(icon, fg);
        d.setBounds(0, 0, s, s);
        b.setCompoundDrawables(d, null, null, null);
        b.setCompoundDrawablePadding(dp(c, 10));
        return b;
    }

    /** 主按钮：渐变背景 */
    public static Button gradientButton(Context c, String text, int from, int to) {
        Button b = button(c, text, from, ON_PRIMARY);
        b.setBackground(rippleFromGradient(from, to, c));
        return b;
    }

    /** 渐变主按钮 + 线性图标 */
    public static Button gradientIconButton(Context c, String text, int from, int to, int icon) {
        Button b = gradientButton(c, text, from, to);
        int s = dp(c, 22);
        Drawable d = Icons.get(icon, ON_PRIMARY);
        d.setBounds(0, 0, s, s);
        b.setCompoundDrawables(d, null, null, null);
        b.setCompoundDrawablePadding(dp(c, 10));
        return b;
    }

    /** 给 TextView 左侧加线性图标 */
    public static void iconLeft(TextView t, int icon, int color, Context c) {
        int s = dp(c, 16);
        Drawable d = Icons.get(icon, color);
        d.setBounds(0, 0, s, s);
        t.setCompoundDrawables(d, null, null, null);
        t.setCompoundDrawablePadding(dp(c, 6));
    }

    /** 生成指定尺寸的图标 Drawable（用于 compoundDrawables / 按钮图标） */
    public static Drawable iconDrawable(int icon, int color, int sizeDp, Context c) {
        int s = dp(c, sizeDp);
        Drawable d = Icons.get(icon, color);
        d.setBounds(0, 0, s, s);
        return d;
    }

    /** 生成一个只显示图标的 ImageView */
    public static android.widget.ImageView iconView(Context c, int icon, int color, int sizeDp) {
        android.widget.ImageView iv = new android.widget.ImageView(c);
        iv.setImageDrawable(Icons.get(icon, color));
        iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int s = dp(c, sizeDp);
        iv.setLayoutParams(new ViewGroup.LayoutParams(s, s));
        return iv;
    }

    private static Drawable rippleFromGradient(int from, int to, Context c) {
        GradientDrawable shape = gradient(from, to, 14, c);
        ColorStateList sl = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_pressed}, new int[]{}},
                new int[]{shade(from, 0.86f), Color.TRANSPARENT});
        return new RippleDrawable(sl, shape, shape);
    }
}
