package io.github.wumisc.dozebeat.core

/**
 * probe.json 数据模型与序列化（纯 JVM，零依赖）。
 *
 * JSON 手写而不引库：探针模型字段固定、层级浅，
 * 引 kotlinx-serialization 会给 hook 侧（SystemUI 进程）带来额外 classpath 风险。
 */
data class ProbeReport(
    val generatedAt: Long,
    val appVersion: String,
    val device: DeviceInfo,
    val rom: RomInfo,
    val settingsHits: List<SettingHit>,
    val hostPackages: List<HostPackage>,
    val root: RootInfo,
    val hookEvents: List<HookEvent>,
    val selfCheck: SelfCheck,
) {
    data class DeviceInfo(
        val manufacturer: String,
        val brand: String,
        val model: String,
        val device: String,
        val androidRelease: String,
        val sdkInt: Int,
        val buildDisplay: String,
        val fingerprint: String,
    )

    data class RomInfo(
        val id: String,
        val displayName: String,
        val props: Map<String, String>,
    )

    data class SettingHit(
        val namespace: String,
        val key: String,
        val value: String,
        val note: String,
    )

    data class HostPackage(
        val packageName: String,
        val installed: Boolean,
        val versionName: String?,
        val enabled: Boolean,
    )

    data class RootInfo(
        val available: Boolean,
        val suPath: String?,
        val windowDumpLines: List<String>,
        val powerDumpLines: List<String>,
        /** root 扫描到的真实 AOD 设置键（各 namespace 过滤后） */
        val settingsScanLines: List<String> = emptyList(),
        /** 每条 root 命令的执行情况，便于判断是"没命中"还是"命令失败" */
        val diagnostics: List<String> = emptyList(),
        /** LSPosed / libxposed 自己的日志切片：模块有没有被加载、为什么被拒，都写在这里 */
        val hostLogLines: List<String> = emptyList(),
        /** 宿主进程是否在跑（pidof 结果），判断"没注入"还是"进程没起" */
        val hostPids: List<String> = emptyList(),
        /** 息屏期间抓的 SurfaceFlinger 图层/窗口快照：确认 AOD 到底由谁绘制 */
        val offScreenSnapshot: List<String> = emptyList(),
    )

    /** 模块自检：hookEvents 为 0 时先看这里 */
    data class SelfCheck(
        val lsposedActive: Boolean,
        val note: String,
        /** 框架支持的 libxposed API 版本（<102 则本模块不会被加载） */
        val apiVersion: Int = 0,
        /** 框架登记的可热重载目标（可能为空，需与 injected 对照看） */
        val targets: List<String> = emptyList(),
        /** 宿主进程回执：这些进程真的执行到了 onPackageLoaded */
        val injected: List<String> = emptyList(),
    )

    /** hook 侧（SystemUI / AOD 进程）广播回来的事件 */
    data class HookEvent(
        val ts: Long,
        val process: String,
        val event: String,
        val detail: String,
    )

    fun toJson(): String = JsonWriter.build {
        obj {
            num("generatedAt", generatedAt)
            str("appVersion", appVersion)
            field("device") {
                obj {
                    str("manufacturer", device.manufacturer)
                    str("brand", device.brand)
                    str("model", device.model)
                    str("device", device.device)
                    str("androidRelease", device.androidRelease)
                    num("sdkInt", device.sdkInt.toLong())
                    str("buildDisplay", device.buildDisplay)
                    str("fingerprint", device.fingerprint)
                }
            }
            field("rom") {
                obj {
                    str("id", rom.id)
                    str("displayName", rom.displayName)
                    field("props") {
                        obj { rom.props.forEach { (k, v) -> str(k, v) } }
                    }
                }
            }
            arr("settingsHits") {
                settingsHits.forEach { hit ->
                    obj {
                        str("namespace", hit.namespace)
                        str("key", hit.key)
                        str("value", hit.value)
                        str("note", hit.note)
                    }
                }
            }
            arr("hostPackages") {
                hostPackages.forEach { p ->
                    obj {
                        str("packageName", p.packageName)
                        bool("installed", p.installed)
                        if (p.versionName != null) str("versionName", p.versionName) else rawNull("versionName")
                        bool("enabled", p.enabled)
                    }
                }
            }
            field("root") {
                obj {
                    bool("available", root.available)
                    if (root.suPath != null) str("suPath", root.suPath) else rawNull("suPath")
                    strArr("windowDumpLines", root.windowDumpLines)
                    strArr("powerDumpLines", root.powerDumpLines)
                    strArr("settingsScanLines", root.settingsScanLines)
                    strArr("diagnostics", root.diagnostics)
                    strArr("hostLogLines", root.hostLogLines)
                    strArr("hostPids", root.hostPids)
                    strArr("offScreenSnapshot", root.offScreenSnapshot)
                }
            }
            field("selfCheck") {
                obj {
                    bool("lsposedActive", selfCheck.lsposedActive)
                    num("apiVersion", selfCheck.apiVersion.toLong())
                    str("note", selfCheck.note)
                    strArr("targets", selfCheck.targets)
                    strArr("injected", selfCheck.injected)
                }
            }
            arr("hookEvents") {
                hookEvents.forEach { e ->
                    obj {
                        num("ts", e.ts)
                        str("process", e.process)
                        str("event", e.event)
                        str("detail", e.detail)
                    }
                }
            }
        }
    }
}

