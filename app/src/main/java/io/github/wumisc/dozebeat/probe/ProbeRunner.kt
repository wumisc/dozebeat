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
            selfCheck = io.github.wumisc.dozebeat.service.ModuleServiceBridge.snapshot().let { b ->
                ProbeReport.SelfCheck(
                    lsposedActive = b.connected,
                    apiVersion = b.apiVersion,
                    targets = b.targets.map { it.process },
                    injected = io.github.wumisc.dozebeat.service.HostRegistry.labels(),
                    note = if (b.connected) {
                        "框架 ${b.framework} API ${b.apiVersion}；作用域 ${b.scope.size} 个；" +
                            "运行目标 ${b.targets.size} 个；注入回执 ${io.github.wumisc.dozebeat.service.HostRegistry.snapshot().size} 个"
                    } else {
                        "未连接到 libxposed 框架：LSPosed 未运行 / 模块未启用，hookEvents 为 0 属正常"
                    },
                )
            },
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

        val diagnostics = mutableListOf<String>()
        fun probe(cmd: String, cap: Long = 12_000): String {
            val r = RootBridge.run(cmd, timeoutMs = cap)
            diagnostics += "$cmd → ok=${r.ok} len=${r.output.length}"
            return r.output
        }

        // 窗口：HyperOS 上 dumpsys window windows 可能被限制，再退一档查 displays / activity
        val windowText = probe("dumpsys window windows") +
            probe("dumpsys window displays") +
            probe("dumpsys activity activities | grep -i -E 'doze|aod|dream'")
        val powerText = probe("dumpsys power") +
            probe("dumpsys deviceidle")

        // 注入侧真相：logcat 里 LSPosed / libxposed 对 DozeBeat 的加载与拒绝原因
        val logText = probe("logcat -d -t 2000 -s LSPosed libxposed XposedBridge 2>/dev/null") +
            probe("logcat -d -t 2000 2>/dev/null | grep -i -E 'dozebeat|libxposed|lsposed'")

        // 宿主到底在不在跑
        val pidText = probe("pidof com.android.systemui") + probe("pidof com.miui.aod")

        // AOD 设置键自动发现：不猜键名，直接把真实的键列出来
        val settingsText = buildString {
            append(probe("settings list secure"))
            append(probe("settings list system"))
            append(probe("settings list global"))
        }

        return ProbeReport.RootInfo(
            available = true,
            suPath = su,
            windowDumpLines = filterLines(windowText, WINDOW_KEYWORDS, 60),
            powerDumpLines = filterLines(powerText, POWER_KEYWORDS, 30),
            settingsScanLines = filterLines(settingsText, SETTINGS_KEYWORDS, 80),
            diagnostics = diagnostics,
            hostLogLines = logText.lineSequence()
                .filter { it.contains("dozebeat", true) || it.contains("libxposed", true) || it.contains("lsposed", true) }
                .map { it.trim().take(300) }
                .toList()
                .takeLast(40),
            offScreenSnapshot = io.github.wumisc.dozebeat.rootbridge.RootBridge.readOffSnapshot(),
            hostPids = pidText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(4)
                .toList(),
        )
    }

    private val WINDOW_KEYWORDS = listOf("doze", "aod", "dream", "alwayson", "miui.aod")
    private val POWER_KEYWORDS = listOf("doze", "wakefulness", "mScreenOff", "dream")
    private val SETTINGS_KEYWORDS = listOf(
        "aod", "doze", "always_on", "alwayson", "keyguard_clock", "screensaver", "dream", "pulse",
    )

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