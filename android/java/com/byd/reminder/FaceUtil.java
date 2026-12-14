package com.byd.reminder;

import android.graphics.Bitmap;
import android.media.FaceDetector;

/**
 * 人像检测：判定这张照片里有没有人、脸是否在取景轮廓内。
 *
 * <p>系统 {@link FaceDetector}（不联网、不下模型），图缩到长边 640 再测，百毫秒级。
 * 页面1 的门禁与页面2 的提交按钮都读这个结果。</p>
 */
public final class FaceUtil {

    /** 轮廓判定结果 */
    public static final class Check {
        public final int count;      // 检出人脸数
        public final boolean inside; // 主脸是否落在轮廓内
        Check(int count, boolean inside) { this.count = count; this.inside = inside; }
        public boolean ok() { return count > 0 && inside; }
    }

    private FaceUtil() { }

    public static int countFaces(Bitmap src) { return check(src).count; }

    public static Check check(Bitmap src) {
        if (src == null) return new Check(0, false);
        Bitmap work = null;
        try {
            int w = src.getWidth(), h = src.getHeight();
            float scale = 1f;
            int max = Math.max(w, h);
            if (max > 640) scale = 640f / max;
            int tw = Math.max(64, Math.round(w * scale));
            int th = Math.max(64, Math.round(h * scale));
            work = Bitmap.createScaledBitmap(src, tw, th, true)
                    .copy(Bitmap.Config.RGB_565, false);
            if (work == null) return new Check(0, false);

            FaceDetector fd = new FaceDetector(work.getWidth(), work.getHeight(), 4);
            FaceDetector.Face[] faces = new FaceDetector.Face[4];
            int n = fd.findFaces(work, faces);

            int count = 0;
            float bestConf = 0f;
            android.graphics.PointF best = null;
            for (int i = 0; i < n && i < faces.length; i++) {
                if (faces[i] == null) continue;
                float conf = faces[i].confidence();
                if (conf <= 0.25f) continue;
                count++;
                if (conf > bestConf) {
                    bestConf = conf;
                    android.graphics.PointF mid = new android.graphics.PointF();
                    faces[i].getMidPoint(mid);
                    best = mid;
                }
            }
            boolean inside = false;
            if (best != null) {
                float nx = best.x / work.getWidth();
                float ny = best.y / work.getHeight();
                inside = Math.abs(nx - 0.5f) <= 0.34f && ny >= 0.08f && ny <= 0.74f;
            }
            return new Check(count, inside);
        } catch (Throwable t) {
            return new Check(0, false);
        } finally {
            if (work != null && work != src) {
                try { work.recycle(); } catch (Throwable ignored) { }
            }
        }
    }
}
