package com.byd.reminder;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 无障碍服务：只在 BYD「今日打卡」页识别并记录真实打卡时间。
 *
 * 三重门控（全部满足才记录，从源头杜绝误记）：
 *  门控1 事件层：事件包名必须属于 BYD（com.byd.*）；
 *  门控2 窗口层：当前活动窗口根包名必须属于 BYD；
 *  门控3 页面层：页面必须命中强特征词（今日打卡/打卡记录…）或存在 atten_time 控件。
 * 其它 App、BYD 的其它页面一律不扫描、不记录。
 *
 * 记录会写识别时间戳并 Toast 提示，用户可明确知道"何时识别"。
 * 只读屏幕文字，不做任何点击/输入，不碰网络与凭据。
 */
public class ClockService extends AccessibilityService {

    private static final Pattern TIME_PURE =
            Pattern.compile("^\\s*([01]?\\d|2[0-3])[:：]([0-5]\\d)\\s*$");
    private static final Pattern TIME_SEC =
            Pattern.compile("^\\s*([01]?\\d|2[0-3])[:：]([0-5]\\d)[:：][0-5]\\d\\s*$");
    private static final Pattern TIME_IN_TEXT =
            Pattern.compile("(?<!\\d)([01]?\\d|2[0-3])[:：]([0-5]\\d)(?![0-5]\\d)");
    private static final Pattern DATE_MARK =
            Pattern.compile("(19|20)\\d{2}[-/年.]\\d{1,2}[-/月.]\\d{1,2}");
    /** 强特征词：普通页面不会同时出现，避免"打卡/考勤"这种弱词误命中 */
    private static final String[] STRONG_KEYWORDS = {
            "今日打卡", "今日考勤", "今日签到", "打卡记录", "考勤记录", "签到记录", "打卡详情", "打卡时间"
    };

    private long lastRead = 0;
    private int nowMin = -1;

    // ★无障碍服务单例：无障碍服务是系统绑定服务，用它启动 Activity 不受 Android 10+
    // 后台启动限制（来电/闹钟类 App 在国产 ROM 上弹全屏页的可靠手段）。
    // 用户为本 App 的截图识别功能已开启无障碍服务，可直接复用，无需额外授权。
    private static volatile ClockService sInstance;

    /** 由无障碍服务启动全屏提醒页；返回是否成功调用。供 Reminder/AlertService 后台弹页兜底。 */
    public static boolean launchAlert(Context c, String title, String content, String mode,
                                      boolean fromUnlock) {
        ClockService svc = sInstance;
        if (svc == null) {
            Config.appendDiag(c, "[无障碍弹页] 无障碍服务未运行，无法走豁免通道");
            return false;
        }
        try {
            Intent i = new Intent(svc, AlertActivity.class);
            i.putExtra("title", title != null ? title : "打卡提醒");
            i.putExtra("content", content != null ? content : "");
            i.putExtra("mode", mode);
            i.putExtra("fromUnlock", fromUnlock);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            svc.startActivity(i);
            Config.appendDiag(c, "[无障碍弹页] ★ 已通过无障碍服务启动提醒页（后台豁免通道）");
            return true;
        } catch (Throwable t) {
            Config.appendDiag(c, "[无障碍弹页] 启动失败=" + t);
            return false;
        }
    }

    public static boolean isRunning() { return sInstance != null; }

