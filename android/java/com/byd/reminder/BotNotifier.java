package com.byd.reminder;

import android.content.Context;
import android.os.PowerManager;
import android.text.TextUtils;
import android.util.Base64;

import org.json.JSONObject;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 机器人推送：把打卡提醒通过用户填写的 webhook 发到企微群 / 钉钉群 / 飞书群。
 * - 纯原生 HttpURLConnection，无第三方依赖；
 * - 后台线程 + WakeLock，锁屏/Doze 下也能完成推送；
 * - 疯狂提醒模式：1 秒 1 条连发 10 条；
 * - 飞书支持签名校验（HmacSHA256，密钥由用户填写）；
 * - 每条结果写入诊断日志，失败不影响提醒主链路。
 * 仅做消息推送，不读取任何群消息、不涉及隐私。
 */
public final class BotNotifier {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static volatile boolean sslConfigured = false;
    public static final int CRAZY_COUNT = 10;   // 疯狂模式条数
    public static final int CRAZY_INTERVAL_MS = 1000; // 每条间隔

    private BotNotifier() { }

    /** 是否在提醒时触发推送 */
    public static boolean shouldFire(Context c) {
        return Config.isBotEnabled(c) && !TextUtils.isEmpty(Config.getBotWebhook(c));
    }

    /**
     * 提醒触发时调用。内部起后台线程 + WakeLock 完成推送，不阻塞调用方。
     * @param title 提醒标题（含班次）
     * @param content 提醒正文
     */
    public static void fire(final Context c, String title, String content) {
        if (!shouldFire(c)) return;
        final String msg = buildMessage(c, title, content);
        final int count = Config.isBotCrazy(c) ? CRAZY_COUNT : 1;
        push(c, msg, count);
    }

    /** 设置页"测试推送"按钮：无论开关都推一次，用固定文案 */
    public static void test(final Context c) {
        final String webhook = Config.getBotWebhook(c);
        if (TextUtils.isEmpty(webhook)) {
            Config.appendDiag(c, "[机器人] 未填写 webhook，无法测试");
            return;
        }
        // 含"打卡"关键词：飞书/钉钉若开了自定义关键词安全设置也能通过校验
        String msg = "【" + Config.getBotName(c) + "】打卡提醒测试：机器人推送已连通 ✅";
        final int count = Config.isBotCrazy(c) ? CRAZY_COUNT : 1;
        push(c, msg, count);
    }

