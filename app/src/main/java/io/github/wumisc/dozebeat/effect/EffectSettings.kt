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
    val text: String = "DozeBeat",
    val signature: String = "",
    val color: Int = 0xFF00E5FF.toInt(),
    val density: Int = 600,
    val enabled: Boolean = true,
    /** 每次息屏进入 AOD 都自动爆一次，便于验证，不用手动点 */
    val aodBurst: Boolean = false,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putString(KEY_MODE, mode)
        putString(KEY_TEXT, text)
        putString(KEY_SIGNATURE, signature)
        putInt(KEY_COLOR, color)
        putInt(KEY_DENSITY, density)
        putBoolean(KEY_ENABLED, enabled)
        putBoolean(KEY_AOD_BURST, aodBurst)
    }

    companion object {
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

        private const val PREF = "effect"

        fun load(context: Context): EffectSettings {
            val p = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            return EffectSettings(
                mode = p.getString(KEY_MODE, MODE_TEXT) ?: MODE_TEXT,
                text = p.getString(KEY_TEXT, "DozeBeat") ?: "DozeBeat",
                signature = p.getString(KEY_SIGNATURE, "") ?: "",
                color = p.getInt(KEY_COLOR, 0xFF00E5FF.toInt()),
                density = p.getInt(KEY_DENSITY, 600),
                enabled = p.getBoolean(KEY_ENABLED, true),
                aodBurst = p.getBoolean(KEY_AOD_BURST, false),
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
                .apply()
        }
    }
}
