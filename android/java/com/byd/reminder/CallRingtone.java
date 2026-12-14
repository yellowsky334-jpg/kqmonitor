package com.byd.reminder;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.text.TextUtils;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 模拟来电模式专属声音（v4.6）。
 *
 * <p>来电为独占提醒方式，不走"响铃"勾选；本模块负责其声音，与闹钟声音完全独立。</p>
 *
 * <p>内置音为代码合成的微信风格"叮咚"双音来电提示（E5→C5，带起音/衰减包络与二次谐波，
 * 循环播放）。实现为运行时生成 16bit PCM WAV 到应用缓存，再用 MediaPlayer 循环，
 * 全程离线、不依赖任何外部音频资源或网络，锁屏/勿扰下走 ALARM 流仍能可靠发声。</p>
 *
 * <p>用户也可在设置里改选系统铃声或本地音频文件（Config.CALL_SRC_CUSTOM）。</p>
 */
public final class CallRingtone {
    private CallRingtone() { }

    private static final String TONE_FILE = "call_tone_wechat.wav";
    private static MediaPlayer player;
    private static int oldAlarmVolume = -1;
    private static AudioManager audioManager;

    /** 播放来电声音：按配置选内置仿真音或自定义 URI。循环，直到 stop() */
    public static void play(Context c) {
        stop();
        final AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        audioManager = am;
        if (am != null) {
            oldAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM);
            try {
                int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM);
                am.setStreamVolume(AudioManager.STREAM_ALARM, max, 0);
            } catch (Exception ignored) { }
        }

        Uri uri = resolveUri(c);
        Config.appendDiag(c, "[来电声] 使用铃声源=" + uri);
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(audioAttributes());
            if (uri == null) throw new IllegalStateException("无可用来电声音源");
            mp.setDataSource(c, uri);
            mp.setLooping(true);
            mp.prepare(); // 同步 prepare：后台广播返回前就绪，避免被系统冻结导致不响
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                    stop();
                    return true;
                }
            });
            mp.start();
            player = mp;
            Config.appendDiag(c, "[来电声] 已 start（循环）");
        } catch (Exception e) {
            Config.appendDiag(c, "[来电声] 播放失败=" + e.getMessage());
            restoreVolume();
        }
    }

    /** 只停止来电声音并恢复音量 */
    public static void stop() {
        if (player != null) {
            try { if (player.isPlaying()) player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        restoreVolume();
    }

    private static void restoreVolume() {
        if (audioManager != null && oldAlarmVolume >= 0) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, oldAlarmVolume, 0);
            } catch (Exception ignored) { }
        }
        oldAlarmVolume = -1;
    }

    private static AudioAttributes audioAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
    }

    /** 配置来源 → 实际播放 URI：自定义优先，否则内置合成音 */
    private static Uri resolveUri(Context c) {
        if (Config.getCallSoundSrc(c) == Config.CALL_SRC_CUSTOM) {
            String custom = Config.getCallSoundUri(c);
            if (!TextUtils.isEmpty(custom)) {
                try { return Uri.parse(custom); } catch (Exception ignored) { }
            }
        }
        return builtinUri(c);
    }

    /** 内置微信风格来电音的 URI，文件不存在时即时合成 */
    private static Uri builtinUri(Context c) {
        try {
            File f = new File(c.getCacheDir(), TONE_FILE);
            if (!f.exists() || f.length() == 0) writeBuiltinWav(f);
            return Uri.fromFile(f);
        } catch (Exception e) {
            Config.appendDiag(c, "[来电声] 内置音合成失败=" + e.getMessage());
            return null;
        }
    }

    /**
     * 代码合成"叮咚"双音（微信语音来电风格）：
     * 音1 E5(659.25Hz) 0.30s → 静音 0.10s → 音2 C5(523.25Hz) 0.42s → 静音 0.55s，循环。
     * 每音叠加二次谐波并施加起音/指数衰减包络，模拟清脆的金属提示音。
     */
    private static void writeBuiltinWav(File out) throws Exception {
        final int rate = 44100;
        final short bits = 16;
        final double f1 = 659.25, f2 = 523.25;   // E5, C5
        final double dur1 = 0.30, dur2 = 0.42;
        final double gap = 0.10, tail = 0.55;
        final double attack = 0.008, decay = 5.2; // 起音 8ms，指数衰减系数

        int n1 = (int) (dur1 * rate);
        int n2 = (int) (dur2 * rate);
        int nGap = (int) (gap * rate);
        int nTail = (int) (tail * rate);
        int total = n1 + nGap + n2 + nTail;
        byte[] pcm = new byte[total * 2];

        int pos = 0;
        pos = writeTone(pcm, pos, rate, f1, n1, attack, decay);
        pos += nGap; // 静音间隔
        pos = writeTone(pcm, pos, rate, f2, n2, attack, decay);
        // 余下 nTail 保持 0（静音），循环时形成"叮咚…叮咚…"节奏

        byte[] header = wavHeader(pcm.length, rate, bits);
        FileOutputStream fos = new FileOutputStream(out);
        try {
            fos.write(header);
            fos.write(pcm);
            fos.flush();
        } finally {
            fos.close();
        }
    }

    /** 写入一个带包络的正弦音（含二次谐波），返回结束后的 sample 位置 */
    private static int writeTone(byte[] pcm, int startSample, int rate,
                                 double freq, int samples, double attack, double decay) {
        int pos = startSample;
        for (int i = 0; i < samples; i++) {
            double t = i / (double) rate;
            double env;
            if (t < attack) env = t / attack;
            else env = Math.exp(-(t - attack) * decay);
            double wave = Math.sin(2 * Math.PI * freq * t)
                    + 0.28 * Math.sin(2 * Math.PI * freq * 2 * t); // 二次谐波增加清脆感
            double v = wave * env * 0.5;
            if (v > 1) v = 1;
            if (v < -1) v = -1;
            short s = (short) (v * 32767);
            pcm[pos * 2] = (byte) (s & 0xff);
            pcm[pos * 2 + 1] = (byte) ((s >> 8) & 0xff);
            pos++;
        }
        return pos;
    }

    /** 标准 44 字节 PCM WAV 头（小端） */
    private static byte[] wavHeader(int dataLen, int rate, short bits) {
        byte[] h = new byte[44];
        putAscii(h, 0, "RIFF");
        putIntLE(h, 4, 36 + dataLen);
        putAscii(h, 8, "WAVE");
        putAscii(h, 12, "fmt ");
        putIntLE(h, 16, 16);              // fmt chunk 长度
        putShortLE(h, 20, (short) 1);     // PCM
        putShortLE(h, 22, (short) 1);     // 单声道
        putIntLE(h, 24, rate);            // 采样率
        putIntLE(h, 28, rate * 2);        // 字节率 = 采样率 * 块对齐
        putShortLE(h, 32, (short) 2);     // 块对齐 = 16bit/8 * 1ch
        putShortLE(h, 34, bits);          // 位深
        putAscii(h, 36, "data");
        putIntLE(h, 40, dataLen);
        return h;
    }

    private static void putAscii(byte[] b, int off, String s) {
        for (int i = 0; i < s.length(); i++) b[off + i] = (byte) s.charAt(i);
    }
    private static void putIntLE(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
        b[off + 2] = (byte) ((v >> 16) & 0xff);
        b[off + 3] = (byte) ((v >> 24) & 0xff);
    }
    private static void putShortLE(byte[] b, int off, short v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
    }
}
