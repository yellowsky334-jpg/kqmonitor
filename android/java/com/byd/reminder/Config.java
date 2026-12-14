package com.byd.reminder;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 全局配置：窗口、提醒方式、运行状态。全部持久化到 SharedPreferences。
 */
public final class Config {
    public static final String PKG_BYD = "com.byd.moaais";
    public static final String RES_ID_ATT_TIME = "atten_time"; // BYD 首页考勤时间控件 id

    private static final String PREF = "byd_reminder_cfg";
    private static final String KEY_WINDOWS = "windows";
    private static final String KEY_BEFORE = "before_min";
    private static final String KEY_WAYS = "ways";                // 旧版 7 项，仅用于迁移
    private static final String KEY_WAYS_V2 = "ways_v2";          // 旧版 6 项，仅用于迁移
    private static final String KEY_WAYS_V3 = "ways_v3";          // v1.8 起 7 项提醒方式
    private static final String KEY_PENDING = "pending_window";   // 待检测窗口 id
    private static final String KEY_PENDING_TS = "pending_ts";
    private static final String KEY_LAST_TIMES = "last_times";
    private static final String KEY_ATT_PREFIX = "att_"; // att_yyyyMMdd -> JSON 数组，当天记录到的所有打卡时间
    private static final String KEY_LAST_LOG = "last_log";
    private static final String KEY_DIAG = "diag_log"; // 锁屏测试链路分步诊断（多行累加）
    private static final String KEY_NOTIFIED_PREFIX = "notified_"; // notified_yyyyMMdd_windowId
    private static final String KEY_CATCHUP_PREFIX = "catchup_";   // catchup_yyyyMMdd_windowId：当天已做过一次性补发，防循环
    // v5.8：真正"响过铃"的独立标记。wasNotified 是"判定过就写"（连已打卡/区间外都写），
    // 语义混乱，导致轮询兜底误以为当天已提醒而永久跳过。fired 只在 Reminder.fire 真正
    // 发出提醒后写，轮询去重只认它，彻底解决"测试过一次后当天到点全不响"。
    private static final String KEY_FIRED_PREFIX = "fired_";       // fired_yyyyMMdd_windowId
    private static final String KEY_PERSIST_NOTIF = "persistent_notif";
    private static final String KEY_AUTO_OPEN_REMIND = "auto_open_remind";
    private static final String KEY_AUTO_OPEN_UNLOCK = "auto_open_unlock";
    private static final String KEY_SERVICE_ENABLED = "service_enabled";
    private static final String KEY_PENDING_UNLOCK_OPEN = "pending_unlock_open";
    private static final String KEY_LAST_DIAG = "last_diag";
    private static final String KEY_UNLOCK_ALERT = "unlock_alert";      // 解锁后弹出提醒页（默认开）
    private static final String KEY_PENDING_ALERT = "pending_alert";   // 提醒发出后待解锁弹页
    private static final String KEY_FLASH_EFFECT = "flash_effect";     // 闪屏子效果 0经典 1跑马灯 2循环文字 3打工魂
    private static final String KEY_SIMULATE_CALL = "simulate_call";   // 来电式全屏提醒
    private static final String KEY_RINGTONE_URI = "ringtone_uri";    // 自定义闹钟铃声（空=系统默认）
    private static final String KEY_RINGTONE_NAME = "ringtone_name";  // 自定义铃声的可读名称
    private static final String KEY_CALL_SRC = "call_src";            // 来电声音来源 0=内置微信风格仿真音 1=自定义
    private static final String KEY_CALL_URI = "call_uri";            // 自定义来电声音 URI
    private static final String KEY_CALL_NAME = "call_name";          // 自定义来电声音可读名称
    private static final String KEY_SKIP_HOLIDAY = "skip_holiday";    // 节假日自动跳过（默认开）
    private static final String KEY_ATT_SOURCE = "att_source";        // 打卡时间来源：0=无障碍识别 1=账号密码接口
    private static final String KEY_ATT_USERNAME = "att_username";    // 接口模式账号
    private static final String KEY_ATT_PASSWORD = "att_password";    // 接口模式密码
    private static final String KEY_ATT_TOKEN = "att_token";          // 接口模式缓存 token
    private static final String KEY_ATT_DEVICE_ID = "att_device_id";  // 接口模式设备标识
    private static final String KEY_BOT_ENABLED = "bot_enabled";      // 机器人推送总开关
    private static final String KEY_BOT_PLATFORM = "bot_platform";    // 机器人平台 0企微 1钉钉 2飞书
    private static final String KEY_BOT_WEBHOOK = "bot_webhook";      // 机器人 webhook 地址
    private static final String KEY_BOT_NAME = "bot_name";            // 推送显示名（群机器人标题）
    private static final String KEY_BOT_SECRET = "bot_secret";        // 飞书签名密钥（可选，加签机器人需要）
    private static final String KEY_BOT_CRZY = "bot_crazy";           // 疯狂提醒：1秒1条连发10条
    private static final String KEY_AUTO_CAPTURE = "auto_capture";    // 真实打卡后自动截取 BYD 打卡页留证（默认关）
    private static final String KEY_CAPTURED_DATE = "captured_date";  // 当天已截屏日期 yyyyMMdd，防重复
    private static final String KEY_CAPTURE_MODE = "capture_mode";    // 截屏方式：0=自动(无障碍原生/MediaProjection) 1=手动
    private static final String KEY_CAPTURE_READY = "capture_ready";  // 截屏服务是否已获授权并在运行

