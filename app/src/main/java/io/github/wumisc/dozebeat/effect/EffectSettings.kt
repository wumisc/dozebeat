package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.os.Bundle

/**
 * 特效配置（App 侧真值来源）。
 *
 * 与 hook 侧的 ProbeConfig 字段一一对应：App 改完先存本地，再把同样的 Bundle
 * 广播给宿主进程，宿主侧不需要读 App 的 SharedPreferences（跨 uid 读不到）。
 */
data class EffectSettings(
    val mode: String = MODE_TEXT,
    val text: String = DEFAULT_TEXT,
    val signature: String = "",
    val color: Int = 0xFF00E5FF.toInt(),
    val density: Int = 600,
    val enabled: Boolean = true,
    /** 每次息屏进入 AOD 都自动爆一次，便于验证，不用手动点 */
    val aodBurst: Boolean = false,
    /** 歌词模式：有正在播放的媒体且能读到歌词时，AOD 直接显示当前一句 */
    val lyricEnabled: Boolean = true,
    /** 图片粒子模式：非空时用图片轮廓点阵代替文字（"x,y;x,y..."，坐标 0..1000） */
    val imageData: String = "",
    /** 图片宽高比（宽/高），用于按原比例居中排版 */
    val imageAspect: Float = 1f,
    /** 经典粒子特效：非空时优先显示 3D 玫瑰/爱心/银河/烟花/星球 */
    val preset: String = "",
    /** 粒子大小倍率（0.7 ~ 1.4） */
    val particleSize: Float = 1f,
    /** 粒子亮度倍率（0.6 ~ 1.1） */
    val brightness: Float = 1f,
    /** 3D 特效旋转速度倍率（0.3 ~ 1.8） */
    val spinSpeed: Float = 1f,
    /** 歌词同步偏移（毫秒）：正值让歌词提前，负值延后 */
    val lyricOffsetMs: Int = 0,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putString(KEY_MODE, mode)
        putString(KEY_TEXT, text)
        putString(KEY_SIGNATURE, signature)
        putInt(KEY_COLOR, color)
        putInt(KEY_DENSITY, density)
        putBoolean(KEY_ENABLED, enabled)
        putBoolean(KEY_AOD_BURST, aodBurst)
        putBoolean(KEY_LYRIC, lyricEnabled)
        putString(KEY_IMAGE_DATA, imageData)
        putFloat(KEY_IMAGE_ASPECT, imageAspect)
        putString(KEY_PRESET, preset)
        putFloat(KEY_PARTICLE_SIZE, particleSize)
        putFloat(KEY_BRIGHTNESS, brightness)
        putFloat(KEY_SPIN_SPEED, spinSpeed)
        putInt(KEY_LYRIC_OFFSET, lyricOffsetMs)
    }

    companion object {
        const val DEFAULT_TEXT = "新年快乐"

        const val MODE_LINE = "line"
        const val MODE_TEXT = "text"
        const val MODE_BURST = "burst"

        const val KEY_MODE = "mode"
        const val KEY_TEXT = "text"
        const val KEY_SIGNATURE = "signature"
        const val KEY_COLOR = "color"
        const val KEY_DENSITY = "density"
        const val KEY_ENABLED = "enabled"
        const val KEY_AOD_BURST = "aodBurst"
        const val KEY_LYRIC = "lyric"
        const val KEY_IMAGE_DATA = "imageData"
        const val KEY_IMAGE_ASPECT = "imageAspect"
        const val KEY_PRESET = "preset"
        const val KEY_PARTICLE_SIZE = "particleSize"
        const val KEY_BRIGHTNESS = "brightness"
        const val KEY_SPIN_SPEED = "spinSpeed"
        const val KEY_LYRIC_OFFSET = "lyricOffsetMs"

        private const val PREF = "effect"

        fun load(context: Context): EffectSettings {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            return EffectSettings(
                mode = p.getString(KEY_MODE, MODE_TEXT) ?: MODE_TEXT,
                // 老版本默认文字是 DozeBeat：升级时迁移成新的默认“新年快乐”
                text = run {
                    val saved = p.getString(KEY_TEXT, DEFAULT_TEXT) ?: DEFAULT_TEXT
                    if (saved.isBlank() || saved == "DozeBeat") DEFAULT_TEXT else saved
                },
                signature = p.getString(KEY_SIGNATURE, "") ?: "",
                color = p.getInt(KEY_COLOR, 0xFF00E5FF.toInt()),
                density = p.getInt(KEY_DENSITY, 600),
                enabled = p.getBoolean(KEY_ENABLED, true),
                aodBurst = p.getBoolean(KEY_AOD_BURST, false),
                lyricEnabled = p.getBoolean(KEY_LYRIC, true),
                imageData = p.getString(KEY_IMAGE_DATA, "") ?: "",
                imageAspect = p.getFloat(KEY_IMAGE_ASPECT, 1f),
                preset = p.getString(KEY_PRESET, "") ?: "",
                particleSize = p.getFloat(KEY_PARTICLE_SIZE, 1f),
                brightness = p.getFloat(KEY_BRIGHTNESS, 1f),
                spinSpeed = p.getFloat(KEY_SPIN_SPEED, 1f),
                lyricOffsetMs = p.getInt(KEY_LYRIC_OFFSET, 0),
            )
        }

        fun save(context: Context, s: EffectSettings) {
            context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString(KEY_MODE, s.mode)
                .putString(KEY_TEXT, s.text)
                .putString(KEY_SIGNATURE, s.signature)
                .putInt(KEY_COLOR, s.color)
                .putInt(KEY_DENSITY, s.density)
                .putBoolean(KEY_ENABLED, s.enabled)
                .putBoolean(KEY_AOD_BURST, s.aodBurst)
                .putBoolean(KEY_LYRIC, s.lyricEnabled)
                .putString(KEY_IMAGE_DATA, s.imageData)
                .putFloat(KEY_IMAGE_ASPECT, s.imageAspect)
                .putString(KEY_PRESET, s.preset)
                .putFloat(KEY_PARTICLE_SIZE, s.particleSize)
                .putFloat(KEY_BRIGHTNESS, s.brightness)
                .putFloat(KEY_SPIN_SPEED, s.spinSpeed)
                .putInt(KEY_LYRIC_OFFSET, s.lyricOffsetMs)
                .apply()
        }
    }
}
