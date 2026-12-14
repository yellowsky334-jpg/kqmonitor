package com.byd.reminder;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.AsyncTask;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;

/**
 * 蒲公英自动更新检查。
 *
 * <p>蒲公英 apiv2/app/check（检查更新）与 apiv2/app/install（下载地址）接口
 * 对本项目 api_key 返回 1006 无权限；但 apiv2/app/builds（版本列表）有权限，
 * 其返回值第一个即最新版本，含 buildVersion / buildVersionNo / buildUpdateDescription，
 * 故改用 builds 自行判断。下载页走固定短链（永远指向最新版），不依赖 install 接口。</p>
 *
 * <p>检查在后台线程进行，失败一律静默，绝不影响 App 正常使用。</p>
 */
final class UpdateChecker {

    // 凭据不入库。本地自行填入自己的 Key；留空则自动禁用联网检查更新。
    // 注意：提交前请保持为空，不要把任何真实 Key 写回源码。
    private static final String API_KEY = "";
    private static final String APP_KEY = "";
    /** 有权限的版本列表接口 */
    private static final String ENDPOINT = "https://api.pgyer.com/apiv2/app/builds";
    /** 蒲公英安装短链：始终指向最新版本，供“立即更新”打开 */
    static final String INSTALL_URL = "https://www.pgyer.com/dakatixingzhushou";

    /** 最新版本的检查结果 */
    static final class Result {
        final boolean hasNew;
        final int serverCode;
        final String versionName;
        final String changeLog;

        Result(boolean hasNew, int serverCode, String versionName, String changeLog) {
            this.hasNew = hasNew;
            this.serverCode = serverCode;
            this.versionName = versionName;
            this.changeLog = changeLog;
        }
    }

    interface Callback {
        void onResult(Result result);
    }

    private UpdateChecker() { }

    /** 发起异步检查。失败/无网络时回调 null，调用方据此静默跳过。 */
    static void check(Context c, Callback cb) {
        if (API_KEY.isEmpty() || APP_KEY.isEmpty()) {
            if (cb != null) cb.onResult(null); // 未配置凭据：静默跳过，不联网
            return;
        }
        int localCode = localVersionCode(c);
        new CheckTask(c, localCode, cb).execute(API_KEY, APP_KEY);
    }

    private static int localVersionCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return -1;
        }
    }

    /** 写诊断日志，任何异常都吞掉，绝不影响主流程 */
    private static void diag(Context c, String line) {
        try { Config.appendDiag(c, line); } catch (Throwable ignored) { }
    }

    private static final class CheckTask extends AsyncTask<String, Void, Result> {
        private final Context ctx;
        private final int localCode;
        private final Callback cb;

        CheckTask(Context ctx, int localCode, Callback cb) {
            this.ctx = ctx;
            this.localCode = localCode;
            this.cb = cb;
        }

        @Override protected Result doInBackground(String... params) {
            HttpURLConnection conn = null;
            try {
                String body = "_api_key=" + params[0] + "&appKey=" + params[1];
                conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
                OutputStream os = conn.getOutputStream();
                os.write(body.getBytes(Charset.forName("UTF-8")));
                os.flush();
                os.close();

                int http = conn.getResponseCode();
                if (http != 200) {
                    diag(ctx, "[更新检查] HTTP=" + http);
                    return null;
                }
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), Charset.forName("UTF-8")));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject root = new JSONObject(sb.toString());
                if (root.optInt("code", -1) != 0) {
                    diag(ctx, "[更新检查] 接口code=" + root.optInt("code", -1));
                    return null;
                }
                JSONObject data = root.optJSONObject("data");
                if (data == null) return null;
                JSONArray list = data.optJSONArray("list");
                if (list == null || list.length() == 0) return null;

                // builds 返回按上传时间倒序，第一个即最新版；再以 buildIsLastest==1 二次确认
                JSONObject latest = null;
                for (int i = 0; i < list.length(); i++) {
                    JSONObject o = list.optJSONObject(i);
                    if (o == null) continue;
                    if ("1".equals(o.optString("buildIsLastest", ""))) { latest = o; break; }
                }
                if (latest == null) latest = list.optJSONObject(0);
                if (latest == null) return null;

                int serverCode = parseInt(latest.optString("buildVersionNo", "0"));
                String versionName = latest.optString("buildVersion", "");
                String changeLog = latest.optString("buildUpdateDescription", "");
                boolean hasNew = localCode > 0 && serverCode > localCode;
                diag(ctx, "[更新检查] 本地=" + localCode + " 服务器=" + serverCode
                        + " 版本=" + versionName + " 有新版=" + hasNew);
                return new Result(hasNew, serverCode, versionName, changeLog);
            } catch (Exception e) {
                diag(ctx, "[更新检查] 失败=" + e.getMessage());
                return null;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        @Override protected void onPostExecute(Result r) {
            if (cb != null) cb.onResult(r);
        }

        private static int parseInt(String s) {
            try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
        }
    }
}
