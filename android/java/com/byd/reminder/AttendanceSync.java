package com.byd.reminder;

import android.content.Context;

import java.util.List;

/**
 * 打卡时间同步调度：把"接口模式查询今日打卡时间并写入本机记录"收敛到一处。
 *
 * <p>无障碍模式下本类不做任何事（时间由 ClockService 读屏记录）；
 * 接口模式下在后台线程调用 AttendanceApi 查询，成功后写入 Config.recordTimes，
 * 与无障碍模式共用同一份"今日打卡时间"存储，缺卡判定逻辑无需区分来源。</p>
 */
public final class AttendanceSync {
    private AttendanceSync() { }

    /** 接口回调：sync() 完成后调用，无论成功失败（成功与否看 Config.getTodayTimes） */
    public interface Callback {
        void onDone(boolean success, String message);
    }

    /** 判断是否需要走接口同步 */
    public static boolean needed(Context c) {
        return Config.isApiSource(c);
    }

    /**
     * 后台线程执行：接口模式下查询并写入今日打卡时间，然后回调。
     * 无障碍模式直接回调 success=true（无需同步）。
     */
    public static void sync(final Context c, final Callback cb) {
        final Context app = c.getApplicationContext();
        if (!needed(app)) {
            if (cb != null) cb.onDone(true, "无障碍模式，无需接口同步");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                AttendanceApi.Result r = syncBlocking(app);
                if (cb != null) {
                    cb.onDone(r.ok, r.ok ? "已同步 " + r.times.size() + " 条打卡记录" : r.message);
                }
            }
        }, "attendance-sync").start();
    }

    /**
     * 同步阻塞执行：查询接口并写入今日打卡时间，返回结果。
     * 供前台服务（MonitorService）在自有线程中调用——前台服务的进程优先级与
     * Doze 网络豁免能保证这段网络请求在锁屏到点时真正完成。
     * 无障碍模式直接返回一个 ok 的空结果（无需同步）。
     */
    public static AttendanceApi.Result syncBlocking(Context c) {
        final Context app = c.getApplicationContext();
        if (!needed(app)) {
            return new AttendanceApi.Result(true, "无障碍模式，无需接口同步",
                    new java.util.ArrayList<String>());
        }
        Config.Cred cred = Config.attCred(app);
        AttendanceApi.Result r = AttendanceApi.queryToday(cred);
        // 回写 token（登录成功或过期清零）
        if (cred.tokenChanged) Config.setAttToken(app, cred.token);
        if (r.ok) {
            List<String> times = r.times;
            if (!times.isEmpty()) {
                Config.recordTimes(app, times);
                Config.setLastTimes(app, join(times));
            }
            Config.setLastLog(app, "[接口] 今日打卡已同步 " + times.size() + " 条: " + join(times));
        } else {
            Config.setLastLog(app, "[接口] 同步失败: " + r.message + "（沿用已记录数据）");
        }
        return r;
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append("、");
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