    // ---- 打卡辅助：厂区判定配置（中心点 + 半径）----
    private static final String KEY_FACTORY_LAT = "factory_lat";      // 厂区中心纬度
    private static final String KEY_FACTORY_LNG = "factory_lng";      // 厂区中心经度
    private static final String KEY_FACTORY_RADIUS = "factory_radius";// 厂区判定半径（米）

    /** 厂区中心：返回 {lat, lng}，未配置时返回 null */
    public static double[] getFactoryCenter(Context c) {
        String lat = sp(c).getString(KEY_FACTORY_LAT, "");
        String lng = sp(c).getString(KEY_FACTORY_LNG, "");
        if (TextUtils.isEmpty(lat) || TextUtils.isEmpty(lng)) return null;
        try {
            return new double[]{Double.parseDouble(lat), Double.parseDouble(lng)};
        } catch (Exception e) {
            return null;
        }
    }

    /** 厂区判定半径（米），默认 500 */
    public static int getFactoryRadius(Context c) {
        return sp(c).getInt(KEY_FACTORY_RADIUS, 500);
    }

    /** 保存厂区中心与半径 */
    public static void setFactory(Context c, double lat, double lng, int radius) {
        sp(c).edit()
                .putString(KEY_FACTORY_LAT, String.valueOf(lat))
                .putString(KEY_FACTORY_LNG, String.valueOf(lng))
                .putInt(KEY_FACTORY_RADIUS, Math.max(50, Math.min(5000, radius)))
                .apply();
    }

    /** 是否已配置厂区中心 */
    public static boolean hasFactory(Context c) {
        return getFactoryCenter(c) != null;
    }

    /** 自定义闹钟铃声：返回 null/空表示使用系统默认闹钟音 */
    public static String getRingtoneUri(Context c) {
        return sp(c).getString(KEY_RINGTONE_URI, "");
    }

    /** 保存自定义闹钟铃声；传 null/空恢复系统默认 */
    public static void setRingtoneUri(Context c, String uri) {
        String v = TextUtils.isEmpty(uri) ? "" : uri;
        sp(c).edit().putString(KEY_RINGTONE_URI, v).apply();
    }

    public static String getRingtoneName(Context c) {
        return sp(c).getString(KEY_RINGTONE_NAME, "");
    }

    public static void setRingtoneName(Context c, String name) {
        sp(c).edit().putString(KEY_RINGTONE_NAME, name == null ? "" : name).apply();
    }

    // ---- 来电声音（模拟来电模式专属，独立于闹钟声音）----
    public static final int CALL_SRC_BUILTIN = 0; // 内置微信风格"叮咚"来电音（默认）
    public static final int CALL_SRC_CUSTOM = 1;  // 自定义：系统铃声或本地音频文件

    /** 来电声音来源，默认内置仿真音 */
    public static int getCallSoundSrc(Context c) {
        int v = sp(c).getInt(KEY_CALL_SRC, CALL_SRC_BUILTIN);
        return (v == CALL_SRC_CUSTOM) ? CALL_SRC_CUSTOM : CALL_SRC_BUILTIN;
    }
    public static void setCallSoundSrc(Context c, int src) {
        sp(c).edit().putInt(KEY_CALL_SRC,
                (src == CALL_SRC_CUSTOM) ? CALL_SRC_CUSTOM : CALL_SRC_BUILTIN).apply();
    }
    public static String getCallSoundUri(Context c) {
        return sp(c).getString(KEY_CALL_URI, "");
    }
    public static void setCallSoundUri(Context c, String uri) {
        sp(c).edit().putString(KEY_CALL_URI, TextUtils.isEmpty(uri) ? "" : uri).apply();
    }
    public static String getCallSoundName(Context c) {
        return sp(c).getString(KEY_CALL_NAME, "");
    }
    public static void setCallSoundName(Context c, String name) {
        sp(c).edit().putString(KEY_CALL_NAME, name == null ? "" : name).apply();
    }

