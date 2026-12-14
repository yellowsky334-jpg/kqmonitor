package com.byd.reminder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 考勤记录查询适配器（只读）。
 *
 * <p>用途：登录并查询今日打卡时间，供缺卡提醒使用。本类不含任何打卡写入/提交能力。</p>
 *
 * <ul>
 *   <li>BASE_URL  : https://moa.byd.com.cn:9011/moaas/services/sbiz/</li>
 *   <li>登录      : POST app/login          body=AES-CBC-PKCS5(JSON) → Base64</li>
 *   <li>记录查询  : POST app/getindexdata   body=AES({"empid":...})</li>
 * </ul>
 *
 * <p>所有方法均为同步网络调用，调用方必须在后台线程执行。</p>
 */
public final class AttendanceApi {
    private static final String BASE_URL = "https://moa.byd.com.cn:9011/moaas/services/sbiz/";

    private static final String AUTHENTICATION = "basic 2D418206FAC066056D888E78B0083561";
    private static final String SK_MATERIAL = "rAoq6mHopfKAzja2";
    private static final String IV_MATERIAL = "jsVMOHJ5D0OFgTkP";
    private static final String APP_VERSION = "6.3.1";
    private static final String OS_TYPE = "Android";

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static volatile boolean sslConfigured = false;

    private AttendanceApi() { }

    private static final class Device {
        final String deviceId;
        final String osVersion = "10";
        final String deviceBrand = "Android";
        final String deviceModel = "android";
        final String jgpushId = "";
        final String imsiCode = "460001234567890";
        final String macAddr = "00:1A:2B:3C:4D:5E";
        final String policyConfirm = "true";

        Device(String deviceId) { this.deviceId = deviceId; }
    }

    public static final class Result {
        public final boolean ok;
        public final String message;
        public final List<String> times;

        Result(boolean ok, String message, List<String> times) {
            this.ok = ok; this.message = message; this.times = times;
        }
        static Result fail(String msg) { return new Result(false, msg, new ArrayList<String>()); }
    }

    private static byte[] swapq(String material) {
        byte[] b = material.getBytes(UTF8);
        if (b.length != 16) return b;
        byte[] r = new byte[16];
        System.arraycopy(b, 8, r, 0, 8);
        System.arraycopy(b, 0, r, 8, 8);
        return r;
    }

    private static SecretKeySpec aesKey() { return new SecretKeySpec(swapq(SK_MATERIAL), "AES"); }
    private static IvParameterSpec aesIv() { return new IvParameterSpec(swapq(IV_MATERIAL)); }

