package io.github.wumisc.dozebeat.xposed;

import android.os.Bundle;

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
    public static final String KEY_THICKNESS = "thickness";

    private static volatile int sColor = 0xFFFF3040;
    private static volatile boolean sEnabled = true;
    private static volatile int sThicknessDp = 1;

    private ProbeConfig() { }

    public static int color() { return sColor; }

    public static boolean enabled() { return sEnabled; }

    public static int thicknessDp() { return sThicknessDp; }

    /** 从热重载 extras 应用配置；null / 缺字段时保持原值 */
    public static void apply(Bundle extras) {
        if (extras == null) return;
        try {
            if (extras.containsKey(KEY_COLOR)) {
                sColor = extras.getInt(KEY_COLOR, sColor);
            }
            if (extras.containsKey(KEY_ENABLED)) {
                sEnabled = extras.getBoolean(KEY_ENABLED, sEnabled);
            }
            if (extras.containsKey(KEY_THICKNESS)) {
                int t = extras.getInt(KEY_THICKNESS, sThicknessDp);
                sThicknessDp = Math.max(1, Math.min(6, t));
            }
        } catch (Throwable ignored) {
        }
    }
}