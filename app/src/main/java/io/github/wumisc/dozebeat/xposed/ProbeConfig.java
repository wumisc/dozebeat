package io.github.wumisc.dozebeat.xposed;

import android.os.Bundle;
import android.util.Base64;

/**
 * 探针配置：热重载时通过 Bundle 跨代传递，只放 classloader 无关的原始值。
 *
 * 键位：
 *  - color：ARGB int，测试线颜色（默认 0xFFFF3040 红）
 *  - enabled：boolean，是否显示测试层
 *  - thicknessDp：int，线高（默认 1）
 */
public final class ProbeConfig {

    public static final String KEY_COLOR = "color";
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_LYRIC = "lyric";
    private static volatile boolean sLyric = true;
    public static final String KEY_THICKNESS = "thickness";
    public static final String KEY_MODE = "mode";
    public static final String KEY_TEXT = "text";
    public static final String KEY_SIGNATURE = "signature";
    public static final String KEY_DENSITY = "density";
    public static final String KEY_BURST = "burst";
    public static final String KEY_AOD_BURST = "aodBurst";
    public static final String KEY_IMAGE_DATA = "imageData";
    public static final String KEY_IMAGE_ASPECT = "imageAspect";
    public static final String KEY_PRESET = "preset";
    public static final String KEY_PARTICLE_SIZE = "particleSize";
    public static final String KEY_BRIGHTNESS = "brightness";
    public static final String KEY_SPIN_SPEED = "spinSpeed";
    public static final String KEY_LYRIC_OFFSET = "lyricOffsetMs";
    public static final String KEY_PUSH_LYRIC = "pushLyric";

    private static volatile int sColor = 0xFFFF3040;
    private static volatile boolean sEnabled = true;
    private static volatile int sThicknessDp = 1;
    private static volatile String sMode = "text";
    private static volatile String sText = "DozeBeat";
    private static volatile String sSignature = "";
    private static volatile int sDensity = 600;
    private static volatile long sBurstSeq = 0L;
    private static volatile boolean sAodBurst = false;
    private static volatile String sImageData = "";
    private static volatile float sImageAspect = 1f;
    private static volatile String sPreset = "";
    private static volatile float sParticleSize = 1f;
    private static volatile float sBrightness = 1f;
    private static volatile float sSpinSpeed = 1f;
    private static volatile int sLyricOffsetMs = 0;

    private ProbeConfig() { }

    /**
     * 配置也要跨 classloader 世代活着。
     * 新世代静态字段是默认值，若不回填，App 下发的文字会退回 "DozeBeat"（日志里就是这么丢的）。
     */
    private static volatile boolean sRestored = false;

    private static String pk(String k) {
        return "dozebeat.cfg." + android.os.Process.myPid() + "." + k;
    }

