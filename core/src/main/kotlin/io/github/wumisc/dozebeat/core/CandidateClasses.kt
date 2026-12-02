package io.github.wumisc.dozebeat.core

/**
 * AOD 注入候选类目录（M0 探针用）。
 *
 * 全部是"候选"：hook 侧用 findClassIfExists 逐个探测，命中才 hook，
 * 命中结果写回 probe.json，M1 据此固化 HyperOS 适配器。
 * 绝不写死唯一类名——这是 RGBBeat 全 ROM 适配验证过的原则。
 */
object CandidateClasses {

    /** AOSP 基线：DozeService 继承 DreamService，是类原生与多数 ROM 的兜底注入点 */
    val aosp: List<String> = listOf(
        "com.android.systemui.doze.DozeService",
        "com.android.systemui.doze.DozeUi",
        "com.android.systemui.doze.DozeHost",
        "com.android.systemui.doze.DozeTriggers",
        "com.android.systemui.doze.DozeScreenBrightness",
        "com.android.systemui.doze.DozeMachine",
    )

    val hyperos: List<String> = listOf(
        // SystemUI 内的 doze 扩展（候选，真机为准）
        "com.android.systemui.doze.MiuiDozeService",
        "com.android.systemui.doze.DozeServiceMiui",
        "miui.systemui.doze.DozeService",
        // 万象息屏独立应用（com.miui.aod）内的候选
        "com.miui.aod.AodService",
        "com.miui.aod.service.AodService",
        "com.miui.aod.AodApplication",
        "com.miui.aod.ui.AodActivity",
        "miui.aod.AodManager",
    )

    val coloros: List<String> = listOf(
        "com.oplus.systemui.aod.AodService",
        "com.oplus.systemui.doze.OplusDozeService",
        "com.oplus.aod.AodService",
    )

    val magicos: List<String> = listOf(
        "com.hihonor.systemui.aod.AodService",
        "com.android.systemui.doze.HwDozeService",
    )

    val originos: List<String> = listOf(
        "com.vivo.systemui.aod.AodService",
        "com.android.systemui.doze.VivoDozeService",
    )

    val oneui: List<String> = listOf(
        "com.samsung.android.app.aodservice.AODService",
        "com.samsung.android.app.aodservice.common.AODManager",
    )

    fun forRom(rom: RomId): List<String> = when (rom) {
        RomId.HYPEROS -> hyperos + aosp
        RomId.COLOROS -> coloros + aosp
        RomId.MAGICOS, RomId.HARMONY -> magicos + aosp
        RomId.ORIGINOS -> originos + aosp
        RomId.ONEUI -> oneui + aosp
        else -> aosp
    }

    /** 窗口/View 归属判定关键词：命中才认为是 AOD 相关窗口（小写比较） */
    val windowKeywords: List<String> = listOf(
        "doze", "aod", "alwayson", "always_on", "dream", "panoramic",
    )
}