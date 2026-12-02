package io.github.wumisc.dozebeat.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import io.github.wumisc.dozebeat.probe.ProbeRunner
import io.github.wumisc.dozebeat.rootbridge.RootBridge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一键日志：把"排查需要的那几块"拼成可直接粘贴的纯文本。
 *
 * 只拼事实，不做推断：框架状态、注入回执、hook/爆开事件、宿主进程。
 * 用户复制的就是排障现场，不用再教他去哪找日志。
 */
object LogCenter {

    /**
     * 升级后自动丢弃上一版本的事件日志。
     *
     * 旧版本的事件混在同一个文件里会污染排查（尤其"上一版没有 clock_drawn"这种），
     * 每次版本号变化清一次，保证日志只反映当前这版的真实行为。
     */
    fun purgeIfVersionChanged(context: Context) {
        runCatching {
            val ver = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
            val prefs = context.getSharedPreferences("log_meta", Context.MODE_PRIVATE)
            if (prefs.getString("version", null) == ver) return
            listOf(
                io.github.wumisc.dozebeat.probe.HookEventReceiver.EVENTS_FILE,
                io.github.wumisc.dozebeat.probe.HookEventReceiver.EVENTS_FILE + ".1",
            ).forEach { name ->
                runCatching { java.io.File(context.filesDir, name).delete() }
            }
            prefs.edit().putString("version", ver).apply()
        }
    }

    fun build(context: Context): String {
        val bridge = ModuleServiceBridge.snapshot()
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
        val sb = StringBuilder(4096)

        sb.appendLine("== DozeBeat 日志 ==")
        sb.appendLine("生成：${fmt.format(Date())}")
        sb.appendLine("版本：${runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"}")
        sb.appendLine("机型：${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("构建：${Build.DISPLAY}")

        sb.appendLine()
        sb.appendLine("-- 框架 --")
        sb.appendLine("连接：${bridge.connected}")
        sb.appendLine("框架：${bridge.framework} / API ${bridge.apiVersion}")
        sb.appendLine("作用域：${bridge.scope.joinToString(", ").ifEmpty { "空" }}")
        sb.appendLine("运行目标：${bridge.targets.joinToString { it.process }.ifEmpty { "空" }}")
        sb.appendLine("上次结果：${bridge.lastResult ?: "无"}")

        sb.appendLine()
        sb.appendLine("-- 注入回执 --")
        val hosts = HostRegistry.snapshot()
        if (hosts.isEmpty()) sb.appendLine("无")
        else hosts.forEach { sb.appendLine("${it.pkg} pid=${it.pid} uid=${it.uid} @${fmt.format(Date(it.at))}") }

        sb.appendLine()
        sb.appendLine("-- 宿主进程 --")
        listOf("com.android.systemui", "com.miui.aod").forEach { pkg ->
            val r = RootBridge.run("pidof $pkg")
            sb.appendLine("$pkg = ${r.output.trim().ifEmpty { if (r.ok) "未运行" else "查询失败" }}")
        }

        sb.appendLine()
        sb.appendLine("-- 事件（最近 80 条）--")
        val events = runCatching { ProbeRunner.readHookEvents(context, cap = 400) }.getOrDefault(emptyList())
        if (events.isEmpty()) sb.appendLine("无事件；若同时没有注入回执，说明模块没进宿主进程")
        else events.takeLast(80).forEach { e ->
            sb.appendLine("${fmt.format(Date(e.ts))} [${e.process}] ${e.event} ${e.detail.take(200)}")
        }

        return sb.toString()
    }

    fun copy(context: Context, text: String): Boolean = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("DozeBeat log", text))
        true
    }.getOrDefault(false)
}
