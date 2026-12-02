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

    const val OFF_SNAPSHOT = "/data/local/tmp/doze_off.txt"

    /**
     * 息屏采样：8 秒后在 root 侧抓 SurfaceFlinger 图层表与窗口信息，落盘。
     * 调用后立刻息屏，唤醒后用 [readOffSnapshot] 取回。
     *
     * SurfaceFlinger 的图层名会直接带包名/窗口名，是判断"AOD 由谁画"最硬的证据。
     */
    fun scheduleOffSnapshot(delaySec: Int = 8): Result {
        val cmd = "sh -c '(sleep $delaySec; " +
            "echo ==== SF ====; dumpsys SurfaceFlinger --list; " +
            "echo ==== WINDOWS ====; dumpsys window displays; " +
            "echo ==== ACTIVITY ====; dumpsys activity activities" +
            ") > $OFF_SNAPSHOT 2>&1 &'"
        return run(cmd, timeoutMs = 4000)
    }

    fun readOffSnapshot(): List<String> = try {
        val f = File(OFF_SNAPSHOT)
        if (!f.exists()) emptyList()
        else f.readLines()
            .filter { it.contains("aod", true) || it.contains("doze", true) ||
                it.contains("dream", true) || it.contains("keyguard", true) ||
                it.contains("SurfaceFlinger", true) || it.contains("==== ") }
            .map { it.trim().take(300) }
            .take(120)
    } catch (_: Throwable) {
        emptyList()
    }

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