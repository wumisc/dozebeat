package io.github.wumisc.dozebeat.rootbridge

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * root 桥（M0 只读探针）。
 *
 * 原则与计划一致：root 只做增强，不是绘制前提；
 * M0 仅执行只读命令（id / dumpsys / settings get），不写任何系统状态，
 * 不重启任何服务。所有调用带超时与兜底，绝不抛异常到调用方。
 */
object RootBridge {

    data class Result(val ok: Boolean, val output: String)

    private val suCandidates = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su",
        "/su/bin/su", "/debug_ramdisk/su", "/data/adb/ksu/bin/su",
    )

    /** 返回可用的 su 路径；无 root 返回 null */
    fun suPath(): String? = suCandidates.firstOrNull { File(it).exists() }

    fun available(): Boolean = suPath() != null && run("id").ok

    /** 执行只读 shell 命令（经 su）。失败/超时返回 ok=false，不抛异常。 */
    fun run(command: String, timeoutMs: Long = 4000): Result {
        val su = suPath() ?: return Result(false, "no su")
        var process: Process? = null
        return try {
            process = ProcessBuilder(su, "-c", command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return Result(false, "timeout")
            }
            val out = process.inputStream.bufferedReader().readText()
            Result(process.exitValue() == 0, out.take(64 * 1024))
        } catch (t: Throwable) {
            Result(false, t.toString())
        } finally {
            try { process?.destroyForcibly() } catch (_: Throwable) { }
        }
    }
}