    private static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, aesKey(), aesIv());
        return android.util.Base64.encodeToString(c.doFinal(plain.getBytes(UTF8)),
                android.util.Base64.NO_WRAP);
    }

    private static String decrypt(String b64) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, aesKey(), aesIv());
        byte[] raw = android.util.Base64.decode(b64.trim(), android.util.Base64.DEFAULT);
        return new String(c.doFinal(raw), UTF8);
    }

    private static synchronized void trustAll() {
        if (sslConfigured) return;
        try {
            TrustManager[] tm = new TrustManager[]{new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] chain, String authType) { }
                public void checkServerTrusted(X509Certificate[] chain, String authType) { }
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }};
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, tm, new SecureRandom());
            HttpsURLConnection.setDefaultSSLSocketFactory(sc.getSocketFactory());
            HttpsURLConnection.setDefaultHostnameVerifier(new HostnameVerifier() {
                public boolean verify(String hostname, SSLSession session) { return true; }
            });
            sslConfigured = true;
        } catch (Throwable ignored) { }
    }

    private static void headers(HttpURLConnection conn, String empid, String token) {
        conn.setRequestProperty("Accept-Language", "zh");
        conn.setRequestProperty("osType", OS_TYPE);
        conn.setRequestProperty("appVersion", APP_VERSION);
        conn.setRequestProperty("empid", empid == null ? "" : empid);
        conn.setRequestProperty("token", token == null ? "" : token);
        conn.setRequestProperty("authentication", AUTHENTICATION);
        conn.setRequestProperty("Content-Type", "application/json");
    }

    private static String post(String path, JSONObject bodyJson, String empid, String token) throws Exception {
        trustAll();
        String enc = encrypt(bodyJson.toString());
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(BASE_URL + path).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            headers(conn, empid, token);
            OutputStream os = conn.getOutputStream();
            os.write(enc.getBytes(UTF8));
            os.flush();
            os.close();

            int http = conn.getResponseCode();
            InputStream in = http >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) throw new IllegalStateException("HTTP=" + http + " 无响应体");
            BufferedReader br = new BufferedReader(new InputStreamReader(in, UTF8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            String text = sb.toString().trim();
            try {
                String stripped = text.replace("\"", "");
                return decrypt(stripped);
            } catch (Throwable t) {
                return text;
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String ensureToken(com.byd.reminder.Config.Cred cred) {
        if (cred == null) return null;
        if (!isBlank(cred.token)) return cred.token;
        String token = login(cred);
        if (!isBlank(token)) {
            cred.token = token;
            cred.tokenChanged = true;
        }
        return token;
    }

    public static String login(com.byd.reminder.Config.Cred cred) {
        try {
            Device dev = new Device(cred.deviceId);
            JSONObject body = new JSONObject();
            body.put("usrLogin", cred.username);
            body.put("password", cred.password);
            body.put("deviceId", dev.deviceId);
            body.put("osType", OS_TYPE);
            body.put("osVersion", dev.osVersion);
            body.put("deviceBrand", dev.deviceBrand);
            body.put("deviceModel", dev.deviceModel);
            body.put("jgpushId", dev.jgpushId);
            body.put("appVersion", APP_VERSION);
            body.put("imsiCode", dev.imsiCode);
            body.put("macAddr", dev.macAddr);
            body.put("policyConfirm", dev.policyConfirm);

            Config.appendDiag(cred.app, "[接口] 登录请求已发出 usr=" + mask(cred.username));
            String plain = post("app/login", body, cred.username, "");
            JSONObject data = new JSONObject(plain);
            String code = String.valueOf(data.opt("code"));
            if ("0".equals(code)) {
                String token = data.optJSONObject("msg") == null
                        ? null : data.optJSONObject("msg").optString("token");
                Config.appendDiag(cred.app, "[接口] 登录成功 code=0 token=" + (token == null ? "空" : "已获取"));
                return token;
            }
            Config.appendDiag(cred.app, "[接口] 登录失败 code=" + code + " msg=" + safeMsg(data));
            return null;
        } catch (Throwable t) {
            Config.appendDiag(cred.app, "[接口] 登录异常=" + t.getMessage());
            return null;
        }
    }

    /** 查询今日打卡时间（只读）。 */
    public static Result queryToday(com.byd.reminder.Config.Cred cred) {
        if (cred == null || cred.app == null) return Result.fail("配置为空");
        if (isBlank(cred.username) || isBlank(cred.password)) return Result.fail("账号或密码未填写");
        try {
            String token = ensureToken(cred);
            if (isBlank(token)) return Result.fail("登录失败，请检查账号密码");
            JSONObject body = new JSONObject();
            body.put("empid", cred.username);
            Config.appendDiag(cred.app, "[接口] 查询 getindexdata empid=" + mask(cred.username));
            String plain = post("app/getindexdata", body, cred.username, token);
            JSONObject data = new JSONObject(plain);
            String code = String.valueOf(data.opt("code"));
            if (!"0".equals(code)) {
                Config.appendDiag(cred.app, "[接口] 查询失败 code=" + code + " msg=" + safeMsg(data));
                cred.token = ""; cred.tokenChanged = true;
                return Result.fail("查询失败 code=" + code);
            }
            JSONObject msg = data.optJSONObject("msg");
            if (msg == null) return Result.fail("响应无 msg");

            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
            List<String> times = new ArrayList<>();
            extract(msg.optJSONArray("atts"), today, times);
            extract(msg.optJSONArray("signs"), today, times);
            List<String> uniq = new ArrayList<>();
            for (String t : times) if (!uniq.contains(t)) uniq.add(t);
            java.util.Collections.sort(uniq);
            Config.appendDiag(cred.app, "[接口] 查询成功，今日打卡 " + uniq.size() + " 条: " + uniq);
            return new Result(true, "OK", uniq);
        } catch (Throwable t) {
            Config.appendDiag(cred.app, "[接口] 查询异常=" + t.getMessage());
            return Result.fail("查询异常=" + t.getMessage());
        }
    }

    private static void extract(JSONArray arr, String today, List<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String t = o.optString("ATTDATE", "");
            if (t.length() >= 16 && t.startsWith(today)) {
                String hhmm = t.substring(11, 16);
                if (hhmm.matches("([01]?\\d|2[0-3]):[0-5]\\d")) out.add(hhmm);
            }
        }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private static String mask(String s) {
        if (isBlank(s)) return "(空)";
        return s.length() <= 3 ? "***" : s.substring(0, 2) + "***" + s.substring(s.length() - 1);
    }
    private static String safeMsg(JSONObject data) {
        String m = data.optString("msg", "");
        return m.length() > 80 ? m.substring(0, 80) : m;
    }
}