    /** 闪屏效果：经典红屏 / 边缘跑马灯 / 一字一屏逐字闪 / 《工程师之魂》真实语录 */
    public static final int[] FLASH_EFFECTS = {0, 1, 2, 3};
    public static final String[] FLASH_EFFECT_LABELS = {
            "经典红屏闪烁", "边缘跑马灯", "一字一屏逐字闪", "工程师之魂·真实语录"};

    public static final class Window {
        public static final int MODE_BEFORE_END = 0; // 结束前 N 分钟
        public static final int MODE_AFTER_START = 1; // 开始后 N 分钟

        public String id;
        public String name;
        public String start;   // HH:mm
        public String end;     // HH:mm
        public int offsetMin;  // 相对提醒时点的偏移分钟数
        public int remindMode; // MODE_BEFORE_END / MODE_AFTER_START
        public boolean enabled;

        // 兼容旧调用：默认“结束前 N 分钟”
        public Window(String id, String name, String start, String end, int offsetMin, boolean enabled) {
            this(id, name, start, end, offsetMin, MODE_BEFORE_END, enabled);
        }

        public Window(String id, String name, String start, String end, int offsetMin,
                      int remindMode, boolean enabled) {
            this.id = id; this.name = name; this.start = start; this.end = end;
            this.offsetMin = clampOffset(offsetMin);
            this.remindMode = (remindMode == MODE_AFTER_START) ? MODE_AFTER_START : MODE_BEFORE_END;
            this.enabled = enabled;
        }
    }

    private static int clampOffset(int min) {
        return Math.max(0, Math.min(120, min));
    }