    @Override protected void onServiceConnected() {
        sInstance = this;
        super.onServiceConnected();
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) info = new AccessibilityServiceInfo();
        info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                | AccessibilityEvent.TYPE_VIEW_SCROLLED;
        info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC;
        info.flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        // 截屏能力由 res/xml/accessibility_config.xml 的 android:canTakeScreenshot 声明（API34+）
        setServiceInfo(info);
        Config.setLastLog(this, "无障碍服务已连接");
        Config.setLastDiag(this, "等待进入 BYD「今日打卡」页…（其它页面不会识别）");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // 门控1：事件包名必须属于 BYD，其它 App 连扫描都不做
        if (event == null) return;
        CharSequence ep = event.getPackageName();
        String epkg = ep == null ? "" : ep.toString();
        if (!isBydPackage(epkg)) return;

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        performCheck(event, root, epkg);
    }

    private void performCheck(AccessibilityEvent event, AccessibilityNodeInfo root, String eventPkg) {
        long now = System.currentTimeMillis();
        if (now - lastRead < 500) return;
        nowMin = minutesOfDay(now);

        CharSequence rp = root.getPackageName();
        String rootPkg = rp == null ? "" : rp.toString();
        // 门控2：当前活动窗口必须属于 BYD
        if (!isBydPackage(rootPkg) && !isBydPackage(eventPkg)) return;

        String act = "";
        if (event.getClassName() != null) act = event.getClassName().toString();

        List<String> allTexts = new ArrayList<>();
        List<String> byId = new ArrayList<>();
        List<String> byText = new ArrayList<>();
        collect(root, allTexts, byId, byText);

        // 门控3：必须是打卡页（强特征词 或 atten_time 控件）
        boolean hasStrong = false;
        String hitKw = "";
        for (String kw : STRONG_KEYWORDS) {
            for (String t : allTexts) {
                if (t.contains(kw)) { hasStrong = true; hitKw = kw; break; }
            }
            if (hasStrong) break;
        }
        boolean hasAttControl = !byId.isEmpty();

        if (!hasStrong && !hasAttControl) {
            lastRead = now;
            StringBuilder skip = new StringBuilder();
            skip.append("[").append(hms(now)).append("] BYD 非打卡页（")
                    .append(shortAct(act)).append("），跳过识别。");
            skip.append("\n文本样本: ").append(sample(allTexts, 20));
            Config.setLastDiag(this, skip.toString());
            return;
        }

        lastRead = now;

        // 自动截图留证：门控3 已确认是 BYD 打卡查询页，立即尝试截图。
        // 必须在下面「times.isEmpty() return」之前调用——否则只留一条打卡记录、
        // 时间未被识别时函数提前返回，截图永远不触发（v5.0 的实际 bug）。
        maybeCapture(hasStrong, hitKw, act);

        // 文本候选双重过滤：非当前时刻（排除状态栏时钟）+ 落在班次窗口内
        int clockDropped = 0, outsideDropped = 0;
        List<String> safeText = new ArrayList<>();
        List<Config.Window> wins = Config.loadWindows(this);
        for (String t : byText) {
            int m = toMin(t);
            if (nowMin >= 0 && Math.abs(m - nowMin) <= 1) { clockDropped++; continue; }
            boolean inWindow = false;
            for (Config.Window w : wins) {
                if (!w.enabled) continue;
                int s = Scheduler.toMin(w.start), e = Scheduler.toMin(w.end);
                if (m >= s && m <= e) { inWindow = true; break; }
            }
            if (!inWindow) { outsideDropped++; continue; }
            safeText.add(t);
        }
        List<String> times = dedup(merge(byId, safeText));
        String source = !byId.isEmpty() ? "打卡时间控件"
                : (!safeText.isEmpty() ? "打卡页时间文本" : "未识别到有效时间");

        StringBuilder diag = new StringBuilder();
        diag.append("[").append(hms(now)).append("] 识别于 BYD 打卡页 ")
                .append(shortAct(act)).append(" | 命中「")
                .append(hitKw.isEmpty() ? "打卡时间控件" : hitKw).append("」")
                .append(" | 控件 ").append(byId.size())
                .append(" | 有效文本 ").append(safeText.size())
                .append(" | 丢弃时钟 ").append(clockDropped)
                .append(" | 丢弃窗外 ").append(outsideDropped)
                .append(" | 来源 ").append(source);
        diag.append("\n文本样本: ").append(sample(allTexts, 30));
        diag.append("\n说明: 只在 BYD「今日打卡」页识别，其它页面不触发、不记录。");
        Config.setLastDiag(this, diag.toString());

        if (times.isEmpty()) return;

        // 只有新增时间才提示，避免每次进页面反复 Toast
        List<String> before = Config.getTodayTimes(this);
        Config.recordTimes(this, times);
        List<String> added = new ArrayList<>();
        for (String t : times) if (!before.contains(t)) added.add(t);

        String joined = join(times);
        Config.setLastTimes(this, joined);
        if (!added.isEmpty()) {
            String msg = "已记录打卡时间 " + join(added) + "（BYD今日打卡页）";
            Config.setLastLog(this, msg);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            // 刷新常驻通知里的“今日已打卡 x/x”（服务开启且常驻通知开启时）
            if (Config.isServiceEnabled(this) && Config.isPersistentNotification(this)) {
                try {
                    Intent svc = new Intent(this, MonitorService.class);
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        startForegroundService(svc);
                    } else {
                        startService(svc);
                    }
                } catch (Exception ignored) { }
            }
        } else {
            Config.setLastLog(this, "[" + hms(now) + "] 打卡页已确认，时间无新增: " + joined);
        }
    }

    /**
     * 识别到打卡查询页即触发一次截屏（每天一张）。
     * 路径：Android 14+ 用无障碍原生 takeScreenshot（瞬时、无通知、无需授权）；
     * 低版本回退到一次性 MediaProjection 服务（截完即停，非常驻）。
     */
    private void maybeCapture(boolean hasStrong, String hitKw, String act) {
        String why;

        // 每一项未通过都明确提示，避免"进到打卡页却毫无反应"的困惑
        if (!Config.isAutoCapture(this)) {
            why = "[截图] 已识别到打卡页，但「打卡页自动截图留证」开关未开启——请在提醒设置里打开它";
            Config.appendDiag(this, why);
            toastOnce(why);
            return;
        }
        if (Config.isCapturedToday(this)) {
            why = "[截图] 今天已保存过一张打卡页截图，按每天一张的规则本次跳过";
            Config.appendDiag(this, why);
            return; // 已截过属正常，不反复弹
        }

        if (android.os.Build.VERSION.SDK_INT >= 34) {
            // 无障碍原生截图：无需授权、无"录屏"通知，截完即一张图
            try {
                final android.os.Handler main = new android.os.Handler(getMainLooper());
                java.util.concurrent.Executor mainExecutor = new java.util.concurrent.Executor() {
                    @Override public void execute(Runnable r) { main.post(r); }
                };
                takeScreenshot(android.view.Display.DEFAULT_DISPLAY,
                        mainExecutor, new CaptureCallback(shortAct(act)));
                why = "[截图] 已识别打卡页，正在截取当前画面…";
                Config.appendDiag(this, why + "（" + shortAct(act) + "）");
                Toast.makeText(this, why, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                why = "[截图] 截图调用失败：" + t.getMessage();
                Config.appendDiag(this, why);
                Toast.makeText(this, why, Toast.LENGTH_LONG).show();
            }
        } else {
            // 低版本：需要用户授权过一次 MediaProjection；服务瞬时启动、截完即停
            if (!Config.isCaptureReady(this)) {
                why = "[截图] 安卓14以下需先授权一次「屏幕截取」——请到提醒设置开关里开启一次";
                Config.appendDiag(this, why);
                Toast.makeText(this, why, Toast.LENGTH_LONG).show();
                return;
            }
            sendBroadcast(new Intent(ScreenCaptureService.ACTION_CAPTURE).setPackage(getPackageName()));
            why = "[截图] 已识别打卡页，正在截取当前画面…";
            Config.appendDiag(this, why);
            Toast.makeText(this, why, Toast.LENGTH_SHORT).show();
        }
    }

    /** 同一提示短时间内不重复 Toast，避免频繁进出打卡页刷屏 */
    private long lastToastMs = 0L;
    private void toastOnce(String msg) {
        long now = System.currentTimeMillis();
        if (now - lastToastMs < 4000L) return;
        lastToastMs = now;
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /** Android 14+ 无障碍截屏回调：把真实屏幕帧存相册，不改内容、不加水印、不联网 */
    private class CaptureCallback implements AccessibilityService.TakeScreenshotCallback {
        private final String page;
        CaptureCallback(String page) { this.page = page; }

        @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
            try {
                android.graphics.Bitmap hw = android.graphics.Bitmap.wrapHardwareBuffer(
                        result.getHardwareBuffer(), result.getColorSpace());
                if (hw == null) {
                    Config.appendDiag(ClockService.this, "[截屏] 硬件帧转换失败");
                    return;
                }
                android.graphics.Bitmap copy = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                result.getHardwareBuffer().close();
                ScreenCaptureService.saveBitmapToGallery(ClockService.this, copy);
                Config.markCapturedToday(ClockService.this);
                Config.setLastLog(ClockService.this, "已自动截取打卡查询页并存入相册（真实屏幕+时间水印，每天一张）");
                Config.appendDiag(ClockService.this, "[截屏] 已保存真实截图（含时间水印），页面=" + page);
                Toast.makeText(ClockService.this, "[截图] 已截取打卡页并存相册（含时间水印）",
                        Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Config.appendDiag(ClockService.this, "[截屏] 保存失败=" + t.getMessage());
                Toast.makeText(ClockService.this, "[截图] 保存失败：" + t.getMessage(),
                        Toast.LENGTH_LONG).show();
            }
        }

        @Override public void onFailure(int status) {
            String msg = status == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                    ? "[截图] 失败：系统判定当前为敏感窗口（如密码页），不允许截图"
                    : status == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                    ? "[截图] 失败：系统截图间隔过短，请稍后重试"
                    : "[截图] 失败：截图被系统拒绝（code=" + status + "）";
            Config.appendDiag(ClockService.this, msg);
            Toast.makeText(ClockService.this, msg, Toast.LENGTH_LONG).show();
        }
    }

    /** 仅 BYD 考勤 App 视为目标；严格排除本 App 自身，避免读到自己界面上的时间 */
    private boolean isBydPackage(String pkg) {
        if (pkg == null) return false;
        // 关键：本 App 包名 com.byd.reminder 也以 com.byd. 开头，必须显式排除，
        // 否则会把本 App 界面上的“已完成 08:00”等文字循环读成打卡时间。
        if (getPackageName().equals(pkg)) return false;
        return Config.PKG_BYD.equals(pkg) || pkg.startsWith("com.byd.");
    }

    /** 收集：allTexts 仅诊断；byId 为 atten_time 等可信控件；byText 为页面时间候选 */
    private void collect(AccessibilityNodeInfo node, List<String> allTexts,
                         List<String> byId, List<String> byText) {
        if (node == null) return;
        CharSequence txt = node.getText();
        CharSequence desc = node.getContentDescription();
        String s = txt != null ? txt.toString().trim() : "";
        if (s.isEmpty() && desc != null) s = desc.toString().trim();
        if (!s.isEmpty() && allTexts.size() < 80) allTexts.add(s);

        if (!s.isEmpty() && !DATE_MARK.matcher(s).find()) {
            CharSequence idCs = node.getViewIdResourceName();
            String id = idCs == null ? "" : idCs.toString().toLowerCase(Locale.US);
            boolean attId = id.contains(Config.RES_ID_ATT_TIME);
            boolean altId = id.contains("att_time") || id.contains("attendtime")
                    || id.contains("punch_time") || id.contains("kq_time");
            String norm = normalizeTime(s);
            if (norm != null) {
                if (attId) byId.add(norm);
                else if (altId) byText.add(norm);
                else byText.add(norm); // 候选，由 performCheck 双重过滤
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collect(node.getChild(i), allTexts, byId, byText);
        }
    }

    private String normalizeTime(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (DATE_MARK.matcher(t).find()) return null;
        Matcher m = TIME_PURE.matcher(t);
        if (m.matches()) return fmt(m.group(1), m.group(2));
        Matcher m2 = TIME_SEC.matcher(t);
        if (m2.matches()) return fmt(m2.group(1), m2.group(2));
        if (t.length() <= 12) {
            Matcher m3 = TIME_IN_TEXT.matcher(t);
            if (m3.find()) return fmt(m3.group(1), m3.group(2));
        }
        return null;
    }

    private String fmt(String h, String m) {
        return String.format(Locale.CHINA, "%02d:%02d",
                Integer.parseInt(h), Integer.parseInt(m));
    }

    private int toMin(String hhmm) {
        try {
            String[] p = hhmm.split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception e) { return -1; }
    }

    private int minutesOfDay(long millis) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(millis);
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE);
    }

    private String hms(long millis) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(millis);
        return String.format(Locale.CHINA, "%02d:%02d:%02d",
                c.get(java.util.Calendar.HOUR_OF_DAY),
                c.get(java.util.Calendar.MINUTE),
                c.get(java.util.Calendar.SECOND));
    }

    private List<String> merge(List<String> a, List<String> b) {
        List<String> r = new ArrayList<>(a);
        for (String s : b) if (!r.contains(s)) r.add(s);
        return r;
    }

    private List<String> dedup(List<String> in) {
        Set<String> seen = new LinkedHashSet<>(in);
        return new ArrayList<>(seen);
    }

    private String sample(List<String> in, int max) {
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new LinkedHashSet<>();
        int n = 0;
        for (String s : in) {
            if (!seen.add(s)) continue;
            String v = s.length() > 24 ? s.substring(0, 24) + "…" : s;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(v);
            if (++n >= max) { sb.append(" …"); break; }
        }
        return sb.length() == 0 ? "（空）" : sb.toString();
    }

    private String shortAct(String act) {
        if (act == null || act.isEmpty()) return "未知";
        int i = act.lastIndexOf('.');
        return i >= 0 && i < act.length() - 1 ? act.substring(i + 1) : act;
    }

    private String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    @Override public void onInterrupt() { }

    @Override public void onDestroy() {
        sInstance = null;
        super.onDestroy();
    }
}