    private static void save(String k, String v) {
        try {
            System.setProperty(pk(k), v == null ? "" : v);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void restore() {
        if (sRestored) return;
        sRestored = true;
        try {
            String v;
            if ((v = System.getProperty(pk(KEY_TEXT))) != null && !v.isEmpty()) sText = v;
            if ((v = System.getProperty(pk(KEY_SIGNATURE))) != null && !v.isEmpty()) sSignature = v;
            if ((v = System.getProperty(pk(KEY_MODE))) != null && !v.isEmpty()) sMode = v;
            if ((v = System.getProperty(pk(KEY_COLOR))) != null && !v.isEmpty()) sColor = (int) Long.parseLong(v);
            if ((v = System.getProperty(pk(KEY_DENSITY))) != null && !v.isEmpty()) sDensity = Integer.parseInt(v);
            if ((v = System.getProperty(pk(KEY_ENABLED))) != null && !v.isEmpty()) sEnabled = "1".equals(v);
            if ((v = System.getProperty(pk("lyric"))) != null && !v.isEmpty()) sLyric = "1".equals(v);
            if ((v = System.getProperty(pk(KEY_AOD_BURST))) != null && !v.isEmpty()) sAodBurst = "1".equals(v);
            if ((v = System.getProperty(pk(KEY_IMAGE_DATA))) != null) sImageData = v;
            if ((v = System.getProperty(pk(KEY_IMAGE_ASPECT))) != null && !v.isEmpty()) {
                try { sImageAspect = Float.parseFloat(v); } catch (Throwable ignored) { }
            }
            if ((v = System.getProperty(pk(KEY_PRESET))) != null) sPreset = v;
            if ((v = System.getProperty(pk(KEY_PARTICLE_SIZE))) != null && !v.isEmpty()) {
                try { sParticleSize = Float.parseFloat(v); } catch (Throwable ignored) { }
            }
            if ((v = System.getProperty(pk(KEY_BRIGHTNESS))) != null && !v.isEmpty()) {
                try { sBrightness = Float.parseFloat(v); } catch (Throwable ignored) { }
            }
            if ((v = System.getProperty(pk(KEY_SPIN_SPEED))) != null && !v.isEmpty()) {
                try { sSpinSpeed = Float.parseFloat(v); } catch (Throwable ignored) { }
            }
            if ((v = System.getProperty(pk(KEY_LYRIC_OFFSET))) != null && !v.isEmpty()) {
                try { sLyricOffsetMs = Integer.parseInt(v); } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) {
        }
    }

    public static int color() { return sColor; }

    public static boolean enabled() { return sEnabled; }

    public static boolean lyric() { return sLyric; }

    public static int thicknessDp() { return sThicknessDp; }

    public static String mode() { return sMode; }

    public static String text() { return sText; }

    public static String signature() { return sSignature; }

    public static int density() { return sDensity; }

    public static long burstSeq() { return sBurstSeq; }

    public static boolean aodBurst() { return sAodBurst; }

    public static String imageData() { return sImageData; }

    public static float imageAspect() { return sImageAspect; }

    public static String preset() { return sPreset; }

    public static float particleSize() { return sParticleSize; }

    public static float brightness() { return sBrightness; }

    public static float spinSpeed() { return sSpinSpeed; }

    public static int lyricOffsetMs() { return sLyricOffsetMs; }

    /** App 的通知使用权服务推来的当前歌词句：ts\u0001cur\u0001next\u0001title（同进程跨 classloader 用系统属性） */
    public static void setPushedLyric(String cur, String next, String title) {
        String v = android.os.SystemClock.elapsedRealtime()
                + "\u0001" + cleanLyric(cur)
                + "\u0001" + cleanLyric(next)
                + "\u0001" + cleanLyric(title);
        try { System.setProperty(pk(KEY_PUSH_LYRIC), v); } catch (Throwable ignored) { }
    }

    /** 新格式：附带整段歌词文本与当前播放位置，宿主本地按时间推进，不再依赖 App 常驻 */
    public static void setPushedLyric(String cur, String next, String title, String raw, long posMs) {
        if (raw == null || raw.isEmpty()) {
            setPushedLyric(cur, next, title);
            return;
        }
        String body = raw.length() > 32000 ? raw.substring(0, 32000) : raw;
        String b64 = Base64.encodeToString(body.getBytes(java.nio.charset.StandardCharsets.UTF_8), Base64.NO_WRAP);
        String v = android.os.SystemClock.elapsedRealtime()
                + "\u0001" + cleanLyric(cur)
                + "\u0001" + cleanLyric(next)
                + "\u0001" + cleanLyric(title)
                + "\u0001" + b64
                + "\u0001" + posMs;
        try { System.setProperty(pk(KEY_PUSH_LYRIC), v); } catch (Throwable ignored) { }
    }

    private static String cleanLyric(String s) {
        if (s == null) return "";
        String c = s.replace('\n', ' ').replace('\r', ' ').replace('\u0001', ' ').trim();
        return c.length() > 80 ? c.substring(0, 80) : c;
    }

    /** 打包成 App 侧同款 EffectSettings，供粒子层直接消费 */
    public static io.github.wumisc.dozebeat.effect.EffectSettings toSettings() {
        return new io.github.wumisc.dozebeat.effect.EffectSettings(
                sMode, sText, sSignature, sColor, sDensity, sEnabled, sAodBurst,
                sLyric, sImageData, sImageAspect, sPreset,
                sParticleSize, sBrightness, sSpinSpeed, sLyricOffsetMs);
    }

    private static void persistAll() {
        save(KEY_TEXT, sText);
        save(KEY_SIGNATURE, sSignature);
        save(KEY_MODE, sMode);
        save(KEY_COLOR, String.valueOf((long) sColor));
        save(KEY_DENSITY, String.valueOf(sDensity));
        save(KEY_ENABLED, sEnabled ? "1" : "0");
        save("lyric", sLyric ? "1" : "0");
        save(KEY_AOD_BURST, sAodBurst ? "1" : "0");
        save(KEY_IMAGE_DATA, sImageData);
        save(KEY_IMAGE_ASPECT, String.valueOf(sImageAspect));
        save(KEY_PRESET, sPreset);
        save(KEY_PARTICLE_SIZE, String.valueOf(sParticleSize));
        save(KEY_BRIGHTNESS, String.valueOf(sBrightness));
        save(KEY_SPIN_SPEED, String.valueOf(sSpinSpeed));
        save(KEY_LYRIC_OFFSET, String.valueOf(sLyricOffsetMs));
    }

    /** 从热重载 extras 应用配置；null / 缺字段时保持原值 */
    public static synchronized void apply(Bundle extras) {
        if (extras == null) return;
        restore();
        try {
            if (extras.containsKey(KEY_COLOR)) {
                sColor = extras.getInt(KEY_COLOR, sColor);
            }
            if (extras.containsKey(KEY_LYRIC)) {
                sLyric = extras.getBoolean(KEY_LYRIC, sLyric);
            }
            if (extras.containsKey(KEY_ENABLED)) {
                sEnabled = extras.getBoolean(KEY_ENABLED, sEnabled);
            }
            if (extras.containsKey(KEY_MODE)) {
                sMode = extras.getString(KEY_MODE, sMode);
            }
            if (extras.containsKey(KEY_TEXT)) {
                sText = extras.getString(KEY_TEXT, sText);
            }
            if (extras.containsKey(KEY_SIGNATURE)) {
                sSignature = extras.getString(KEY_SIGNATURE, sSignature);
            }
            if (extras.containsKey(KEY_DENSITY)) {
                sDensity = Math.max(200, Math.min(1400, extras.getInt(KEY_DENSITY, sDensity)));
            }
            if (extras.containsKey(KEY_AOD_BURST)) {
                sAodBurst = extras.getBoolean(KEY_AOD_BURST, sAodBurst);
            }
            if (extras.containsKey(KEY_IMAGE_DATA)) {
                String d = extras.getString(KEY_IMAGE_DATA, sImageData);
                sImageData = d == null ? "" : d;
            }
            if (extras.containsKey(KEY_IMAGE_ASPECT)) {
                sImageAspect = extras.getFloat(KEY_IMAGE_ASPECT, sImageAspect);
            }
            if (extras.containsKey(KEY_PRESET)) {
                String pr = extras.getString(KEY_PRESET, sPreset);
                sPreset = pr == null ? "" : pr;
            }
            if (extras.containsKey(KEY_PARTICLE_SIZE)) {
                sParticleSize = extras.getFloat(KEY_PARTICLE_SIZE, sParticleSize);
            }
            if (extras.containsKey(KEY_BRIGHTNESS)) {
                sBrightness = extras.getFloat(KEY_BRIGHTNESS, sBrightness);
            }
            if (extras.containsKey(KEY_SPIN_SPEED)) {
                sSpinSpeed = extras.getFloat(KEY_SPIN_SPEED, sSpinSpeed);
            }
            if (extras.containsKey(KEY_LYRIC_OFFSET)) {
                sLyricOffsetMs = Math.max(-2000, Math.min(2000,
                        extras.getInt(KEY_LYRIC_OFFSET, sLyricOffsetMs)));
            }
            if (extras.getBoolean(KEY_BURST, false)) {
                sBurstSeq = System.currentTimeMillis();
            }
            if (extras.containsKey(KEY_THICKNESS)) {
                int t = extras.getInt(KEY_THICKNESS, sThicknessDp);
                sThicknessDp = Math.max(1, Math.min(6, t));
            }
            persistAll();
        } catch (Throwable ignored) {
        }
    }
}