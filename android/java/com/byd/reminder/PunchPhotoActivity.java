package com.byd.reminder;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Camera;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 打卡 · 页面1：全屏取景（v7.6 交互）+ 圆形人脸框。
 *
 * <p>拍完立刻本机判定：
 * 有人脸 → 存相册并直接进打卡页（不用再点按钮）；
 * 无人脸 → 丢掉这张、回到取景状态，只给一句提示。</p>
 */
public class PunchPhotoActivity extends Activity {

    public static final String EXTRA_PHOTO_URI = "photo_uri";
    public static final String EXTRA_FACE_COUNT = "face_count";
    public static final String EXTRA_FACE_OK = "face_ok";

    private static final int REQ_CAMERA = 3101;

    private Camera camera;
    private int cameraId = 1;
    private SurfaceView preview;
    private SurfaceHolder holder;
    private CircleFrameView frame;
    private ImageView shotView;
    private TextView tvState;
    private Button shutter, flipBtn;

    private boolean busy = false;
    private final Handler ui = new Handler();
    private final SimpleDateFormat tsFmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("");
        if (Camera.getNumberOfCameras() < 2) cameraId = 0;

        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(Color.parseColor("#07080C"));
        setContentView(stage);

        preview = new SurfaceView(this);
        holder = preview.getHolder();
        holder.setType(SurfaceHolder.SURFACE_TYPE_NORMAL);
        holder.addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { startPreview(); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { startPreview(); }
            @Override public void surfaceDestroyed(SurfaceHolder h) { }
        });
        stage.addView(preview, match());

        frame = new CircleFrameView(this);
        stage.addView(frame, match());

        shotView = new ImageView(this);
        shotView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        shotView.setVisibility(View.GONE);
        stage.addView(shotView, match());

        stage.addView(scrimTop(), topParams());
        stage.addView(topBar(), topBarParams());
        stage.addView(bottomBar(), bottomParams());

        requestCameraIfNeeded();
    }

    // ---------- 顶部 ----------

    private View scrimTop() {
        View v = new View(this);
        v.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xCC000000, 0x00000000}));
        return v;
    }

    private FrameLayout.LayoutParams topParams() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                UiTokens.dp(this, 150), Gravity.TOP);
    }

    private View topBar() {
        FrameLayout bar = new FrameLayout(this);

        TextView title = new TextView(this);
        title.setText("拍照");
        title.setTextSize(20);
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL);
        tlp.leftMargin = UiTokens.dp(this, 22);
        bar.addView(title, tlp);

        flipBtn = UiTokens.iconButton(this, "切换", 0x33FFFFFF, Color.WHITE, Icons.REFRESH);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL);
        flp.rightMargin = UiTokens.dp(this, 16);
        bar.addView(flipBtn, flp);
        flipBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { flipCamera(); }
        });
        return bar;
    }

    private FrameLayout.LayoutParams topBarParams() {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 76), Gravity.TOP);
        lp.topMargin = UiTokens.dp(this, 6);
        return lp;
    }

    // ---------- 底部 ----------

    private View bottomBar() {
        FrameLayout bottom = new FrameLayout(this);
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE6000000, 0x00000000}));
        bottom.addView(scrim, match());

        tvState = new TextView(this);
        tvState.setTextSize(13);
        tvState.setTextColor(0xB3FFFFFF);
        tvState.setGravity(Gravity.CENTER);
        tvState.setText("请将面部对准圆圈内");
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP);
        slp.topMargin = UiTokens.dp(this, 22);
        bottom.addView(tvState, slp);

        FrameLayout shutterWrap = new FrameLayout(this);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 110), Gravity.TOP);
        wlp.topMargin = UiTokens.dp(this, 50);
        bottom.addView(shutterWrap, wlp);

        View ring = new View(this);
        GradientDrawable ringBg = new GradientDrawable();
        ringBg.setShape(GradientDrawable.OVAL);
        ringBg.setColor(Color.TRANSPARENT);
        ringBg.setStroke(UiTokens.dp(this, 3), 0x66FFFFFF);
        ring.setBackground(ringBg);
        shutterWrap.addView(ring, new FrameLayout.LayoutParams(UiTokens.dp(this, 84),
                UiTokens.dp(this, 84), Gravity.CENTER));

        shutter = new Button(this);
        shutter.setAllCaps(false);
        shutter.setBackground(UiTokens.gradient(UiTokens.PRIMARY, UiTokens.SECONDARY, 40, this));
        if (Build.VERSION.SDK_INT >= 21) {
            shutter.setStateListAnimator(null);
            shutter.setElevation(0f);
        }
        shutterWrap.addView(shutter, new FrameLayout.LayoutParams(UiTokens.dp(this, 66),
                UiTokens.dp(this, 66), Gravity.CENTER));
        shutter.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { takePhoto(); }
        });

        return bottom;
    }

    private FrameLayout.LayoutParams bottomParams() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                UiTokens.dp(this, 190), Gravity.BOTTOM);
    }

    private FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    // ---------- 相机 ----------

    private void startPreview() {
        if (camera == null || holder == null || holder.getSurface() == null) return;
        int vw = preview.getWidth(), vh = preview.getHeight();
        if (vw <= 0 || vh <= 0) return;
        try {
            camera.setPreviewDisplay(holder);
            Camera.Parameters p = camera.getParameters();
            p.setPreviewFormat(android.graphics.ImageFormat.NV21);
            float target = (float) vw / vh;
            Camera.Size pv = best(p.getSupportedPreviewSizes(), target);
            if (pv != null) p.setPreviewSize(pv.width, pv.height);
            Camera.Size pic = best(p.getSupportedPictureSizes(), target);
            if (pic != null) p.setPictureSize(pic.width, pic.height);
            camera.setParameters(p);
            camera.setDisplayOrientation(displayOrientation());
            camera.startPreview();
        } catch (Throwable t) {
            toast("相机预览不可用：" + t.getMessage());
        }
    }

    private Camera.Size best(List<Camera.Size> sizes, float target) {
        if (sizes == null || sizes.isEmpty()) return null;
        Camera.Size pick = null;
        float diff = Float.MAX_VALUE;
        for (Camera.Size s : sizes) {
            float aspect = (float) s.width / s.height;
            float d = Math.min(Math.abs(aspect - target), Math.abs(1f / aspect - target));
            if (d < diff) { diff = d; pick = s; }
        }
        return pick;
    }

    private int displayOrientation() {
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(cameraId, info);
        int deg;
        switch (getWindowManager().getDefaultDisplay().getRotation()) {
            case android.view.Surface.ROTATION_90:  deg = 90;  break;
            case android.view.Surface.ROTATION_180: deg = 180; break;
            case android.view.Surface.ROTATION_270: deg = 270; break;
            default:                                deg = 0;   break;
        }
        if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
            return (360 - (info.orientation + deg) % 360) % 360;
        }
        return (info.orientation - deg + 360) % 360;
    }

    private void openCamera() {
        if (camera != null) return;
        try {
            camera = Camera.open(cameraId);
        } catch (Throwable t) {
            if (cameraId != 0) {
                try { camera = Camera.open(0); cameraId = 0; } catch (Throwable ignored) { }
            }
        }
    }

    private void releaseCamera() {
        if (camera == null) return;
        try { camera.setPreviewCallback(null); camera.stopPreview(); } catch (Throwable ignored) { }
        try { camera.release(); } catch (Throwable ignored) { }
        camera = null;
    }

    private void flipCamera() {
        if (Camera.getNumberOfCameras() < 2) { toast("这台设备只有一个摄像头"); return; }
        releaseCamera();
        cameraId = (cameraId == 0) ? 1 : 0;
        openCamera();
        startPreview();
        backToPreview();
    }

    @Override protected void onResume() {
        super.onResume();
        openCamera();
        preview.post(new Runnable() {
            @Override public void run() { startPreview(); }
        });
    }

    @Override protected void onPause() {
        releaseCamera();
        super.onPause();
    }

    private void takePhoto() {
        if (busy) return;
        if (camera == null) { openCamera(); startPreview(); }
        if (camera == null) { toast("打不开相机，检查相机权限"); return; }
        busy = true;
        shutter.setAlpha(0.5f);
        try {
            camera.takePicture(null, null, new Camera.PictureCallback() {
                @Override public void onPictureTaken(byte[] data, Camera cam) {
                    handlePhoto(data);
                    try { cam.startPreview(); } catch (Throwable ignored) { }
                }
            });
        } catch (Throwable t) {
            busy = false;
            shutter.setAlpha(1f);
            toast("拍照失败：" + t.getMessage());
        }
    }

    private void handlePhoto(byte[] data) {
        Bitmap raw = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (raw == null) {
            busy = false;
            shutter.setAlpha(1f);
            toast("照片解析失败，重拍一次");
            return;
        }
        Bitmap rotated = rotateBy(raw, pictureRotation());
        final Bitmap shot = cameraId != 0 ? mirror(rotated) : rotated;

        new Thread(new Runnable() {
            @Override public void run() {
                final FaceUtil.Check c = FaceUtil.check(shot);
                if (c.ok()) {
                    final Uri uri = saveToGallery(shot);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            busy = false;
                            shutter.setAlpha(1f);
                            if (uri == null) {
                                toast("照片保存失败，重拍一张");
                                backToPreview();
                                return;
                            }
                            frame.setLocked(true);
                            tvState.setText("已识别，进入打卡");
                            Intent i = new Intent(PunchPhotoActivity.this, PunchLocationActivity.class);
                            i.putExtra(EXTRA_PHOTO_URI, uri.toString());
                            i.putExtra(EXTRA_FACE_COUNT, c.count);
                            i.putExtra(EXTRA_FACE_OK, true);
                            startActivity(i);
                            finish();
                        }
                    });
                } else {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            busy = false;
                            shutter.setAlpha(1f);
                            backToPreview();
                            toast(c.count == 0 ? "未检测到人脸，请重新拍摄" : "人脸需在圆圈内");
                        }
                    });
                }
            }
        }).start();
    }

    /** 没通过：丢掉这张，回到取景 */
    private void backToPreview() {
        shotView.setVisibility(View.GONE);
        shotView.setImageDrawable(null);
        frame.setLocked(false);
        tvState.setText("请将面部对准圆圈内");
        tvState.setTextColor(0xB3FFFFFF);
        try { if (camera != null) camera.startPreview(); } catch (Throwable ignored) { }
    }

    private int pictureRotation() {
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(cameraId, info);
        return info.orientation;
    }

    private Bitmap mirror(Bitmap src) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postScale(-1f, 1f, src.getWidth() / 2f, src.getHeight() / 2f);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    private Bitmap rotateBy(Bitmap src, int degrees) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(degrees);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    private Uri saveToGallery(Bitmap bmp) {
        try {
            String name = "打卡照片_" + tsFmt.format(new Date()) + ".jpg";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/毛概打卡助手");
            }
            Uri uri = getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;
            OutputStream os = getContentResolver().openOutputStream(uri);
            if (os == null) return null;
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, os);
            os.flush();
            os.close();
            return uri;
        } catch (Throwable t) {
            return null;
        }
    }

    private void requestCameraIfNeeded() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_CAMERA) {
            openCamera();
            preview.post(new Runnable() {
                @Override public void run() { startPreview(); }
            });
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------- 正圆取景框 ----------

    static class CircleFrameView extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean locked = false;

        CircleFrameView(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(UiTokens.dp(c, 3));
            ring.setColor(Color.parseColor("#3E8EF7"));
            glow.setStyle(Paint.Style.STROKE);
            glow.setStrokeWidth(UiTokens.dp(c, 9));
            glow.setColor(0x334A9BFF);
            mask.setColor(0x59000000);
            clear.setXfermode(new android.graphics.PorterDuffXfermode(
                    android.graphics.PorterDuff.Mode.CLEAR));
        }

        void setLocked(boolean ok) {
            locked = ok;
            ring.setColor(ok ? UiTokens.SUCCESS : Color.parseColor("#3E8EF7"));
            glow.setColor(ok ? 0x330FB98A : 0x334A9BFF);
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float r = Math.min(w, h) * 0.48f;
            float cx = w / 2f;
            float cy = h * 0.42f;

            int layer = cv.saveLayer(0, 0, w, h, null, Canvas.ALL_SAVE_FLAG);
            cv.drawRect(0, 0, w, h, mask);
            cv.drawCircle(cx, cy, r, clear);
            cv.restoreToCount(layer);

            cv.drawCircle(cx, cy, r, glow);
            cv.drawCircle(cx, cy, r, ring);
        }
    }
}
