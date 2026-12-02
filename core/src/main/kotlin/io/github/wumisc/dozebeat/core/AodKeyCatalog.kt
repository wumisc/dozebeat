package io.github.wumisc.dozebeat.core

/** 设置键命名空间 */
enum class SettingsNamespace(val wireName: String) {
    SECURE("secure"), SYSTEM("system"), GLOBAL("global")
}

data class AodKeyCandidate(
    val namespace: SettingsNamespace,
    val key: String,
    val roms: Set<RomId>,
    val note: String,
)

/**
 * 各 ROM 的 AOD 设置键候选目录。
 *
 * 注意：这里是 M0 探针要"逐个读取验证"的候选，不是已确认的键位表；
 * 真机 probe.json 里读到的非空值才是事实，验证后回填 compat.json。
 * 探针只读不写；写入键位属于 M1 的 rootbridge 增强能力。
 */
object AodKeyCatalog {

    val candidates: List<AodKeyCandidate> = listOf(
        // ---- 通用 / AOSP ----
        AodKeyCandidate(SettingsNamespace.SECURE, "doze_enabled", setOf(RomId.AOSP), "AOSP doze 总开关"),
        AodKeyCandidate(SettingsNamespace.SECURE, "doze_always_on", setOf(RomId.AOSP), "AOSP 常亮 doze"),
        AodKeyCandidate(SettingsNamespace.SECURE, "doze_pulse_on_pick_up", setOf(RomId.AOSP), "抬起脉冲"),
        AodKeyCandidate(SettingsNamespace.SECURE, "doze_pulse_on_long_press", setOf(RomId.AOSP), "长按脉冲"),
        AodKeyCandidate(SettingsNamespace.SECURE, "screensaver_enabled", setOf(RomId.AOSP), "Dream 屏保开关"),
        AodKeyCandidate(SettingsNamespace.SECURE, "screensaver_components", setOf(RomId.AOSP), "Dream 组件"),

        // ---- HyperOS / MIUI ----
        // ---- HyperOS 4 真机实测键位（REDMI K90 Ultra / OS4.0 / Android 17）----
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_mode_user_set", setOf(RomId.HYPEROS), "AOD 用户已设置开关"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_show_style", setOf(RomId.HYPEROS), "AOD 展示样式"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_style_state", setOf(RomId.HYPEROS), "AOD 样式状态"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_category_name", setOf(RomId.HYPEROS), "AOD 分类（如 Linkage）"),
        AodKeyCandidate(SettingsNamespace.SECURE, "full_screen_aod_notification", setOf(RomId.HYPEROS), "全屏 AOD 通知"),
        AodKeyCandidate(SettingsNamespace.SECURE, "gxzw_icon_aod_show_enable", setOf(RomId.HYPEROS), "屏下指纹图标 AOD 显示"),
        AodKeyCandidate(SettingsNamespace.SECURE, "selected_keyguard_clock_position", setOf(RomId.HYPEROS), "锁屏时钟位置"),

        AodKeyCandidate(SettingsNamespace.SECURE, "aod_mode", setOf(RomId.HYPEROS), "MIUI/HyperOS AOD 模式（旧版）"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_mode_time", setOf(RomId.HYPEROS), "AOD 定时模式"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_time_mode", setOf(RomId.HYPEROS), "AOD 时间模式变体"),
        AodKeyCandidate(SettingsNamespace.SECURE, "miui_aod_enable", setOf(RomId.HYPEROS), "MIUI AOD 开关变体"),
        AodKeyCandidate(SettingsNamespace.SYSTEM, "aod_enable", setOf(RomId.HYPEROS), "AOD 开关变体"),
        AodKeyCandidate(SettingsNamespace.SECURE, "keyguard_aod_enable", setOf(RomId.HYPEROS), "锁屏 AOD 变体"),

        // ---- ColorOS / OPlus ----
        AodKeyCandidate(SettingsNamespace.SECURE, "oplus_customize_aod_enable", setOf(RomId.COLOROS), "OPlus AOD 开关"),
        AodKeyCandidate(SettingsNamespace.SECURE, "settings_enable_aod", setOf(RomId.COLOROS), "ColorOS AOD 变体"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_state", setOf(RomId.COLOROS), "AOD 状态"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_switch_enable", setOf(RomId.COLOROS), "AOD 开关变体"),
        AodKeyCandidate(SettingsNamespace.SYSTEM, "oplus_aod_clock_mode", setOf(RomId.COLOROS), "AOD 时钟模式"),

        // ---- MagicOS / Honor ----
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_switch", setOf(RomId.MAGICOS, RomId.HARMONY), "荣耀/华为 AOD 开关"),
        AodKeyCandidate(SettingsNamespace.SECURE, "hw_aod_enable", setOf(RomId.MAGICOS, RomId.HARMONY), "AOD 变体"),
        AodKeyCandidate(SettingsNamespace.SYSTEM, "aod_enable", setOf(RomId.MAGICOS), "AOD 变体"),

        // ---- OriginOS / vivo ----
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_enable", setOf(RomId.ORIGINOS), "vivo AOD 开关"),
        AodKeyCandidate(SettingsNamespace.SECURE, "vivo_aod_state", setOf(RomId.ORIGINOS), "AOD 状态变体"),
        AodKeyCandidate(SettingsNamespace.SYSTEM, "screen_off_clock_state", setOf(RomId.ORIGINOS), "息屏时钟"),

        // ---- One UI ----
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_mode", setOf(RomId.ONEUI), "三星 AOD 模式"),
        AodKeyCandidate(SettingsNamespace.SYSTEM, "aod_display_mode", setOf(RomId.ONEUI), "AOD 显示模式"),
        AodKeyCandidate(SettingsNamespace.SECURE, "aod_tap_to_show_mode", setOf(RomId.ONEUI), "点击显示 10 秒"),
    )

    /** 探针读取范围：本 ROM 候选 + AOSP 通用候选（去重） */
    fun forRom(rom: RomId): List<AodKeyCandidate> =
        candidates.filter { rom in it.roms || RomId.AOSP in it.roms }.distinctBy { it.namespace to it.key }

    /** 独立 AOD 宿主应用候选（不在 SystemUI 里绘制 AOD 的 ROM） */
    val hostPackageCandidates: List<String> = listOf(
        "com.miui.aod",                       // HyperOS / MIUI 万象息屏
        "com.samsung.android.app.aodservice", // One UI AOD 服务
        "com.oplus.aod",                      // ColorOS（部分版本独立进程）
        "com.hihonor.aod",                    // MagicOS
        "com.vivo.aod",                       // OriginOS（候选，待真机确认）
        "com.android.systemui",               // 通用宿主
    )

    /** ROM 识别需要读取的系统属性 */
    val romProps: List<String> = listOf(
        "ro.mi.os.version.name", "ro.mi.os.version.code", "ro.miui.ui.version.name",
        "ro.build.version.oplusrom", "ro.build.version.opporom", "ro.coloros.version",
        "ro.vivo.os.version", "ro.vivo.product.overseas",
        "ro.build.version.magic", "ro.build.version.emui", "hw_sc.build.platform.version",
        "ro.build.version.oneui", "ro.meizu.product.model",
        "ro.build.version.incremental", "ro.product.marketname",
    )
}