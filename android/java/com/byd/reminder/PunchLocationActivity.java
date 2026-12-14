package com.byd.reminder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 打卡流程 · 页面2：只读定位 + 本地厂区判断 + 手动打开官方 App 打卡。
 *
 * <p>合规边界（不可关闭）：</p>
 * <ul>
 *   <li>定位只读系统真实经纬度，不伪造、不浮动、不地图选点、不注入 Mock Provider；</li>
 *   <li>厂区中心/半径仅作本地距离判断基准，不改写设备上报位置；</li>
 *   <li>本应用不调用任何打卡提交接口；打卡动作由用户在官方 BYD App 内手动完成。</li>
 * </ul>
 */
public class PunchLocationActivity extends Activity {

    private static final int REQ_LOC = 3201;

    private LinearLayout root;
    private ImageView photoView;
    private TextView tvPhotoState;
    private TextView tvLoc, tvArea, tvTime, tvFactory;
    private Button btnLoc, btnFactory, btnPunch;

    private Location currentLoc;
    private final Handler handler = new Handler();
    private LocationListener oneShotListener;
    private final SimpleDateFormat locFmt =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("打卡 · 定位与厂区判断");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiTokens.BACKGROUND);
        scroll.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = UiTokens.dp(this, 16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        buildUI();
        loadPhotoFromIntent();
        refreshFactoryText();
        readFreshLocation();
        runAreaCheck();
        runTimeCheck();
    }

    // ---------- 界面 ----------

    private void buildUI() {
        root.addView(tipBar());
        root.addView(photoCard());
        root.addView(locationCard());
        root.addView(factoryCard());
        root.addView(checkCard());
        root.addView(actionCard());
    }

    private View tipBar() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(UiTokens.gradientTLBR(UiTokens.PRIMARY, UiTokens.SECONDARY, 16, this));
        int p = UiTokens.dp(this, 16);
        box.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiTokens.dp(this, 14);
        box.setLayoutParams(lp);

        TextView t1 = tv("第 2 步 / 共 2 步 · 定位与打卡", 17, Color.WHITE, true);
        t1.setGravity(Gravity.CENTER);
        TextView t2 = tv("读取系统真实定位 → 本地厂区判断 → 由你手动打开官方 App 完成打卡。",
                13, Color.WHITE, false);
        t2.setGravity(Gravity.CENTER);
        t2.setPadding(0, UiTokens.dp(this, 6), 0, 0);
        box.addView(t1);
        box.addView(t2);
        return box;
    }

    private View photoCard() {
        LinearLayout c = card();
        cardTitle(c, "第 1 步照片", "来自拍照页保存在本机相册的原图", Icons.EYE);
        photoView = new ImageView(this);
        photoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photoView.setBackground(UiTokens.rounded(UiTokens.MUTED, 12, this));
        photoView.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiTokens.dp(this, 180)));
        c.addView(photoView);
        tvPhotoState = tv("未读取到照片。", 12, UiTokens.MUTED_FG, false);
        tvPhotoState.setPadding(0, UiTokens.dp(this, 8), 0, 0);
        c.addView(tvPhotoState);
        return c;
    }

    private View locationCard() {
        LinearLayout c = card();
        cardTitle(c, "系统定位（只读）", "仅读取真实经纬度，不伪造、不浮动、不选点", Icons.TARGET);

        tvLoc = tv("正在获取定位…", 14, UiTokens.FOREGROUND, false);
        tvLoc.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 10));
        c.addView(tvLoc);

        btnLoc = UiTokens.iconButton(this, "重新定位", UiTokens.PRIMARY_LT,
                UiTokens.PRIMARY_DK, Icons.REFRESH);
        btnLoc.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnLoc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { readFreshLocation(); }
        });
        c.addView(btnLoc);
        c.addView(tv("说明：仅读取系统当前位置；厂区中心是本地判断基准，不会改写设备上报的定位。",
                12, UiTokens.MUTED_FG, false));
        return c;
    }

    private View factoryCard() {
        LinearLayout c = card();
        cardTitle(c, "厂区判定范围", "以真实位置与厂区中心的距离作本地判断", Icons.FLAG);

        tvFactory = tv("", 13, UiTokens.FOREGROUND, false);
        tvFactory.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 12));
        c.addView(tvFactory);

        btnFactory = UiTokens.iconButton(this, "把当前真实位置设为厂区中心",
                UiTokens.SECONDARY, UiTokens.ON_PRIMARY, Icons.FLAG);
        btnFactory.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnFactory.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { useCurrentAsFactory(); }
        });
        c.addView(btnFactory);
        return c;
    }

    private View checkCard() {
        LinearLayout c = card();
        cardTitle(c, "判定结果", "基于真实定位与本地配置时间窗口", Icons.SHIELD);

        tvArea = tv("厂区判断：未判断", 14, UiTokens.MUTED_FG, false);
        tvArea.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 6));
        c.addView(tvArea);
        tvTime = tv("时间判断：未判断", 14, UiTokens.MUTED_FG, false);
        c.addView(tvTime);

        Button recheck = UiTokens.iconButton(this, "重新判断",
                UiTokens.WARNING_BG, UiTokens.WARNING, Icons.CHECK);
        recheck.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runAreaCheck(); runTimeCheck(); }
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = UiTokens.dp(this, 10);
        recheck.setLayoutParams(rp);
        c.addView(recheck);
        return c;
    }

    private View actionCard() {
        LinearLayout c = card();
        cardTitle(c, "打卡", "由你手动在官方 App 内完成", Icons.ROCKET);

        btnPunch = UiTokens.gradientIconButton(this, "打开 BYD App 手动打卡",
                UiTokens.PRIMARY, UiTokens.SECONDARY, Icons.CHECK);
        btnPunch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmManualPunch(); }
        });
        c.addView(btnPunch);
        c.addView(tv("本应用不向任何考勤系统提交数据；打开官方 App 后由你本人点击打卡。",
                12, UiTokens.MUTED_FG, false));
        return c;
    }

    private void confirmManualPunch() {
        new AlertDialog.Builder(this)
                .setTitle("手动打卡")
                .setMessage("即将打开官方 BYD App。\n\n"
                        + "· 打卡动作由你本人在官方 App 内完成；\n"
                        + "· 本应用不调用考勤提交接口、不上传任何数据；\n"
                        + "· 定位保持系统真实位置，不做修改或浮动。")
                .setPositiveButton("打开 BYD App", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        AppLauncher.open(PunchLocationActivity.this);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- 照片 ----------

    private void loadPhotoFromIntent() {
        String uriStr = getIntent().getStringExtra(PunchPhotoActivity.EXTRA_PHOTO_URI);
        if (uriStr == null || uriStr.trim().isEmpty()) {
            tvPhotoState.setText("未携带照片，可返回上一步重新拍照。");
            return;
        }
        try {
            InputStream in = getContentResolver().openInputStream(Uri.parse(uriStr));
            Bitmap bmp = BitmapFactory.decodeStream(in);
            if (in != null) in.close();
            if (bmp == null) { tvPhotoState.setText("照片读取失败。"); return; }
            photoView.setImageBitmap(bmp);
            tvPhotoState.setText("照片已加载（本机原图）。");
            tvPhotoState.setTextColor(UiTokens.SUCCESS);
        } catch (Throwable t) {
            tvPhotoState.setText("照片读取失败：" + t.getMessage());
        }
    }

    // ---------- 定位（只读） ----------

    private boolean hasLocPermission() {
        return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void readFreshLocation() {
        if (!hasLocPermission()) {
            requestPermissions(new String[]{
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            return;
        }
        tvLoc.setText("正在获取定位…");
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            Location last = null;
            try { last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER); } catch (Throwable ignored) { }
            if (last == null) {
                try { last = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER); } catch (Throwable ignored) { }
            }
            if (last != null) { currentLoc = last; renderLocation(); }

            cancelOneShot();
            oneShotListener = new LocationListener() {
                @Override public void onLocationChanged(Location loc) {
                    currentLoc = loc;
                    renderLocation();
                    cancelOneShot();
                }
                @Override public void onStatusChanged(String p, int s, Bundle e) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, oneShotListener); } catch (Throwable ignored) { }
            try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0, 0, oneShotListener); } catch (Throwable ignored) { }
            handler.postDelayed(new Runnable() {
                @Override public void run() { cancelOneShot(); }
            }, 8000L);
        } catch (Throwable t) {
            tvLoc.setText("读取定位失败：" + t.getMessage());
        }
    }

    private void cancelOneShot() {
        if (oneShotListener == null) return;
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            lm.removeUpdates(oneShotListener);
        } catch (Throwable ignored) { }
        oneShotListener = null;
    }

    private void renderLocation() {
        if (currentLoc == null) return;
        tvLoc.setText(String.format(Locale.CHINA,
                "纬度：%.6f\n经度：%.6f\n精度：%.1f 米\n来源：%s\n时间：%s",
                currentLoc.getLatitude(), currentLoc.getLongitude(),
                currentLoc.getAccuracy(), currentLoc.getProvider(),
                locFmt.format(new Date(currentLoc.getTime()))));
        runAreaCheck();
    }

    // ---------- 厂区判断（本地） ----------

    private void refreshFactoryText() {
        double[] center = Config.getFactoryCenter(this);
        String lat = center == null ? "未设置" : String.format(Locale.CHINA, "%.6f", center[0]);
        String lng = center == null ? "未设置" : String.format(Locale.CHINA, "%.6f", center[1]);
        tvFactory.setText("厂区中心：" + lat + ", " + lng
                + "\n判定半径：" + Config.getFactoryRadius(this) + " 米");
    }

    private void useCurrentAsFactory() {
        if (currentLoc == null) { toast("请先获取定位"); return; }
        Config.setFactory(this, currentLoc.getLatitude(), currentLoc.getLongitude(),
                Config.getFactoryRadius(this));
        refreshFactoryText();
        runAreaCheck();
        toast("已把当前真实位置设为厂区中心（仅用于本地判断）");
    }

    private void runAreaCheck() {
        double[] center = Config.getFactoryCenter(this);
        if (center == null) {
            tvArea.setText("厂区判断：尚未配置厂区中心，请先设置");
            tvArea.setTextColor(UiTokens.WARNING);
            return;
        }
        if (currentLoc == null) {
            tvArea.setText("厂区判断：尚未获取定位");
            tvArea.setTextColor(UiTokens.WARNING);
            return;
        }
        float[] r = new float[1];
        Location.distanceBetween(center[0], center[1],
                currentLoc.getLatitude(), currentLoc.getLongitude(), r);
        int radius = Config.getFactoryRadius(this);
        int dist = Math.round(r[0]);
        boolean inside = dist <= radius;
        tvArea.setText(String.format(Locale.CHINA,
                "厂区判断：%s（距中心 %d 米，半径 %d 米）",
                inside ? "在范围内" : "在范围外", dist, radius));
        tvArea.setTextColor(inside ? UiTokens.SUCCESS : UiTokens.DANGER);
    }

    // ---------- 时间判断（本地） ----------

    private void runTimeCheck() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        int now = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE);
        boolean in = false;
        String which = "";
        for (Config.Window w : Config.loadWindows(this)) {
            if (!w.enabled) continue;
            int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
            if (now >= s && now <= e) { in = true; which = w.name + " [" + w.start + "-" + w.end + "]"; break; }
        }
        if (in) {
            tvTime.setText("时间判断：当前处于 " + which + " 打卡窗口");
            tvTime.setTextColor(UiTokens.SUCCESS);
        } else {
            tvTime.setText("时间判断：当前不在已启用的打卡窗口内");
            tvTime.setTextColor(UiTokens.MUTED_FG);
        }
    }

    // ---------- 生命周期 ----------

    @Override protected void onDestroy() {
        cancelOneShot();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_LOC) {
            boolean ok = false;
            for (int g : grants) if (g == PackageManager.PERMISSION_GRANTED) { ok = true; break; }
            if (ok) readFreshLocation();
            else tvLoc.setText("未获得定位权限，无法读取真实位置");
        }
    }

    // ---------- 通用视图工具 ----------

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
        TextView h = tv(hint, 12, UiTokens.MUTED_FG, false);
        h.setPadding(0, UiTokens.dp(this, 4), 0, UiTokens.dp(this, 12));
        parent.addView(h);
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

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
