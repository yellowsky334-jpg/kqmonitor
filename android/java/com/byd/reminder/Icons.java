package com.byd.reminder;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * v2.0 线性图标系统：统一 2px 描边、圆角端点，取代散落的 emoji 字符。
 * 每个图标在 24×24 视口内绘制，随 TextView 的 textSize 缩放。
 */
public final class Icons {
    public static final int PLAY = 0, STOP = 1, BOLT = 2, MOON = 3,
            SHIELD = 4, BELL = 5, PLUS = 6, REFRESH = 7, TRASH = 8,
            CHECK = 9, CLOCK = 10, FLAG = 11, ALERT = 12, BATTERY = 13,
            TARGET = 14, ROCKET = 15, MUSIC = 16, PHONE = 17,
            EYE = 18, EYE_OFF = 19, USER = 20, LOCK = 21;

    private Icons() { }

    public static Drawable get(int icon, int color) {
        return new IconDrawable(icon, color);
    }

    static final class IconDrawable extends Drawable {
        private final Path path = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean filled;
        // 图标视口是 24×24dp；固有尺寸按屏幕密度换成像素，避免高密度屏上
        // WRAP_CONTENT 的 ImageView 把图标算成 24px（实际只有 ~8dp）而显得过小。
        private static final int INTRINSIC = Math.round(
                24f * Resources.getSystem().getDisplayMetrics().density);

        IconDrawable(int icon, int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            filled = build(icon, path);
            if (filled) paint.setStyle(Paint.Style.FILL);
        }

