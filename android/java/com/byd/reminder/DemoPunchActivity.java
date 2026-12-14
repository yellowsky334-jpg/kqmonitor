package com.byd.reminder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.Camera;
import android.media.FaceDetector;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 「打卡流程演示」页面 —— 纯界面/流程仿真，不是打卡工具。
 *
 * 硬性边界（写死，不可通过配置关闭）：
 *  1. 页面全程醒目展示「模拟演示 · 非真实打卡 · 不提交」标识；
 *  2. 定位仅读取系统当前位置并只读展示，不修改坐标、不提供地图选点、不做浮动、不绕过任何风控；
 *  3. 「提交」按钮仅弹出说明，不连接任何后台、不发送任何数据；
 *  4. 拍照与页面截图一律强制叠加「模拟演示」水印，不能生成可用于冒充真实打卡的凭证；
 *  5. 厂区/时间校验仅为本地流程演示，不调用官方判定接口。
 */
public class DemoPunchActivity extends Activity {

    private static final int REQ_CAMERA = 3001;
    private static final int REQ_LOC_AND_STORE = 3002;

    private Camera camera;
    /** 当前摄像头 ID：默认后置（0），可切换前置 */
    private int cameraId = 0;
    private android.widget.Button flipBtn;
    private SurfaceView preview;
    private SurfaceHolder holder;
    private FaceFrameView faceFrame;
    private ImageView shotView;
    private TextView tvFace;
    private TextView tvLoc;
    private TextView tvTime;
    private TextView tvArea;
    private Switch swArea;
    private LinearLayout root;

