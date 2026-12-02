package io.github.wumisc.dozebeat.probe

import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import io.github.wumisc.dozebeat.core.AodKeyCatalog
import io.github.wumisc.dozebeat.core.ProbeReport
import io.github.wumisc.dozebeat.core.RomId
import io.github.wumisc.dozebeat.core.SettingsNamespace
import io.github.wumisc.dozebeat.rootbridge.RootBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * App 侧探针：采集 ROM / AOD 设置键 / 宿主包 / root 视图，
 * 合并 hook 侧事件，产出 probe.json。
 *
 * 全程只读：settings 只 get 不 put，root 只 dumpsys 不改状态。
 */
object ProbeRunner {

    const val PROBE_FILE = "probe.json"

    data class Outcome(val report: ProbeReport, val file: File, val downloadCopy: String?)

    suspend fun run(context: Context, appVersion: String): Outcome = withContext(Dispatchers.IO) {
        val props = readSystemProperties(AodKeyCatalog.romProps)
        val rom = RomId.detect(props, Build.MANUFACTURER ?: "", Build.BRAND ?: "")

        val report = ProbeReport(
            generatedAt = System.currentTimeMillis(),
            appVersion = appVersion,
            device = ProbeReport.DeviceInfo(
                manufacturer = Build.MANUFACTURER ?: "",
                brand = Build.BRAND ?: "",
                model = Build.MODEL ?: "",
                device = Build.DEVICE ?: "",
                androidRelease = Build.VERSION.RELEASE ?: "",
                sdkInt = Build.VERSION.SDK_INT,
                buildDisplay = Build.DISPLAY ?: "",
                fingerprint = Build.FINGERPRINT ?: "",
            ),
            rom = ProbeReport.RomInfo(rom.id, rom.displayName, props),
            settingsHits = scanSettings(context, rom),
            hostPackages = scanHostPackages(context),
            root = scanRoot(),
            hookEvents = readHookEvents(context),
        )

        val file = File(context.filesDir, PROBE_FILE)
        file.writeText(report.toJson())
        val downloadCopy = copyToDownload(context, file)
        Outcome(report, file, downloadCopy)
    }

    // ---------------- 系统属性 ----------------

    private fun readSystemProperties(keys: List<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        try {
            val get = Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java)
            for (key in keys) {
                val v = get.invoke(null, key) as? String
                if (!v.isNullOrEmpty()) out[key] = v
            }
        } catch (_: Throwable) {
        }
        return out
    }

    // ---------------- AOD 设置键扫描（只读） ----------------

    private fun scanSettings(context: Context, rom: RomId): List<ProbeReport.SettingHit> {
        val resolver = context.contentResolver
        val hits = mutableListOf<ProbeReport.SettingHit>()
        for (c in AodKeyCatalog.forRom(rom)) {
            val value = try {
                when (c.namespace) {
                    SettingsNamespace.SECURE -> Settings.Secure.getString(resolver, c.key)
                    SettingsNamespace.SYSTEM -> Settings.System.getString(resolver, c.key)
                    SettingsNamespace.GLOBAL -> Settings.Global.getString(resolver, c.key)
                }
            } catch (_: Throwable) {
                null
            }
            if (value != null) {
                hits += ProbeReport.SettingHit(c.namespace.wireName, c.key, value, c.note)
            }
        }
        return hits
    }

    // ---------------- AOD 宿主包 ----------------

    private fun scanHostPackages(context: Context): List<ProbeReport.HostPackage> =
        AodKeyCatalog.hostPackageCandidates.map { pkg ->
            try {
                val info = context.packageManager.getPackageInfo(pkg, 0)
                ProbeReport.HostPackage(
                    packageName = pkg,
                    installed = true,
                    versionName = info.versionName,
                    enabled = info.applicationInfo?.enabled ?: true,
                )
            } catch (_: PackageManager.NameNotFoundException) {
                ProbeReport.HostPackage(pkg, installed = false, versionName = null, enabled = false)
            } catch (_: Throwable) {
                ProbeReport.HostPackage(pkg, installed = false, versionName = null, enabled = false)
            }
        }

    // ---------------- root 视图（可选增强） ----------------

    private fun scanRoot(): ProbeReport.RootInfo {
        val su = RootBridge.suPath()
        if (su == null || !RootBridge.available()) {
            return ProbeReport.RootInfo(false, null, emptyList(), emptyList())
        }
        val windowLines = RootBridge.run("dumpsys window windows")
        val powerLines = RootBridge.run("dumpsys power")
        return ProbeReport.RootInfo(
            available = true,
            suPath = su,
            windowDumpLines = filterLines(windowLines.output, WINDOW_KEYWORDS, 60),
            powerDumpLines = filterLines(powerLines.output, POWER_KEYWORDS, 30),
        )
    }

    private val WINDOW_KEYWORDS = listOf("doze", "aod", "dream", "alwayson", "miui.aod")
    private val POWER_KEYWORDS = listOf("doze", "wakefulness", "mScreenOff", "dream")

    private fun filterLines(text: String, keywords: List<String>, cap: Int): List<String> =
        text.lineSequence()
            .filter { line -> keywords.any { line.contains(it, ignoreCase = true) } }
            .map { it.trim().take(300) }
            .take(cap)
            .toList()

    // ---------------- hook 事件合并 ----------------

    fun readHookEvents(context: Context, cap: Int = 200): List<ProbeReport.HookEvent> {
        val out = mutableListOf<ProbeReport.HookEvent>()
        for (name in listOf(HookEventReceiver.EVENTS_FILE + ".1", HookEventReceiver.EVENTS_FILE)) {
            val file = File(context.filesDir, name)
            if (!file.exists()) continue
            try {
                file.forEachLine { line ->
                    try {
                        val o = JSONObject(line)
                        out += ProbeReport.HookEvent(
                            ts = o.optLong("ts"),
                            process = o.optString("process"),
                            event = o.optString("event"),
                            detail = o.optString("detail"),
                        )
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return out.takeLast(cap)
    }

    // ---------------- Download 副本（便于文件管理器直接取走） ----------------

    private fun copyToDownload(context: Context, file: File): String? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "dozebeat_probe.json")
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return null
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            "Download/dozebeat_probe.json"
        } catch (_: Throwable) {
            null
        }
    }
}