package com.byd.reminder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Activity;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 真实打卡页截屏留证服务（MediaProjection）。
 *
 * 边界：
 *  - 只在收到 {@link #ACTION_CAPTURE} 广播时截取「当前真实屏幕」，不合成、不伪造、不改坐标；
 *  - 触发源是 ClockService 对 BYD 打卡页真实打卡时间的识别，且仅在用户主动开启开关后；
 *  - 截图直接存相册，不加水印、不联网、不上传；
 *  - 每天最多一张（由 Config.captured_date 去重）。
 *
 * 授权：启动前需 MainActivity 通过 MediaProjectionManager 拿到用户授权 resultCode/data。
 */
public class ScreenCaptureService extends Service {

    public static final String ACTION_CAPTURE = "com.byd.reminder.SCREEN_CAPTURE_NOW";
    private static final String CHANNEL = "byd_capture_keepalive";
    private static final int NOTIF_ID = 9001;

    private MediaProjection projection;
    private ImageReader imageReader;
    private VirtualDisplay virtualDisplay;
    private int width, height, density;
    private boolean capturing = false;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_CAPTURE.equals(i.getAction())) {
                captureOnce();
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        startAsForeground();
        IntentFilter f = new IntentFilter(ACTION_CAPTURE);
        if (Build.VERSION.SDK_INT >= 34) {
            registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, f);
        }
        Config.setCaptureReady(this, true);
        Config.appendDiag(this, "[截屏服务] 已启动并等待打卡触发");
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && projection == null) {
            int resultCode = intent.getIntExtra("resultCode", 0);
            Intent data = intent.getParcelableExtra("data");
            if (resultCode == Activity.RESULT_OK && data != null) {
                try {
                    MediaProjectionManager mpm =
                            (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                    projection = mpm.getMediaProjection(resultCode, data);
                    prepareVirtualDisplay();
                    Config.appendDiag(this, "[截屏服务] MediaProjection 授权成功，虚拟屏就绪 "
                            + width + "x" + height);
                } catch (Throwable t) {
                    Config.appendDiag(this, "[截屏服务] 授权失败=" + t.getMessage());
                    stopSelf();
                }
            }
        }
        // 授权被系统回收时保活重启；权限仍需用户重新授权（系统行为，无法绕过）
        return START_STICKY;
    }

    private void prepareVirtualDisplay() {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        width = m.widthPixels;
        height = m.heightPixels;
        density = m.densityDpi;
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        virtualDisplay = projection.createVirtualDisplay(
                "byd_capture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader.getSurface(), null, null);
    }

    /** 截取当前屏幕一次并存相册 */
    private synchronized void captureOnce() {
        if (projection == null || imageReader == null) {
            Config.appendDiag(this, "[截屏服务] 未授权，跳过截屏");
            return;
        }
        if (capturing) return;
        capturing = true;
        try {
            Image image = imageReader.acquireLatestImage();
            if (image == null) {
                Config.appendDiag(this, "[截屏服务] 无可用帧，跳过");
                return;
            }
            Bitmap bmp = imageToBitmap(image);
            image.close();
            if (bmp == null) {
                Config.appendDiag(this, "[截屏服务] 帧转换失败");
                return;
            }
            saveToGallery(bmp);
            Config.markCapturedToday(this);
            Config.setLastLog(this, "已自动截取 BYD 打卡页并存入相册（真实屏幕，每天一张）");
            Config.appendDiag(this, "[截屏服务] 已保存真实打卡页截图到相册");
        } catch (Throwable t) {
            Config.appendDiag(this, "[截屏服务] 截屏异常=" + t.getMessage());
        } finally {
            capturing = false;
        }
    }

    private Bitmap imageToBitmap(Image image) {
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length == 0) return null;
        ByteBuffer buffer = planes[0].getBuffer();
        int pixelStride = planes[0].getPixelStride();
        int rowStride = planes[0].getRowStride();
        int rowPadding = rowStride - pixelStride * width;
        Bitmap bmp = Bitmap.createBitmap(
                width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
        bmp.copyPixelsFromBuffer(buffer);
        Bitmap crop = Bitmap.createBitmap(bmp, 0, 0, width, height);
        if (crop != bmp) bmp.recycle();
        return crop;
    }

    private void saveToGallery(Bitmap bmp) throws Exception {
        saveBitmapToGallery(this, bmp);
    }

    /**
     * 公共：把一帧真实屏幕Bitmap存入相册。仅在角落叠加「年-月-日 时:分:秒」时间标记，
     * 不改动屏幕内容本身、不联网、不上传。供无障碍原生截屏与低版本服务共用。
     */
    public static void saveBitmapToGallery(Context c, Bitmap bmp) throws Exception {
        Date now = new Date();
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(now);
        String name = "打卡留证_" + ts + ".png";
        Bitmap out = drawTimeStamp(c, bmp, now);
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/毛概打卡助手");
        }
        Uri uri = c.getContentResolver().insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IllegalStateException("MediaStore 返回空 URI");
        OutputStream os = c.getContentResolver().openOutputStream(uri);
        if (os == null) throw new IllegalStateException("无法打开输出流");
        out.compress(Bitmap.CompressFormat.PNG, 100, os);
        os.flush();
        os.close();
    }

    /** 在截图右下角叠加醒目的时间水印：yyyy-MM-dd HH:mm:ss */
    private static Bitmap drawTimeStamp(Context c, Bitmap src, Date when) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawBitmap(src, 0, 0, null);

        String text = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(when);
        float textSize = Math.max(28f, Math.min(src.getWidth(), src.getHeight()) / 22f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(textSize);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        float tw = p.measureText(text);
        float padX = textSize * 0.6f, padY = textSize * 0.4f;
        float boxW = tw + padX * 2, boxH = textSize + padY * 2;
        float left = src.getWidth() - boxW - textSize * 0.6f;
        float top = src.getHeight() - boxH - textSize * 0.6f;

        // 半透明深色底，保证任意背景下时间都清晰可读
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(Color.parseColor("#B3000000"));
        cv.drawRoundRect(left, top, left + boxW, top + boxH, textSize * 0.3f, textSize * 0.3f, bg);
        p.setColor(Color.WHITE);
        cv.drawText(text, left + padX, top + padY + textSize * 0.82f, p);
        return out;
    }

    private void startAsForeground() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "截图留证", NotificationManager.IMPORTANCE_MIN);
            ch.setDescription("仅在低版本安卓上待命，用于打卡查询页截图；截图后立即保存，不录制、不上传。");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                Build.VERSION.SDK_INT >= 23
                        ? PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
                        : PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Notification n = b.setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("截图留证待命")
                .setContentText("识别到打卡查询页时自动截一张存入相册（不录制、不上传）")
                .setContentIntent(pi)
                .setOngoing(false)
                .build();
        startForeground(NOTIF_ID, n);
    }

    @Override public void onDestroy() {
        try { unregisterReceiver(receiver); } catch (Throwable ignored) { }
        try { if (virtualDisplay != null) virtualDisplay.release(); } catch (Throwable ignored) { }
        try { if (imageReader != null) imageReader.close(); } catch (Throwable ignored) { }
        try { if (projection != null) projection.stop(); } catch (Throwable ignored) { }
        Config.setCaptureReady(this, false);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