    private final SimpleDateFormat tsFmt =
            new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("打卡演示");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiTokens.BACKGROUND);
        scroll.setFillViewport(true);
        root = cardContainer();
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        buildUI();

        requestPermissionIfNeeded();
    }

    // ---------- UI ----------

    private void buildUI() {
        root.addView(banner());
        root.addView(cameraCard());
        root.addView(locationCard());
        root.addView(checkCard());
        root.addView(actionCard());
        root.addView(footer());
    }

    /** 顶部醒目横幅：明确这是演示，不会提交、不修改定位 */
    private View banner() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(UiTokens.rounded(UiTokens.DANGER, 16, this));
        int p = UiTokens.dp(this, 16);
        box.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiTokens.dp(this, 14);
        box.setLayoutParams(lp);

        TextView t1 = tv("模拟演示 · 非真实打卡", 18, Color.WHITE, true);
        t1.setGravity(Gravity.CENTER);
        TextView t2 = tv("本页面仅演示打卡流程，不会修改定位、不会绕过风控、不会提交到任何系统。",
                13, Color.WHITE, false);
        t2.setGravity(Gravity.CENTER);
        t2.setPadding(0, UiTokens.dp(this, 6), 0, 0);
        box.addView(t1);
        box.addView(t2);
        return box;
    }

    /** 相机取景卡片：人脸框 + 拍照 */
    private View cameraCard() {
        LinearLayout c = card();
        cardTitle(c, "人脸取景（演示）", "拍照带人脸框，人脸需置于框内", Icons.EYE);

        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(UiTokens.rounded(Color.parseColor("#1E2140"), 14, this));
        int h = UiTokens.dp(this, 300);
        stage.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h));

        preview = new SurfaceView(this);
        holder = preview.getHolder();
        holder.setType(SurfaceHolder.SURFACE_TYPE_NORMAL);
        holder.addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) { startPreview(); }
            @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
            @Override public void surfaceDestroyed(SurfaceHolder h) { }
        });
        stage.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        faceFrame = new FaceFrameView(this);
        stage.addView(faceFrame, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        shotView = new ImageView(this);
        shotView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        shotView.setVisibility(View.GONE);
        stage.addView(shotView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        c.addView(stage);

        tvFace = tv("提示：点击下方「拍照」进行人脸取景演示。", 12, UiTokens.MUTED_FG, false);
        tvFace.setPadding(0, UiTokens.dp(this, 10), 0, 0);
        c.addView(tvFace);

        LinearLayout camRow = row();
        camRow.setPadding(0, UiTokens.dp(this, 10), 0, 0);
        android.widget.Button shoot = UiTokens.gradientIconButton(this, "拍照（演示）",
                UiTokens.PRIMARY, UiTokens.SECONDARY, Icons.TARGET);
        shoot.setPadding(0, UiTokens.dp(this, 14), 0, UiTokens.dp(this, 14));
        shoot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { takePhoto(); }
        });
        flipBtn = UiTokens.iconButton(this, "切换摄像头（当前后置）",
                UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.REFRESH);
        flipBtn.setPadding(0, UiTokens.dp(this, 14), 0, UiTokens.dp(this, 14));
        flipBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { flipCamera(); }
        });
        camRow.addView(withWeight(shoot));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fp.leftMargin = UiTokens.dp(this, 10);
        flipBtn.setLayoutParams(fp);
        camRow.addView(flipBtn);
        c.addView(camRow);
        return c;
    }

    /** 切换前/后置摄像头：释放旧实例后按新 ID 重开并重启预览 */
    private void flipCamera() {
        int n = Camera.getNumberOfCameras();
        if (n < 2) { toast("当前设备只有一个摄像头"); return; }
        releaseCamera();
        cameraId = (cameraId == 0) ? 1 : 0; // 0 后置、1 前置（主流机型约定）
        openCamera();
        startPreview();
        shotView.setVisibility(View.GONE);
        flipBtn.setText(cameraId == 0 ? "切换摄像头（当前后置）" : "切换摄像头（当前前置）");
        // 前置镜像取景时，人脸检测坐标无需额外处理（仅做中心区域演示判定）
        toast(cameraId == 0 ? "已切换到后置摄像头" : "已切换到前置摄像头");
    }

    private android.widget.Button withWeight(android.widget.Button b) {
        b.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    /** 定位卡片：只读展示系统真实位置，明确不可修改/不浮动 */
    private View locationCard() {
        LinearLayout c = card();
        cardTitle(c, "定位（只读演示）", "仅读取系统当前位置，不修改、不浮动、不选点", Icons.TARGET);

        tvLoc = tv("尚未获取定位。点击下方按钮读取系统当前位置。", 13, UiTokens.FOREGROUND, false);
        tvLoc.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 8));
        c.addView(tvLoc);

        android.widget.Button refresh = UiTokens.iconButton(this, "读取系统定位",
                UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.REFRESH);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { readLocation(); }
        });
        c.addView(refresh);
        c.addView(tv("说明：演示页不会伪造坐标、不会在地图上选点、不做 1~5 米浮动，也不与任何风控判定对接。",
                12, UiTokens.MUTED_FG, false));
        return c;
    }

    /** 校验卡片：厂区判定与时间范围，均为本地流程演示 */
    private View checkCard() {
        LinearLayout c = card();
        cardTitle(c, "流程校验（演示）", "厂区与时间校验仅作交互演示，不调用官方接口", Icons.SHIELD);

        LinearLayout row = row();
        swArea = new Switch(this);
        swArea.setChecked(true);
        swArea.setText("演示厂区判定：工业园区");
        swArea.setTextSize(14);
        swArea.setTextColor(UiTokens.FOREGROUND);
        row.addView(swArea, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        c.addView(row);
        swArea.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                swArea.setText(on ? "演示厂区判定：工业园区" : "演示厂区判定：非工业园区");
            }
        });

        android.widget.Button check = UiTokens.iconButton(this, "校验（演示）",
                UiTokens.WARNING_BG, UiTokens.WARNING, Icons.CHECK);
        check.setPadding(0, UiTokens.dp(this, 14), 0, UiTokens.dp(this, 14));
        check.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runChecks(); }
        });
        c.addView(check);

        tvArea = tv("厂区校验：未演示", 13, UiTokens.MUTED_FG, false);
        tvArea.setPadding(0, UiTokens.dp(this, 10), 0, 0);
        c.addView(tvArea);
        tvTime = tv("时间校验：未演示", 13, UiTokens.MUTED_FG, false);
        tvTime.setPadding(0, UiTokens.dp(this, 4), 0, 0);
        c.addView(tvTime);
        return c;
    }

    /** 操作卡片：提交仅说明、保存强制水印 */
    private View actionCard() {
        LinearLayout c = card();
        cardTitle(c, "演示操作", "提交与留证的行为边界", Icons.ROCKET);

        android.widget.Button submit = UiTokens.iconButton(this, "提交打卡（演示）",
                UiTokens.PRIMARY_LT, UiTokens.PRIMARY_DK, Icons.CHECK);
        submit.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSubmitNotice(); }
        });
        c.addView(submit);

        android.widget.Button save = UiTokens.iconButton(this, "保存演示截图（含水印）",
                UiTokens.SECONDARY, UiTokens.ON_PRIMARY, Icons.FLAG);
        save.setPadding(0, UiTokens.dp(this, 14), 0, UiTokens.dp(this, 14));
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveWatermarkedScreenshot(); }
        });
        c.addView(save);
        c.addView(tv("截图一律强制叠加「模拟演示」水印，防止被冒充为真实打卡凭证。",
                12, UiTokens.MUTED_FG, false));
        return c;
    }

    private View footer() {
        TextView t = tv("毛概打卡助手 · 打卡流程演示\n此页面为功能仿真，与真实考勤系统无关。",
                12, UiTokens.MUTED_FG, false);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        t.setPadding(0, UiTokens.dp(this, 16), 0, UiTokens.dp(this, 8));
        return t;
    }

    // ---------- 相机 ----------

    private void startPreview() {
        if (camera == null || holder == null || holder.getSurface() == null) return;
        try {
            camera.setPreviewDisplay(holder);
            android.hardware.Camera.Parameters p = camera.getParameters();
            p.setPreviewFormat(android.graphics.ImageFormat.NV21);

            // 预览尺寸：选择与取景框宽高比最接近的一档，避免画面被拉伸变形
            Camera.Size best = pickPreviewSize(p);
            if (best != null) p.setPreviewSize(best.width, best.height);
            // 拍照尺寸：同样取支持列表里最接近的一档，避免拍照与预览比例差太多
            Camera.Size pic = pickPictureSize(p);
            if (pic != null) p.setPictureSize(pic.width, pic.height);
            camera.setParameters(p);

            // 用官方算法计算旋转角：读取摄像头硬件方向 + 当前屏幕旋转，前置做镜像补偿
            int rotation = getCameraDisplayOrientation();
            camera.setDisplayOrientation(rotation);
            camera.startPreview();
        } catch (Throwable t) {
            toast("相机预览不可用：" + t.getMessage());
        }
    }

    /** 官方 setCameraDisplayOrientation 算法，兼容不同机型的摄像头安装方向 */
    private int getCameraDisplayOrientation() {
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(cameraId, info);
        int degrees;
        switch (getWindowManager().getDefaultDisplay().getRotation()) {
            case android.view.Surface.ROTATION_90:  degrees = 90;  break;
            case android.view.Surface.ROTATION_180: degrees = 180; break;
            case android.view.Surface.ROTATION_270: degrees = 270; break;
            default:                                degrees = 0;   break;
        }
        int result;
        if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) {
            result = (info.orientation + degrees) % 360;
            result = (360 - result) % 360; // 前置镜像补偿
        } else {
            result = (info.orientation - degrees + 360) % 360;
        }
        return result;
    }

    /** 取景框的宽高比（SurfaceView 与 stage 等大） */
    private float stageAspect() {
        if (holder == null) return 0.75f;
        android.graphics.Rect f = holder.getSurfaceFrame();
        if (f == null || f.height() <= 0) return 0.75f;
        return (float) f.width() / f.height();
    }

    /** 选与取景框比例最接近的预览尺寸 */
    private Camera.Size pickPreviewSize(Camera.Parameters p) {
        float target = stageAspect();
        Camera.Size best = null;
        float bestDiff = Float.MAX_VALUE;
        List<Camera.Size> sizes = p.getSupportedPreviewSizes();
        if (sizes == null) return null;
        for (Camera.Size s : sizes) {
            float diff = Math.abs((float) s.width / s.height - target);
            if (diff < bestDiff) { bestDiff = diff; best = s; }
        }
        return best;
    }

    /** 选与取景框比例最接近的拍照尺寸 */
    private Camera.Size pickPictureSize(Camera.Parameters p) {
        float target = stageAspect();
        Camera.Size best = null;
        float bestDiff = Float.MAX_VALUE;
        List<Camera.Size> sizes = p.getSupportedPictureSizes();
        if (sizes == null) return null;
        for (Camera.Size s : sizes) {
            float diff = Math.abs((float) s.width / s.height - target);
            if (diff < bestDiff) { bestDiff = diff; best = s; }
        }
        return best;
    }

    private void openCamera() {
        if (camera != null) return;
        try {
            camera = Camera.open(cameraId);
        } catch (Throwable t) {
            // 某些机型前置 ID 不一定是 1，回退到默认后置
            if (cameraId != 0) {
                try { camera = Camera.open(0); cameraId = 0; } catch (Throwable ignored) { }
            }
        }
    }

    private void releaseCamera() {
        if (camera == null) return;
        try {
            camera.setPreviewCallback(null);
            camera.stopPreview();
        } catch (Throwable ignored) { }
        try {
            camera.release();
        } catch (Throwable ignored) { }
        camera = null;
    }

    @Override protected void onResume() {
        super.onResume();
        openCamera();
        startPreview();
    }

    @Override protected void onPause() {
        releaseCamera();
        super.onPause();
    }

    private void takePhoto() {
        if (camera == null) {
            openCamera();
            startPreview();
        }
        if (camera == null) {
            toast("无法打开相机，请检查相机权限");
            return;
        }
        try {
            camera.takePicture(null, null, new Camera.PictureCallback() {
                @Override public void onPictureTaken(byte[] data, Camera cam) {
                    handlePhoto(data);
                    try { cam.startPreview(); } catch (Throwable ignored) { }
                }
            });
        } catch (Throwable t) {
            toast("拍照失败：" + t.getMessage());
        }
    }

    /** 处理照片：按硬件方向旋转 → 前置镜像 → 加水印 → 显示，并给出人脸在框内的演示判定 */
    private void handlePhoto(byte[] data) {
        Bitmap raw = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (raw == null) return;
        // JPEG 数据是传感器原始方向，旋转角取摄像头硬件方向（不做屏幕旋转补偿）
        Bitmap rotated = rotateBy(raw, getPictureRotation());
        // 前置预览是镜像的；JPEG 通常是传感器原始数据，需水平翻转才能与所见预览一致
        if (cameraId != 0) rotated = mirrorHorizontal(rotated);
        final String verdict = detectFaceInFrame(rotated);
        final Bitmap out = drawWatermark(rotated);
        runOnUiThread(new Runnable() {
            @Override public void run() {
                shotView.setImageBitmap(out);
                shotView.setVisibility(View.VISIBLE);
                tvFace.setText(verdict);
            }
        });
    }

    /** JPEG 拍照数据需要旋转的角度：摄像头硬件安装方向 */
    private int getPictureRotation() {
        Camera.CameraInfo info = new Camera.CameraInfo();
        Camera.getCameraInfo(cameraId, info);
        return info.orientation;
    }

    /** 水平镜像：修正前置摄像头拍照方向与预览一致 */
    private Bitmap mirrorHorizontal(Bitmap src) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postScale(-1f, 1f, src.getWidth() / 2f, src.getHeight() / 2f);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    /** 人脸框演示判定：允许检测失败，宽松处理，避免演示中断 */
    private String detectFaceInFrame(Bitmap photo) {
        try {
            Bitmap copy = photo.copy(Bitmap.Config.RGB_565, true);
            int w = copy.getWidth(), h = copy.getHeight();
            FaceDetector fd = new FaceDetector(w, h, 2);
            FaceDetector.Face[] faces = new FaceDetector.Face[2];
            int found = fd.findFaces(copy, faces);
            if (found <= 0 || faces[0] == null) {
                return "未识别到清晰人脸，请将人脸置于框内后重试（演示）。";
            }
            PointF mid = new PointF();
            faces[0].getMidPoint(mid);
            float cx = w / 2f, cy = h / 2f;
            boolean inside = Math.abs(mid.x - cx) <= w * 0.32f
                    && Math.abs(mid.y - cy) <= h * 0.38f;
            return inside
                    ? "人脸已置于取景框内（演示通过）。"
                    : "检测到人脸，但未在框内，请调整位置（演示）。";
        } catch (Throwable t) {
            return "人脸取景演示完成（当前设备不支持精确识别）。";
        }
    }

    private Bitmap rotateBy(Bitmap src, int degrees) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.postRotate(degrees);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    // ---------- 定位（只读） ----------

    private void readLocation() {
        if (!hasLocPermission()) {
            requestPermissions(new String[]{
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC_AND_STORE);
            return;
        }
        try {
            android.location.LocationManager lm =
                    (android.location.LocationManager) getSystemService(Context.LOCATION_SERVICE);
            android.location.Location loc = null;
            try { loc = lm.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER); } catch (Throwable ignored) { }
            if (loc == null) {
                try { loc = lm.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER); } catch (Throwable ignored) { }
            }
            if (loc == null) {
                tvLoc.setText("未获取到系统定位。演示页不会伪造坐标。");
                return;
            }
            tvLoc.setText(String.format(Locale.CHINA,
                    "系统定位（只读）：%.6f, %.6f\n来源：%s · 未做任何修改/浮动",
                    loc.getLatitude(), loc.getLongitude(), loc.getProvider()));
        } catch (Throwable t) {
            tvLoc.setText("读取定位失败：" + t.getMessage());
        }
    }

    // ---------- 本地流程校验（演示） ----------

    private void runChecks() {
        // 厂区：纯本地演示开关，不调用官方判定接口
        if (swArea.isChecked()) {
            tvArea.setText("厂区校验：工业园区（演示通过）");
            tvArea.setTextColor(UiTokens.SUCCESS);
        } else {
            tvArea.setText("你不想活了吗？（演示：厂区不等于工业园区）");
            tvArea.setTextColor(UiTokens.DANGER);
        }

        // 时间：复用本地班次窗口判断，仅演示，不触发提醒、不提交
        int now = nowMin();
        boolean in = false;
        String which = "";
        for (Config.Window w : Config.loadWindows(this)) {
            if (!w.enabled) continue;
            int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
            if (now >= s && now <= e) { in = true; which = w.name + " [" + w.start + "-" + w.end + "]"; break; }
        }
        if (in) {
            tvTime.setText("时间校验：当前处于 " + which + " 窗口内（演示）");
            tvTime.setTextColor(UiTokens.SUCCESS);
        } else {
            tvTime.setText("不在打卡时间范围（演示）");
            tvTime.setTextColor(UiTokens.DANGER);
        }
    }

    private int nowMin() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        return cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
    }

    /** 提交仅弹说明，绝不联网、不写后台 */
    private void showSubmitNotice() {
        new AlertDialog.Builder(this)
                .setTitle("演示模式")
                .setMessage("这是流程演示页面。\n\n"
                        + "· 不会修改定位、不会地图选点、不做位置浮动；\n"
                        + "· 不会绕过任何风控或校验；\n"
                        + "· 不会向任何系统提交数据，也不会生成真实打卡记录。")
                .setPositiveButton("知道了", null)
                .show();
    }

    // ---------- 水印与截图 ----------

    /** 斜向平铺水印，强制叠加，无法关闭 */
    private Bitmap drawWatermark(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        cv.drawBitmap(src, 0, 0, null);

        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.parseColor("#55F0455B"));
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(Math.max(22f, Math.min(src.getWidth(), src.getHeight()) / 11f));
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        String mark = "模拟演示 · 不提交";

        cv.save();
        cv.rotate(-28f, src.getWidth() / 2f, src.getHeight() / 2f);
        float tw = p.measureText(mark);
        float stepX = tw + UiTokens.dp(this, 24);
        float stepY = p.getTextSize() * 2.4f;
        for (float y = -src.getHeight(); y < src.getHeight() * 2; y += stepY) {
            for (float x = -src.getWidth(); x < src.getWidth() * 2; x += stepX) {
                cv.drawText(mark, x, y, p);
            }
        }
        cv.restore();

        // 角落固定标识，确保任何裁切下仍能看出是演示
        Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
        tag.setColor(Color.parseColor("#CCF0455B"));
        tag.setTextSize(Math.max(16f, Math.min(src.getWidth(), src.getHeight()) / 18f));
        tag.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        cv.drawText("模拟演示 · 非真实打卡", UiTokens.dp(this, 10),
                tag.getTextSize() + UiTokens.dp(this, 10), tag);
        return out;
    }

    /** 保存整页截图（含水印）到相册；SurfaceView 区域可能为黑块，属正常演示表现 */
    private void saveWatermarkedScreenshot() {
        root.post(new Runnable() {
            @Override public void run() {
                try {
                    int w = root.getWidth(), h = root.getHeight();
                    if (w <= 0 || h <= 0) { toast("页面尚未就绪，请稍后再试"); return; }
                    Bitmap page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    Canvas cv = new Canvas(page);
                    cv.drawColor(UiTokens.BACKGROUND);
                    root.draw(cv);
                    Bitmap out = drawWatermark(page);

                    String name = "打卡演示_水印_" + tsFmt.format(new Date()) + ".png";
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    if (Build.VERSION.SDK_INT >= 29) {
                        values.put(MediaStore.Images.Media.RELATIVE_PATH,
                                Environment.DIRECTORY_PICTURES + "/毛概打卡助手演示");
                    }
                    Uri uri = getContentResolver().insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) { toast("保存到相册失败"); return; }
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    if (os == null) { toast("保存到相册失败"); return; }
                    out.compress(Bitmap.CompressFormat.PNG, 100, os);
                    os.flush();
                    os.close();
                    toast("已保存带「模拟演示」水印的截图到相册");
                } catch (Throwable t) {
                    toast("保存失败：" + t.getMessage());
                }
            }
        });
    }

    // ---------- 权限 ----------

    private void requestPermissionIfNeeded() {
        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    private boolean hasLocPermission() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_CAMERA) {
            openCamera();
            startPreview();
        } else if (req == REQ_LOC_AND_STORE) {
            readLocation();
        }
    }

    // ---------- 通用视图工具（与 App 风格一致） ----------

    private LinearLayout cardContainer() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        int p = UiTokens.dp(this, 16);
        r.setPadding(p, p, p, p);
        return r;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiTokens.cardBg(this, 18));
        int p = UiTokens.dp(this, 16);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiTokens.dp(this, 14);
        c.setLayoutParams(lp);
        return c;
    }

    private void cardTitle(LinearLayout parent, String title, String hint, int icon) {
        TextView t = tv(title, 16, UiTokens.FOREGROUND, true);
        UiTokens.iconLeft(t, icon, UiTokens.PRIMARY, this);
        parent.addView(t);
        if (!TextUtils.isEmpty(hint)) {
            TextView h = tv(hint, 12, UiTokens.MUTED_FG, false);
            h.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 12));
            parent.addView(h);
        }
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private TextView tv(String text, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(t.getTypeface(), bold ? Typeface.BOLD : Typeface.NORMAL);
        t.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- 人脸框叠加视图 ----------

    static class FaceFrameView extends View {
        private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corner = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);

        FaceFrameView(Context c) {
            super(c);
            mask.setColor(Color.parseColor("#99000000"));
            frame.setColor(Color.parseColor("#FFFFFFFF"));
            frame.setStyle(Paint.Style.STROKE);
            frame.setStrokeWidth(2);
            corner.setColor(Color.parseColor("#06C7B2"));
            corner.setStyle(Paint.Style.STROKE);
            corner.setStrokeWidth(UiTokens.dp(c, 4));
            corner.setStrokeCap(Paint.Cap.ROUND);
            label.setColor(Color.WHITE);
            label.setTextSize(UiTokens.dp(c, 13));
            label.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            label.setTextAlign(Paint.Align.CENTER);
        }

        @Override protected void onDraw(Canvas cv) {
            super.onDraw(cv);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;

            float fw = w * 0.62f, fh = h * 0.62f;
            float cx = w / 2f, cy = h / 2f;
            RectF r = new RectF(cx - fw / 2, cy - fh / 2, cx + fw / 2, cy + fh / 2);

            // 四周压暗，中间取景区域保持明亮
            cv.drawRect(0, 0, w, r.top, mask);
            cv.drawRect(0, r.bottom, w, h, mask);
            cv.drawRect(0, r.top, r.left, r.bottom, mask);
            cv.drawRect(r.right, r.top, w, r.bottom, mask);

            // 椭圆人脸框
            cv.drawOval(r, frame);

            // 四角取景线
            float len = Math.min(fw, fh) * 0.16f;
            cv.drawLine(r.left, r.top + len, r.left, r.top, corner);
            cv.drawLine(r.left, r.top, r.left + len, r.top, corner);
            cv.drawLine(r.right - len, r.top, r.right, r.top, corner);
            cv.drawLine(r.right, r.top, r.right, r.top + len, corner);
            cv.drawLine(r.left, r.bottom - len, r.left, r.bottom, corner);
            cv.drawLine(r.left, r.bottom, r.left + len, r.bottom, corner);
            cv.drawLine(r.right - len, r.bottom, r.right, r.bottom, corner);
            cv.drawLine(r.right, r.bottom, r.right, r.bottom - len, corner);

            cv.drawText("请将人脸置于框内", cx, r.top - UiTokens.dp(getContext(), 12), label);
        }
    }
}
