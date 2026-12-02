package io.github.wumisc.dozebeat.core

/**
 * ROM 识别（纯逻辑，可 JVM 单测）。
 *
 * 输入只取系统属性与 Build 字段字符串，不触碰 Android API；
 * 判定顺序与 RGBBeat RomCompat 保持一致：荣耀必须先于华为判定，
 * 小米系 HyperOS / MIUI 归入同一套适配。
 */
enum class RomId(val id: String, val displayName: String) {
    HYPEROS("hyperos", "HyperOS / MIUI（小米系）"),
    COLOROS("coloros", "ColorOS / realme UI（OPPO 系）"),
    ORIGINOS("originos", "OriginOS（vivo 系）"),
    MAGICOS("magicos", "MagicOS（荣耀）"),
    HARMONY("harmony", "HarmonyOS / EMUI（华为）"),
    ONEUI("oneui", "One UI（三星）"),
    FLYME("flyme", "Flyme（魅族）"),
    AOSP("aosp", "类原生 AOSP");

    companion object {
        fun fromId(id: String): RomId = entries.firstOrNull { it.id == id } ?: AOSP

        /**
         * @param props 系统属性快照（key -> value，缺失的 key 不必传）
         * @param manufacturer Build.MANUFACTURER
         * @param brand Build.BRAND
         */
        fun detect(props: Map<String, String>, manufacturer: String, brand: String): RomId {
            val mf = manufacturer.lowercase()
            val br = brand.lowercase()
            fun prop(key: String): Boolean = !props[key].isNullOrBlank()

            if (mf.contains("samsung") || br.contains("samsung") || prop("ro.build.version.oneui")) {
                return ONEUI
            }
            if (prop("ro.mi.os.version.name") || prop("ro.miui.ui.version.name")
                || mf.contains("xiaomi") || br.contains("xiaomi")
                || br.contains("redmi") || br.contains("poco")
            ) {
                return HYPEROS
            }
            if (prop("ro.build.version.oplusrom") || prop("ro.build.version.opporom")
                || prop("ro.coloros.version")
                || mf.contains("oppo") || br.contains("oppo")
                || br.contains("realme") || br.contains("oneplus")
            ) {
                return COLOROS
            }
            if (prop("ro.vivo.os.version") || prop("ro.vivo.product.overseas")
                || mf.contains("vivo") || br.contains("vivo") || br.contains("iqoo")
            ) {
                return ORIGINOS
            }
            // 荣耀必须先于华为：荣耀机器也带 emui 系属性
            if (prop("ro.build.version.magic") || mf.contains("honor") || br.contains("honor")) {
                return MAGICOS
            }
            if (prop("ro.build.version.emui") || prop("hw_sc.build.platform.version")
                || mf.contains("huawei") || br.contains("huawei")
            ) {
                return HARMONY
            }
            if (prop("ro.meizu.product.model") || mf.contains("meizu") || br.contains("meizu")) {
                return FLYME
            }
            return AOSP
        }
    }
}