    /** 后台线程 + WakeLock 执行 N 条推送 */
    private static void push(final Context c, final String msg, final int count) {
        final PowerManager.WakeLock[] wl = new PowerManager.WakeLock[1];
        try {
            PowerManager pm = (PowerManager) c.getApplicationContext()
                    .getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wl[0] = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bydreminder:bot");
                wl[0].setReferenceCounted(false);
                // 疯狂模式最多 10 秒 + 网络超时，给 60 秒上限
                wl[0].acquire(60000L);
            }
        } catch (Throwable ignored) { }

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    trustAll();
                    String webhook = Config.getBotWebhook(c);
                    int platform = Config.getBotPlatform(c);
                    int ok = 0;
                    for (int i = 0; i < count; i++) {
                        String text = msg;
                        if (count > 1) {
                            text = "【" + Config.getBotName(c) + "·疯狂提醒 " + (i + 1) + "/" + count + "】"
                                    + stripPrefix(msg) + " 请立即打卡！";
                        }
                        String body;
                        if (platform == Config.BOT_FEISHU) {
                            body = feishuBody(text, Config.getBotSecret(c));
                        } else if (platform == Config.BOT_DINGTALK) {
                            body = dingtalkBody(text);
                        } else {
                            body = wecomBody(text);
                        }
                        try {
                            String resp = httpPost(webhook, body);
                            JSONObject jo = new JSONObject(resp);
                            // 企微/钉钉用 errcode；飞书用 code（成功均为 0）
                            int code = platform == Config.BOT_FEISHU
                                    ? jo.optInt("code", -1)
                                    : jo.optInt("errcode", jo.optInt("code", -1));
                            if (code == 0) ok++;
                            Config.appendDiag(c, "[机器人] 第" + (i + 1) + "/" + count
                                    + "条返回=" + resp.substring(0, Math.min(160, resp.length())));
                        } catch (Throwable e) {
                            Config.appendDiag(c, "[机器人] 第" + (i + 1) + "/" + count
                                    + "条失败=" + e.getMessage());
                        }
                        if (i < count - 1) {
                            try { Thread.sleep(CRAZY_INTERVAL_MS); }
                            catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                        }
                    }
                    Config.appendDiag(c, "[机器人] 推送完成，成功 " + ok + "/" + count + " 条");
                } finally {
                    try { if (wl[0] != null && wl[0].isHeld()) wl[0].release(); }
                    catch (Throwable ignored) { }
                }
            }
        }, "bot-notify").start();
    }

    /** 组装普通推送文案 */
    private static String buildMessage(Context c, String title, String content) {
        String head = "【" + Config.getBotName(c) + "】";
        String body = TextUtils.isEmpty(content) ? title : content;
        return head + body;
    }

    /** 去掉已有的【xxx】前缀，供疯狂模式重排 */
    private static String stripPrefix(String msg) {
        int end = msg.indexOf('】');
        if (end > 0 && msg.startsWith("【")) return msg.substring(end + 1);
        return msg;
    }

    /** 企微群机器人 text 消息体 */
    private static String wecomBody(String text) {
        try {
            JSONObject textObj = new JSONObject();
            textObj.put("content", text);
            JSONObject body = new JSONObject();
            body.put("msgtype", "text");
            body.put("text", textObj);
            return body.toString();
        } catch (Throwable e) {
            return "{\"msgtype\":\"text\",\"text\":{\"content\":\"打卡提醒\"}}";
        }
    }

    /** 钉钉群机器人 text 消息体 */
    private static String dingtalkBody(String text) {
        try {
            JSONObject textObj = new JSONObject();
            textObj.put("content", text);
            JSONObject body = new JSONObject();
            body.put("msgtype", "text");
            body.put("text", textObj);
            return body.toString();
        } catch (Throwable e) {
            return "{\"msgtype\":\"text\",\"text\":{\"content\":\"打卡提醒\"}}";
        }
    }

    /** 飞书群机器人 text 消息体；secret 非空则按官方签名算法追加 timestamp + sign */
    private static String feishuBody(String text, String secret) {
        try {
            JSONObject content = new JSONObject();
            content.put("text", text);
            JSONObject body = new JSONObject();
            body.put("msg_type", "text");
            body.put("content", content);
            if (!TextUtils.isEmpty(secret)) {
                long ts = System.currentTimeMillis() / 1000L;
                body.put("timestamp", String.valueOf(ts));
                body.put("sign", feishuSign(secret, ts));
            }
            return body.toString();
        } catch (Throwable e) {
            return "{\"msg_type\":\"text\",\"content\":{\"text\":\"打卡提醒\"}}";
        }
    }

    /**
     * 飞书签名：stringToSign = timestamp + "\n" + secret，
     * 以该字符串为 key、空字节数组为 data 做 HmacSHA256，结果 Base64 编码。
     */
    private static String feishuSign(String secret, long ts) throws Exception {
        String stringToSign = ts + "\n" + secret;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(stringToSign.getBytes(UTF8), "HmacSHA256"));
        byte[] sign = mac.doFinal(new byte[0]);
        return Base64.encodeToString(sign, Base64.NO_WRAP);
    }

    /** 裸 POST JSON，返回响应字符串 */
    private static String httpPost(String urlStr, String json) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            OutputStream os = conn.getOutputStream();
            os.write(json.getBytes(UTF8));
            os.flush();
            os.close();
            int http = conn.getResponseCode();
            InputStream in = http >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) throw new IllegalStateException("HTTP=" + http);
            BufferedReader br = new BufferedReader(new InputStreamReader(in, UTF8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return sb.toString().trim();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 跳过证书校验（webhook 多为合法证书，兜底避免个别环境链异常） */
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
}