        /** 返回 true 表示实心图标 */
        private static boolean build(int icon, Path p) {
            switch (icon) {
                case PLAY:
                    p.moveTo(8f, 5f); p.lineTo(19f, 12f); p.lineTo(8f, 19f); p.close();
                    return true;
                case STOP:
                    p.addRect(6f, 6f, 18f, 18f, Path.Direction.CW);
                    return true;
                case BOLT:
                    p.moveTo(13f, 2f); p.lineTo(5f, 13f); p.lineTo(11f, 13f);
                    p.lineTo(10f, 22f); p.lineTo(19f, 10f); p.lineTo(13f, 10f); p.close();
                    return true;
                case MOON:
                    p.moveTo(20f, 15f);
                    p.cubicTo(15f, 17f, 9f, 14f, 8f, 8f);
                    p.cubicTo(11f, 5f, 16f, 5f, 19f, 8f);
                    p.cubicTo(17f, 10f, 17f, 13f, 20f, 15f); p.close();
                    return false;
                case SHIELD:
                    p.moveTo(12f, 3f); p.lineTo(20f, 6f); p.lineTo(20f, 12f);
                    p.cubicTo(20f, 17f, 16f, 20f, 12f, 22f);
                    p.cubicTo(8f, 20f, 4f, 17f, 4f, 12f); p.lineTo(4f, 6f); p.close();
                    return false;
                case BELL:
                    p.moveTo(12f, 3f);
                    p.cubicTo(9f, 3f, 7f, 6f, 7f, 10f); p.lineTo(7f, 14f);
                    p.lineTo(5f, 17f); p.lineTo(19f, 17f); p.lineTo(17f, 14f);
                    p.lineTo(17f, 10f);
                    p.cubicTo(17f, 6f, 15f, 3f, 12f, 3f); p.close();
                    p.moveTo(10f, 20f);
                    p.cubicTo(10f, 21.1f, 10.9f, 22f, 12f, 22f);
                    p.cubicTo(13.1f, 22f, 14f, 21.1f, 14f, 20f);
                    return false;
                case PLUS:
                    p.moveTo(12f, 5f); p.lineTo(12f, 19f);
                    p.moveTo(5f, 12f); p.lineTo(19f, 12f);
                    return false;
                case REFRESH:
                    p.addArc(new RectF(4f, 4f, 20f, 20f), 300f, 280f);
                    p.moveTo(20f, 8f); p.lineTo(20f, 3f); p.lineTo(15f, 3f);
                    return false;
                case TRASH:
                    p.moveTo(4f, 7f); p.lineTo(20f, 7f);
                    p.moveTo(9f, 7f); p.lineTo(9f, 4f); p.lineTo(15f, 4f); p.lineTo(15f, 7f);
                    p.moveTo(6f, 7f); p.lineTo(7f, 21f); p.lineTo(17f, 21f); p.lineTo(18f, 7f);
                    p.moveTo(10f, 11f); p.lineTo(10f, 17f);
                    p.moveTo(14f, 11f); p.lineTo(14f, 17f);
                    return false;
                case CHECK:
                    p.moveTo(4f, 12f); p.lineTo(10f, 18f); p.lineTo(20f, 6f);
                    return false;
                case CLOCK:
                    p.addCircle(12f, 12f, 9f, Path.Direction.CW);
                    p.moveTo(12f, 7f); p.lineTo(12f, 12f); p.lineTo(16f, 14f);
                    return false;
                case FLAG:
                    p.moveTo(5f, 22f); p.lineTo(5f, 3f);
                    p.lineTo(19f, 3f); p.lineTo(16f, 8f); p.lineTo(19f, 13f);
                    p.lineTo(5f, 13f);
                    return false;
                case ALERT:
                    p.moveTo(12f, 3f); p.lineTo(22f, 20f); p.lineTo(2f, 20f); p.close();
                    p.moveTo(12f, 9f); p.lineTo(12f, 14f);
                    p.moveTo(12f, 17.2f); p.lineTo(12.01f, 17.2f);
                    return false;
                case BATTERY:
                    p.addRect(3f, 7f, 19f, 17f, Path.Direction.CW);
                    p.moveTo(22f, 11f); p.lineTo(22f, 15f);
                    p.moveTo(6f, 10f); p.lineTo(6f, 14f);
                    p.moveTo(10f, 10f); p.lineTo(10f, 14f);
                    p.moveTo(14f, 10f); p.lineTo(14f, 14f);
                    return false;
                case TARGET:
                    p.addCircle(12f, 12f, 9f, Path.Direction.CW);
                    p.addCircle(12f, 12f, 5f, Path.Direction.CW);
                    p.addCircle(12f, 12f, 1.5f, Path.Direction.CW);
                    return false;
                case ROCKET:
                    p.moveTo(12f, 2f);
                    p.cubicTo(16f, 6f, 17f, 11f, 15f, 16f); p.lineTo(9f, 16f);
                    p.cubicTo(7f, 11f, 8f, 6f, 12f, 2f); p.close();
                    p.addCircle(12f, 9f, 2f, Path.Direction.CW);
                    p.moveTo(9f, 16f); p.lineTo(6f, 20f); p.lineTo(11f, 18f);
                    p.moveTo(15f, 16f); p.lineTo(18f, 20f); p.lineTo(13f, 18f);
                    return false;
                case MUSIC:
                    p.moveTo(9f, 18f); p.lineTo(9f, 6f); p.lineTo(19f, 4f); p.lineTo(19f, 16f);
                    p.addCircle(6.5f, 18f, 2.5f, Path.Direction.CW);
                    p.addCircle(16.5f, 16f, 2.5f, Path.Direction.CW);
                    return false;
                case PHONE:
                    // 经典话筒轮廓：听筒两端圆润，中段收腰，一笔连贯
                    p.moveTo(6.2f, 3.5f);
                    p.cubicTo(5.4f, 3.5f, 4.7f, 4.1f, 4.6f, 4.9f);
                    p.cubicTo(4.1f, 8.3f, 6.1f, 15.4f, 10.2f, 19.0f);
                    p.cubicTo(10.8f, 19.6f, 11.6f, 19.6f, 12.2f, 19.0f);
                    p.cubicTo(13.6f, 17.5f, 15.0f, 17.1f, 16.4f, 17.6f);
                    p.cubicTo(17.1f, 17.9f, 17.9f, 17.6f, 18.2f, 16.9f);
                    p.lineTo(19.7f, 13.8f);
                    p.cubicTo(20.1f, 13.0f, 19.9f, 12.0f, 19.2f, 11.4f);
                    p.cubicTo(18.4f, 10.7f, 17.4f, 10.5f, 16.5f, 10.8f);
                    p.cubicTo(15.6f, 11.1f, 14.7f, 11.1f, 13.9f, 10.8f);
                    p.cubicTo(13.0f, 10.4f, 12.3f, 9.7f, 11.9f, 8.8f);
                    p.cubicTo(11.5f, 7.9f, 11.5f, 6.9f, 11.8f, 6.0f);
                    p.cubicTo(12.1f, 5.1f, 11.8f, 4.1f, 11.0f, 3.7f);
                    p.cubicTo(10.6f, 3.5f, 10.1f, 3.5f, 9.6f, 3.6f);
                    p.close();
                    return false;
                case EYE:
                    // 眼睛：外轮廓上凸下凹 + 中心瞳孔
                    p.moveTo(2f, 12f);
                    p.cubicTo(5f, 6.5f, 9f, 5f, 12f, 5f);
                    p.cubicTo(15f, 5f, 19f, 6.5f, 22f, 12f);
                    p.cubicTo(19f, 17.5f, 15f, 19f, 12f, 19f);
                    p.cubicTo(9f, 19f, 5f, 17.5f, 2f, 12f); p.close();
                    p.addCircle(12f, 12f, 3f, Path.Direction.CW);
                    return false;
                case EYE_OFF:
                    // 闭眼：弧线 + 斜杠
                    p.moveTo(3f, 4f); p.lineTo(21f, 20f);
                    p.moveTo(9.2f, 6.4f);
                    p.cubicTo(10.1f, 6.1f, 11f, 6f, 12f, 6f);
                    p.cubicTo(15f, 6f, 19f, 7.5f, 22f, 12f);
                    p.cubicTo(20.6f, 14.3f, 18.8f, 15.9f, 16.8f, 16.8f);
                    p.moveTo(7.5f, 8.2f);
                    p.cubicTo(4.4f, 9.7f, 2.5f, 11.4f, 2f, 12f);
                    p.cubicTo(5f, 17.5f, 9f, 19f, 12f, 19f);
                    p.cubicTo(13.2f, 19f, 14.4f, 18.8f, 15.5f, 18.4f);
                    return false;
                case USER:
                    // 用户：头 + 肩
                    p.addCircle(12f, 8f, 3.5f, Path.Direction.CW);
                    p.moveTo(5f, 20f);
                    p.cubicTo(5f, 15.5f, 8f, 13f, 12f, 13f);
                    p.cubicTo(16f, 13f, 19f, 15.5f, 19f, 20f);
                    return false;
                case LOCK:
                    // 锁：锁梁 + 锁体
                    p.moveTo(8f, 10f); p.lineTo(8f, 7f);
                    p.cubicTo(8f, 4.8f, 9.8f, 3f, 12f, 3f);
                    p.cubicTo(14.2f, 3f, 16f, 4.8f, 16f, 7f);
                    p.lineTo(16f, 10f);
                    p.addRect(6f, 10f, 18f, 20f, Path.Direction.CW);
                    p.moveTo(12f, 14f); p.lineTo(12f, 16.5f);
                    return false;
                default:
                    p.addCircle(12f, 12f, 8f, Path.Direction.CW);
                    return false;
            }
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            if (b.isEmpty()) return;
            c.save();
            c.translate(b.left, b.top);
            c.scale(b.width() / 24f, b.height() / 24f);
            c.drawPath(path, paint);
            c.restore();
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return INTRINSIC; }
        @Override public int getIntrinsicHeight() { return INTRINSIC; }
    }
}
