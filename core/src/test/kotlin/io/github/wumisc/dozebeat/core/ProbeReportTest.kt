package io.github.wumisc.dozebeat.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeReportTest {

    private fun sample() = ProbeReport(
        generatedAt = 1733100000000L,
        appVersion = "0.0.1-m0",
        device = ProbeReport.DeviceInfo(
            manufacturer = "Xiaomi", brand = "Redmi", model = "2311DRK48C",
            device = "vermeer", androidRelease = "16", sdkInt = 36,
            buildDisplay = "OS3.0.1", fingerprint = "Redmi/vermeer/vermeer:16/XXXX",
        ),
        rom = ProbeReport.RomInfo("hyperos", "HyperOS / MIUI（小米系）", mapOf("ro.mi.os.version.name" to "OS3.0")),
        settingsHits = listOf(ProbeReport.SettingHit("secure", "aod_mode", "1", "MIUI/HyperOS AOD 模式")),
        hostPackages = listOf(
            ProbeReport.HostPackage("com.miui.aod", true, "3.0.1", true),
            ProbeReport.HostPackage("com.oplus.aod", false, null, false),
        ),
        root = ProbeReport.RootInfo(true, "/system/bin/su", listOf("Window #3 DozeWindow"), emptyList()),
        hookEvents = listOf(ProbeReport.HookEvent(1733100000123L, "com.android.systemui", "attach", "root=DecorView")),
        selfCheck = ProbeReport.SelfCheck(true, "已加载"),
    )

    @Test
    fun jsonContainsAllSections() {
        val json = sample().toJson()
        listOf(
            "\"generatedAt\"", "\"device\"", "\"rom\"", "\"settingsHits\"",
            "\"hostPackages\"", "\"root\"", "\"hookEvents\"", "\"versionName\": null",
        ).forEach { assertTrue("missing $it", json.contains(it)) }
    }

    @Test
    fun escaping() {
        assertEquals("a\\\"b\\\\c\\nd\\u0001", JsonWriter.escape("a\"b\\c\nd\u0001"))
    }

    @Test
    fun arrayElementsSeparated() {
        val json = sample().toJson()
        // 两个 hostPackages 元素之间必须有逗号（回归：obj 元素漏逗号）
        assertTrue(json.contains("},\n"))
        assertFalse(json.contains("}{"))
    }

    @Test
    fun balancedBraces() {
        val json = sample().toJson()
        assertEquals(json.count { it == '{' }, json.count { it == '}' })
        assertEquals(json.count { it == '[' }, json.count { it == ']' })
    }

    @Test
    fun catalogForRomIncludesAospBaseline() {
        val keys = AodKeyCatalog.forRom(RomId.HYPEROS).map { it.key }
        assertTrue("aod_mode" in keys)
        assertTrue("doze_enabled" in keys)
        // 去重：同 namespace+key 不重复
        val pairs = AodKeyCatalog.forRom(RomId.MAGICOS).map { it.namespace to it.key }
        assertEquals(pairs.size, pairs.distinct().size)
    }

    @Test
    fun candidateClassesAlwaysIncludeAosp() {
        RomId.entries.forEach { rom ->
            assertTrue(
                "com.android.systemui.doze.DozeService" in CandidateClasses.forRom(rom),
            )
        }
    }
}