    // 7 项提醒方式：0全屏闪屏弹窗 1震动 2闪光灯 3响铃 4背光闪烁 5常驻横幅 6模拟来电
    public static final int WAY_FLASH = 0, WAY_VIBRATE = 1, WAY_TORCH = 2,
            WAY_RING = 3, WAY_BACKLIGHT = 4, WAY_BANNER = 5, WAY_SIMCALL = 6;
    public static final String[] WAY_KEYS = {
            "flash", "vibrate", "torch", "ring", "backlight", "banner", "simcall"};
    public static final String[] WAY_LABELS = {
            "全屏闪屏弹窗（锁屏可见）", "急促震动", "闪光灯频闪", "闹钟响铃（勾选才响 · 不勾静音）",
            "屏幕背光闪烁", "锁屏常驻大横幅", "模拟来电效果（全屏来电界面）"};

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Window> loadWindows(Context c) {
        List<Window> list = new ArrayList<>();
        int defaultBefore = getBeforeMin(c);
        String raw = sp(c).getString(KEY_WINDOWS, null);
        try {
            if (!TextUtils.isEmpty(raw)) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    list.add(new Window(
                            o.optString("id"), o.optString("name"),
                            o.optString("start"), o.optString("end"),
                            o.optInt("offsetMin", o.optInt("beforeMin", defaultBefore)),
                            o.optInt("remindMode", Config.Window.MODE_BEFORE_END),
                            o.optBoolean("enabled", true)));
                }
            }
        } catch (Exception ignored) { }
        // 迁移：老版本(≤v2.7)默认“卡1”是 08:00~08:30，v2.8 起改为 07:00~08:30。
        // 仅当仍是未改动的旧默认(id=morning 且 start=08:00)时升级，不覆盖用户自定义时间。
        for (Window w : list) {
            if ("morning".equals(w.id) && "08:00".equals(w.start)
                    && "08:30".equals(w.end)) {
                w.start = "07:00";
                saveWindows(c, list);
                break;
            }
        }
        if (list.isEmpty()) {
            list.add(new Window("morning", "卡1", "07:00", "08:30", 5, true));
            list.add(new Window("noon", "卡2", "12:00", "13:00", 5, true));
            list.add(new Window("evening", "卡3", "17:30", "18:00", 5, true));
        }
        return list;
    }

    public static void saveWindows(Context c, List<Window> list) {
        JSONArray arr = new JSONArray();
        for (Window w : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", w.id); o.put("name", w.name); o.put("start", w.start);
                o.put("end", w.end); o.put("offsetMin", w.offsetMin);
                o.put("remindMode", w.remindMode); o.put("enabled", w.enabled);
            } catch (Exception ignored) { }
            arr.put(o);
        }
        sp(c).edit().putString(KEY_WINDOWS, arr.toString()).apply();
    }

    public static int getBeforeMin(Context c) {
        return sp(c).getInt(KEY_BEFORE, 5);
    }

    public static void setBeforeMin(Context c, int min) {
        sp(c).edit().putInt(KEY_BEFORE, Math.max(0, Math.min(60, min))).apply();
    }

    /**
     * 返回每个提醒方式是否开启，顺序同 WAY_KEYS（v1.8 起 7 项）。
     * 首次读取时若只有旧版数据（v2 六项 / 更早七项），自动迁移，避免索引错位。
     */
    public static boolean[] getWays(Context c) {
        // 默认：闪屏弹窗/震动/闪光/响铃/背光/横幅开，模拟来电关
        boolean[] r = {true, true, true, true, true, true, false};
        String raw = sp(c).getString(KEY_WAYS_V3, null);
        try {
            if (!TextUtils.isEmpty(raw)) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length() && i < r.length; i++) r[i] = arr.optBoolean(i);
                return normalizeWays(r);
            }
        } catch (Exception ignored) { }
        // v1.7 六项：0震动 1闪光 2响铃 3背光 4横幅 5来电
        boolean[] v2 = {true, true, true, true, true, false};
        String raw2 = sp(c).getString(KEY_WAYS_V2, null);
        if (!TextUtils.isEmpty(raw2)) {
            try {
                JSONArray arr = new JSONArray(raw2);
                for (int i = 0; i < arr.length() && i < v2.length; i++) v2[i] = arr.optBoolean(i);
            } catch (Exception ignored) { }
            r[WAY_FLASH] = true;          // 新增的闪屏弹窗默认开（旧行为总会弹）
            r[WAY_VIBRATE] = v2[0];
            r[WAY_TORCH] = v2[1];
            r[WAY_RING] = v2[2];
            r[WAY_BACKLIGHT] = v2[3];
            r[WAY_BANNER] = v2[4];
            r[WAY_SIMCALL] = v2[5];
            setWays(c, r);                // 固化到 v3
            return normalizeWays(r);
        }
        // 更早七项：0全屏(忽略) 1震动 2闪光 3响铃 4静音响铃 5背光 6横幅
        boolean[] old = {true, true, false, true, true, false, true};
        String oldRaw = sp(c).getString(KEY_WAYS, null);
        try {
            if (!TextUtils.isEmpty(oldRaw)) {
                JSONArray arr = new JSONArray(oldRaw);
                for (int i = 0; i < arr.length() && i < old.length; i++) old[i] = arr.optBoolean(i);
            }
        } catch (Exception ignored) { }
        r[WAY_FLASH] = true;
        r[WAY_VIBRATE] = old[1];
        r[WAY_TORCH] = old[2];
        r[WAY_RING] = old[3] || old[4];
        r[WAY_BACKLIGHT] = old[5];
        r[WAY_BANNER] = old[6];
        r[WAY_SIMCALL] = sp(c).getBoolean(KEY_SIMULATE_CALL, false);
        setWays(c, r);                    // 固化到 v3
        return normalizeWays(r);
    }

    /**
     * v1.9：模拟来电与其他效果互斥（来电独占）。
     * 一旦勾选来电，其他所有提醒方式一律关闭，避免全屏来电界面与闪屏/背光/横幅互相打架。
     * 这里在读取与保存两端都归一化，确保旧版本遗留的共存配置升级后自动纠正。
     */
    private static boolean[] normalizeWays(boolean[] w) {
        if (w != null && w.length > WAY_SIMCALL && w[WAY_SIMCALL]) {
            for (int i = 0; i < w.length; i++) {
                if (i != WAY_SIMCALL) w[i] = false;
            }
        }
        return w;
    }

    /** 是否为全屏独占方式（仅模拟来电），与其他所有方式互斥 */
    public static boolean isExclusiveWay(int idx) {
        return idx == WAY_SIMCALL;
    }

    public static void setWays(Context c, boolean[] ways) {
        normalizeWays(ways);
        JSONArray arr = new JSONArray();
        for (boolean b : ways) arr.put(b);
        sp(c).edit().putString(KEY_WAYS_V3, arr.toString()).apply();
    }

    // ---- 新增开关 ----

    public static boolean isPersistentNotification(Context c) {
        return sp(c).getBoolean(KEY_PERSIST_NOTIF, true);
    }
    public static void setPersistentNotification(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_PERSIST_NOTIF, on).apply();
    }
    public static boolean isAutoOpenOnRemind(Context c) {
        return sp(c).getBoolean(KEY_AUTO_OPEN_REMIND, true);
    }
    public static void setAutoOpenOnRemind(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_AUTO_OPEN_REMIND, on).apply();
    }
    public static boolean isAutoOpenOnUnlock(Context c) {
        return sp(c).getBoolean(KEY_AUTO_OPEN_UNLOCK, false);
    }
    public static void setAutoOpenOnUnlock(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_AUTO_OPEN_UNLOCK, on).apply();
    }
    public static boolean isServiceEnabled(Context c) {
        return sp(c).getBoolean(KEY_SERVICE_ENABLED, false);
    }
    public static void setServiceEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_SERVICE_ENABLED, on).apply();
    }
    public static boolean consumePendingUnlockOpen(Context c) {
        boolean v = sp(c).getBoolean(KEY_PENDING_UNLOCK_OPEN, false);
        if (v) sp(c).edit().putBoolean(KEY_PENDING_UNLOCK_OPEN, false).apply();
        return v;
    }
    public static void setPendingUnlockOpen(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_PENDING_UNLOCK_OPEN, on).apply();
    }

    /** 节假日自动跳过：默认开（选择=节假日不提醒，不选择=继续提醒） */
    public static boolean isSkipHoliday(Context c) {
        return sp(c).getBoolean(KEY_SKIP_HOLIDAY, true);
    }
    public static void setSkipHoliday(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_SKIP_HOLIDAY, on).apply();
    }

    // ---- 真实打卡后自动截屏留证 ----
    /** 是否在识别到当天最后一次打卡已打上后，自动截取 BYD 打卡页真实画面存入相册（默认关） */
    public static boolean isAutoCapture(Context c) {
        return sp(c).getBoolean(KEY_AUTO_CAPTURE, false);
    }
    public static void setAutoCapture(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_AUTO_CAPTURE, on).apply();
    }

    /** 今天是否已截过屏：记录 yyyyMMdd，防止同一天重复保存多张 */
    public static boolean isCapturedToday(Context c) {
        String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA)
                .format(new java.util.Date());
        return today.equals(sp(c).getString(KEY_CAPTURED_DATE, ""));
    }
    public static void markCapturedToday(Context c) {
        String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA)
                .format(new java.util.Date());
        sp(c).edit().putString(KEY_CAPTURED_DATE, today).apply();
    }

    /** 截屏授权服务是否就绪（MediaProjection 授权成功后置位，服务结束清除） */
    public static boolean isCaptureReady(Context c) {
        return sp(c).getBoolean(KEY_CAPTURE_READY, false);
    }
    public static void setCaptureReady(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_CAPTURE_READY, on).apply();
    }

    /** 解锁后是否弹出提醒页（供用户一键关闭 / 去打卡），默认开 */
    public static boolean isUnlockAlert(Context c) {
        return sp(c).getBoolean(KEY_UNLOCK_ALERT, true);
    }
    public static void setUnlockAlert(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_UNLOCK_ALERT, on).apply();
    }
    /** 提醒发出时置位，解锁后弹出提醒页并消费 */
    public static void setPendingAlert(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_PENDING_ALERT, on).apply();
    }
    public static boolean consumePendingAlert(Context c) {
        boolean v = sp(c).getBoolean(KEY_PENDING_ALERT, false);
        if (v) sp(c).edit().putBoolean(KEY_PENDING_ALERT, false).apply();
        return v;
    }

    /** 仅查看是否有待确认提醒，不消费（用于通话中判断是否暂缓补弹） */
    public static boolean hasPendingAlert(Context c) {
        return sp(c).getBoolean(KEY_PENDING_ALERT, false);
    }

    /** 闪屏子效果（默认经典红屏） */
    public static int getFlashEffect(Context c) {
        int v = sp(c).getInt(KEY_FLASH_EFFECT, 0);
        return (v >= 0 && v <= 3) ? v : 0;
    }
    public static void setFlashEffect(Context c, int effect) {
        sp(c).edit().putInt(KEY_FLASH_EFFECT, Math.max(0, Math.min(3, effect))).apply();
    }

    /** 读取单个提醒方式开关 */
    public static boolean isWay(Context c, int idx) {
        boolean[] w = getWays(c);
        return idx >= 0 && idx < w.length && w[idx];
    }

    /** 是否允许弹出全屏提醒页（闪屏弹窗或模拟来电任一开启） */
    public static boolean isPopupEnabled(Context c) {
        boolean[] w = getWays(c);
        return w[WAY_FLASH] || w[WAY_SIMCALL];
    }

    /** 是否用来电式全屏提醒（提醒方式第 7 项） */
    public static boolean isSimulateCall(Context c) {
        return getWays(c)[WAY_SIMCALL];
    }
    public static void setSimulateCall(Context c, boolean on) {
        boolean[] w = getWays(c);
        w[WAY_SIMCALL] = on;
        setWays(c, w);
    }

    // ---- 机器人推送配置（企微 / 钉钉 / 飞书 webhook）----
    public static boolean isBotEnabled(Context c) {
        return sp(c).getBoolean(KEY_BOT_ENABLED, false);
    }
    public static void setBotEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_BOT_ENABLED, on).apply();
    }
    /** 平台：0=企业微信群机器人 1=钉钉群机器人 2=飞书群机器人 */
    public static final int BOT_WECOM = 0, BOT_DINGTALK = 1, BOT_FEISHU = 2;
    public static final String[] BOT_PLATFORM_LABELS = {"企业微信群机器人", "钉钉群机器人", "飞书群机器人"};
    public static int getBotPlatform(Context c) {
        int v = sp(c).getInt(KEY_BOT_PLATFORM, 0);
        return (v >= BOT_WECOM && v <= BOT_FEISHU) ? v : BOT_WECOM;
    }
    public static void setBotPlatform(Context c, int p) {
        sp(c).edit().putInt(KEY_BOT_PLATFORM,
                (p >= BOT_WECOM && p <= BOT_FEISHU) ? p : BOT_WECOM).apply();
    }
    public static String getBotWebhook(Context c) {
        return sp(c).getString(KEY_BOT_WEBHOOK, "");
    }
    public static void setBotWebhook(Context c, String url) {
        sp(c).edit().putString(KEY_BOT_WEBHOOK, url == null ? "" : url.trim()).apply();
    }
    public static String getBotName(Context c) {
        String n = sp(c).getString(KEY_BOT_NAME, "");
        return TextUtils.isEmpty(n) ? "打卡提醒助手" : n;
    }
    public static void setBotName(Context c, String n) {
        sp(c).edit().putString(KEY_BOT_NAME, n == null ? "" : n.trim()).apply();
    }
    /** 飞书加签密钥（可选；飞书机器人开启签名校验时必填） */
    public static String getBotSecret(Context c) {
        return sp(c).getString(KEY_BOT_SECRET, "");
    }
    public static void setBotSecret(Context c, String s) {
        sp(c).edit().putString(KEY_BOT_SECRET, s == null ? "" : s.trim()).apply();
    }
    /** 疯狂提醒：1 秒 1 条连发 10 条 */
    public static boolean isBotCrazy(Context c) {
        return sp(c).getBoolean(KEY_BOT_CRZY, false);
    }
    public static void setBotCrazy(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY_BOT_CRZY, on).apply();
    }
    public static String getLastDiag(Context c) {
        return sp(c).getString(KEY_LAST_DIAG, "—");
    }
    public static void setLastDiag(Context c, String s) {
        sp(c).edit().putString(KEY_LAST_DIAG, s).apply();
    }

    // ---- 运行时状态 ----

    public static void setPending(Context c, String windowId) {
        sp(c).edit().putString(KEY_PENDING, windowId)
                .putLong(KEY_PENDING_TS, System.currentTimeMillis()).apply();
    }

    public static String getPending(Context c) {
        return sp(c).getString(KEY_PENDING, null);
    }

    public static void clearPending(Context c) {
        sp(c).edit().remove(KEY_PENDING).apply();
    }

    /** 待检测任务最长保留 10 分钟；消费时还会校验当前时间是否仍在打卡窗口内，避免过时提醒 */
    private static final long PENDING_TTL_MS = 10 * 60 * 1000L;

    public static boolean pendingExpired(Context c) {
        long ts = sp(c).getLong(KEY_PENDING_TS, 0);
        return ts == 0 || System.currentTimeMillis() - ts > PENDING_TTL_MS;
    }

    public static void setLastTimes(Context c, String times) {
        sp(c).edit().putString(KEY_LAST_TIMES, times).apply();
    }

    public static String getLastTimes(Context c) {
        return sp(c).getString(KEY_LAST_TIMES, "（尚未读取）");
    }

    /**
     * 每次进入 BYD 今日打卡页时调用，合并去重保存当天所有 HH:mm。
     * 写入前做一次清洗：只保留落在已启用班次窗口内的时间，剔除历史误记的
     * 状态栏时钟等脏数据（如 17:21/17:22/17:25）。
     */
    public static void recordTimes(Context c, List<String> times) {
        if (times == null || times.isEmpty()) return;
        Set<String> all = new LinkedHashSet<>(getTodayTimes(c));
        all.addAll(times);

        List<Window> wins = loadWindows(c);
        boolean hasEnabled = false;
        for (Window w : wins) if (w.enabled) { hasEnabled = true; break; }

        Set<String> cleaned = new LinkedHashSet<>();
        if (hasEnabled) {
            for (String s : all) {
                int m = hhmmToMin(s);
                boolean in = false;
                for (Window w : wins) {
                    if (!w.enabled) continue;
                    int a = hhmmToMin(w.start), b = hhmmToMin(w.end);
                    if (m >= a && m <= b) { in = true; break; }
                }
                if (in) cleaned.add(s);
            }
        } else {
            cleaned.addAll(all);
        }

        JSONArray arr = new JSONArray();
        for (String s : cleaned) arr.put(s);
        sp(c).edit().putString(KEY_ATT_PREFIX + today(), arr.toString()).apply();
    }

    private static int hhmmToMin(String s) {
        try {
            String[] p = s.split(":");
            return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
        } catch (Exception e) { return -1; }
    }

    /** 当天已记录到的打卡时间（去重、保持记录顺序） */
    public static List<String> getTodayTimes(Context c) {
        List<String> r = new ArrayList<>();
        try {
            String raw = sp(c).getString(KEY_ATT_PREFIX + today(), null);
            if (!TextUtils.isEmpty(raw)) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) r.add(arr.optString(i));
            }
        } catch (Exception ignored) { }
        return r;
    }

    public static String getTodayTimesJoined(Context c) {
        List<String> list = getTodayTimes(c);
        if (list.isEmpty()) return "（尚未记录，请打开 BYD「今日打卡」页）";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }

    /**
     * 取某个考勤收录时间段内“最早”的打卡时间（HH:mm），没有则 null。
     * 同一班次可能打多次卡（补卡/重复刷），一律归到该时间段并取最早一次，
     * 避免把同班次的第二次打卡误当成后面的卡。
     */
    public static String earliestTimeInWindow(Context c, Window w) {
        if (w == null) return null;
        int s = hhmmToMin(w.start), e = hhmmToMin(w.end);
        int best = Integer.MAX_VALUE;
        String bestStr = null;
        for (String t : getTodayTimes(c)) {
            int m = hhmmToMin(t);
            if (m >= s && m <= e && m < best) { best = m; bestStr = t; }
        }
        return bestStr;
    }

    /** 今日已打卡班次数 / 启用班次总数，供常驻通知显示 "x/x" */
    public static String getTodayProgress(Context c) {
        int done = 0, total = 0;
        for (Window w : loadWindows(c)) {
            if (!w.enabled) continue;
            total++;
            if (earliestTimeInWindow(c, w) != null) done++;
        }
        return done + "/" + total;
    }

    /** 启用班次数（一天需要打几次卡），供常驻通知副文案"一天x次卡"使用 */
    public static int getEnabledWindowCount(Context c) {
        int total = 0;
        for (Window w : loadWindows(c)) {
            if (w.enabled) total++;
        }
        return total;
    }

    public static void clearTodayTimes(Context c) {
        sp(c).edit().remove(KEY_ATT_PREFIX + today()).remove(KEY_LAST_TIMES).apply();
    }

    public static void setLastLog(Context c, String log) {
        sp(c).edit().putString(KEY_LAST_LOG, log).apply();
        appendDiag(c, log);
    }

    public static String getLastLog(Context c) {
        return sp(c).getString(KEY_LAST_LOG, "—");
    }

    /** 追加一条带时间的分步诊断（最多保留 12 条，最新在最上），供锁屏测试排障 */
    public static void appendDiag(Context c, String line) {
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA)
                .format(new java.util.Date());
        String entry = ts + "  " + line;
        String old = sp(c).getString(KEY_DIAG, "");
        String[] rows = old.isEmpty() ? new String[0] : old.split("\n");
        StringBuilder sb = new StringBuilder(entry);
        int n = Math.min(rows.length, 11);
        for (int i = 0; i < n; i++) sb.append('\n').append(rows[i]);
        sp(c).edit().putString(KEY_DIAG, sb.toString()).apply();
    }

    public static String getDiag(Context c) {
        String s = sp(c).getString(KEY_DIAG, "");
        return s.isEmpty() ? "（暂无诊断，点一次“测试提醒”后查看）" : s;
    }

    public static void clearDiag(Context c) {
        sp(c).edit().remove(KEY_DIAG).apply();
    }

    private static String today() {
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA);
        return sdf.format(new java.util.Date());
    }

    public static boolean wasNotified(Context c, String windowId) {
        return sp(c).getBoolean(KEY_NOTIFIED_PREFIX + today() + "_" + windowId, false);
    }

    public static void markNotified(Context c, String windowId) {
        sp(c).edit().putBoolean(KEY_NOTIFIED_PREFIX + today() + "_" + windowId, true).apply();
    }

    /** v5.8：今天是否真正发出过提醒（只有 Reminder.fire 成功后写，轮询去重只认它） */
    public static boolean wasFiredToday(Context c, String windowId) {
        return sp(c).getBoolean(KEY_FIRED_PREFIX + today() + "_" + windowId, false);
    }

    public static void markFiredToday(Context c, String windowId) {
        sp(c).edit().putBoolean(KEY_FIRED_PREFIX + today() + "_" + windowId, true).apply();
    }

    /** 当天是否已为该窗口安排过一次性临近补发（防止闹钟回调重排时反复补发） */
    public static boolean wasCatchupScheduled(Context c, String windowId) {
        return sp(c).getBoolean(KEY_CATCHUP_PREFIX + today() + "_" + windowId, false);
    }
    public static void markCatchupScheduled(Context c, String windowId) {
        sp(c).edit().putBoolean(KEY_CATCHUP_PREFIX + today() + "_" + windowId, true).apply();
    }

    public static void clearAllNotified(Context c) {
        SharedPreferences.Editor e = sp(c).edit();
        java.util.Map<String, ?> all = sp(c).getAll();
        for (String k : all.keySet()) {
            if (k.startsWith(KEY_NOTIFIED_PREFIX) || k.startsWith(KEY_CATCHUP_PREFIX)
                    || k.startsWith(KEY_FIRED_PREFIX)) e.remove(k);
        }
        e.apply();
    }

    // ---- 打卡时间来源：无障碍识别 / 账号密码接口 ----

    /** 0=无障碍识别（默认），1=账号密码接口查询 */
    public static int getAttSource(Context c) {
        int v = sp(c).getInt(KEY_ATT_SOURCE, 0);
        return (v == 1) ? 1 : 0;
    }
    public static void setAttSource(Context c, int source) {
        sp(c).edit().putInt(KEY_ATT_SOURCE, source == 1 ? 1 : 0).apply();
    }
    public static boolean isApiSource(Context c) { return getAttSource(c) == 1; }

    public static String getAttUsername(Context c) {
        return sp(c).getString(KEY_ATT_USERNAME, "");
    }
    public static String getAttPassword(Context c) {
        return sp(c).getString(KEY_ATT_PASSWORD, "");
    }
    public static String getAttToken(Context c) {
        return sp(c).getString(KEY_ATT_TOKEN, "");
    }
    public static void setAttCredentials(Context c, String user, String password) {
        sp(c).edit().putString(KEY_ATT_USERNAME, user == null ? "" : user.trim())
                .putString(KEY_ATT_PASSWORD, password == null ? "" : password)
                .putString(KEY_ATT_TOKEN, "") // 换账号则清 token
                .apply();
    }
    public static void setAttToken(Context c, String token) {
        sp(c).edit().putString(KEY_ATT_TOKEN, token == null ? "" : token).apply();
    }

    private static String deviceId(Context c) {
        String id = sp(c).getString(KEY_ATT_DEVICE_ID, "");
        if (TextUtils.isEmpty(id)) {
            id = java.util.UUID.randomUUID().toString();
            sp(c).edit().putString(KEY_ATT_DEVICE_ID, id).apply();
        }
        return id;
    }

    /** 接口模式凭证载体：从 SharedPreferences 组装，token 变化由调用方回写 */
    public static final class Cred {
        public final Context app;
        public final String username;
        public final String password;
        public String token;
        public final String deviceId;
        public boolean tokenChanged = false;

        private Cred(Context app, String username, String password, String token, String deviceId) {
            this.app = app; this.username = username; this.password = password;
            this.token = token; this.deviceId = deviceId;
        }
    }

    public static Cred attCred(Context c) {
        return new Cred(c.getApplicationContext(),
                getAttUsername(c), getAttPassword(c), getAttToken(c), deviceId(c));
    }
}
