package io.github.wumisc.dozebeat.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RomIdTest {

    @Test
    fun hyperosByProp() {
        assertEquals(
            RomId.HYPEROS,
            RomId.detect(mapOf("ro.mi.os.version.name" to "OS3.0"), "", ""),
        )
    }

    @Test
    fun miuiByBrand() {
        assertEquals(RomId.HYPEROS, RomId.detect(emptyMap(), "Xiaomi", "Redmi"))
        assertEquals(RomId.HYPEROS, RomId.detect(emptyMap(), "Xiaomi", "POCO"))
    }

    @Test
    fun honorBeforeHuawei() {
        // 荣耀机器也带 emui 属性，必须先判荣耀
        assertEquals(
            RomId.MAGICOS,
            RomId.detect(mapOf("ro.build.version.emui" to "EmotionUI_14"), "HONOR", "HONOR"),
        )
    }

    @Test
    fun samsungByOneuiProp() {
        assertEquals(RomId.ONEUI, RomId.detect(mapOf("ro.build.version.oneui" to "70000"), "", ""))
    }

    @Test
    fun oplusFamily() {
        assertEquals(RomId.COLOROS, RomId.detect(emptyMap(), "OPPO", "OnePlus"))
        assertEquals(RomId.COLOROS, RomId.detect(emptyMap(), "realme", "realme"))
    }

    @Test
    fun vivoFamily() {
        assertEquals(RomId.ORIGINOS, RomId.detect(emptyMap(), "vivo", "iQOO"))
    }

    @Test
    fun aospFallback() {
        assertEquals(RomId.AOSP, RomId.detect(emptyMap(), "Google", "google"))
        assertEquals(RomId.AOSP, RomId.detect(emptyMap(), "", ""))
    }

    @Test
    fun fromIdRoundTrip() {
        RomId.entries.forEach { assertEquals(it, RomId.fromId(it.id)) }
        assertEquals(RomId.AOSP, RomId.fromId("unknown"))
    }
}