/** 极简 JSON 写入器：只保证正确转义与合法结构，不做美化缩进以外的功能 */
internal class JsonWriter private constructor() {
    private val sb = StringBuilder(2048)
    private var depth = 0
    private var needComma = false

    companion object {
        fun build(block: JsonWriter.() -> Unit): String =
            JsonWriter().apply(block).sb.toString()

        fun escape(s: String): String {
            val out = StringBuilder(s.length + 8)
            for (c in s) {
                when {
                    c == '"' -> out.append("\\\"")
                    c == '\\' -> out.append("\\\\")
                    c == '\n' -> out.append("\\n")
                    c == '\r' -> out.append("\\r")
                    c == '\t' -> out.append("\\t")
                    c < ' ' -> out.append("\\u").append("%04x".format(c.code))
                    else -> out.append(c)
                }
            }
            return out.toString()
        }
    }

    private fun indent() {
        sb.append('\n')
        repeat(depth) { sb.append("  ") }
    }

    private fun beforeValue() {
        if (needComma) sb.append(',')
        indent()
        needComma = false
    }

    private fun key(name: String) {
        beforeValue()
        sb.append('"').append(escape(name)).append("\": ")
    }

    fun obj(block: JsonWriter.() -> Unit) {
        beforeValue()
        sb.append('{')
        depth++
        needComma = false
        block()
        depth--
        indent()
        sb.append('}')
        needComma = true
    }

    fun field(name: String, block: JsonWriter.() -> Unit) {
        key(name)
        needComma = false
        block()
    }

    fun arr(name: String, block: JsonWriter.() -> Unit) {
        key(name)
        sb.append('[')
        depth++
        needComma = false
        block()
        depth--
        indent()
        sb.append(']')
        needComma = true
    }

    fun str(name: String, value: String) {
        key(name)
        sb.append('"').append(escape(value)).append('"')
        needComma = true
    }

    fun num(name: String, value: Long) {
        key(name)
        sb.append(value)
        needComma = true
    }

    fun bool(name: String, value: Boolean) {
        key(name)
        sb.append(value)
        needComma = true
    }

    fun rawNull(name: String) {
        key(name)
        sb.append("null")
        needComma = true
    }

    fun strArr(name: String, values: List<String>) {
        key(name)
        sb.append('[')
        depth++
        needComma = false
        values.forEach { v ->
            beforeValue()
            sb.append('"').append(escape(v)).append('"')
            needComma = true
        }
        depth--
        indent()
        sb.append(']')
        needComma = true
    }
}