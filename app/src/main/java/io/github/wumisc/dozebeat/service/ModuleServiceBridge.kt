package io.github.wumisc.dozebeat.service

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/**
 * 模块 App ↔ libxposed 框架的桥（API 102）。
 *
 * API102 起模块不再注入自身进程，所以"模块是否生效"只能问框架：
 *  - [connected]：XposedService 是否已绑定；
 *  - [scope]：框架里本模块的作用域；
 *  - [targets]：当前已注入、可热重载的进程。
 *
 * 热重载有两条路径：
 *  1. 模块 APK 更新 → module.prop 的 autoHotReload=true 由框架自动重载；
 *  2. App 内主动触发 → [hotReload]，通过 XposedService.hotReloadModule 给运行中的
 *     SystemUI / 万象息屏发 Bundle，钩子按同一 id 原子替换，不重启进程。
 */
object ModuleServiceBridge {

    private const val CONFIG_ACTION = "io.github.wumisc.dozebeat.CONFIG"
    private val HOSTS = setOf("com.android.systemui", "com.miui.aod")

    data class TargetInfo(
        val process: String,
        val state: String,
        val versionCode: Long,
    )

    data class Snapshot(
        val connected: Boolean,
        val framework: String,
        val scope: List<String>,
        val targets: List<TargetInfo>,
        val apiVersion: Int,
        val lastResult: String?,
    )

    @Volatile private var service: XposedService? = null
    @Volatile private var initialized = false
    @Volatile private var lastResult: String? = null

    private val main = Handler(Looper.getMainLooper())

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        try {
            XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(s: XposedService) {
                    service = s
                    lastResult = "框架已连接：" + s.frameworkName + " " + s.frameworkVersion
                }

                override fun onServiceDied(s: XposedService) {
                    if (service === s) service = null
                    lastResult = "框架连接已断开（LSPosed 被停止或重启）"
                }
            })
        } catch (t: Throwable) {
            lastResult = "连接框架失败：$t"
        }
    }

    fun snapshot(): Snapshot {
        val s = service
        if (s == null) {
            return Snapshot(false, "未连接", emptyList(), emptyList(), 0, lastResult)
        }
        return try {
            Snapshot(
                connected = true,
                framework = "${s.frameworkName} ${s.frameworkVersion}",
                scope = s.scope ?: emptyList(),
                apiVersion = s.apiVersion,
                targets = (s.runningTargets ?: emptyList()).map {
                    TargetInfo(it.processName ?: "?", it.state?.name ?: "?", it.loadedVersionCode)
                },
                lastResult = lastResult,
            )
        } catch (t: Throwable) {
            Snapshot(true, "读取失败：$t", emptyList(), emptyList(), 0, lastResult)
        }
    }

    /** 作用域里是否同时包含 SystemUI 与万象息屏（HyperOS 注入的两条腿） */
    /**
     * 让宿主进程重启一次，重新走 onPackageLoaded。
     *
     * 只在"框架已连接但 runningTargets / 注入回执都是 0"时才有意义：
     * LSPosed 对已运行的进程不会补注入，重启是最省事的一条路。
     * 需要 root，SystemUI 会自己拉回来（屏幕会闪一下，正常）。
     */
    /** 单独重启某个作用域宿主进程（SystemUI / 万象息屏） */
    fun restartHost(pkg: String, label: String): String {
        val su = io.github.wumisc.dozebeat.rootbridge.RootBridge.suPath()
            ?: return "没有 root，无法重启 $label；请手动重启手机"
        val dollar = "$"
        val cmd = "p=${dollar}(pidof $pkg); " +
            "if [ -n \"${dollar}p\" ]; then kill -9 ${dollar}p; echo killed; else echo not_running; fi"
        val r = io.github.wumisc.dozebeat.rootbridge.RootBridge.run(cmd, timeoutMs = 6000)
        lastResult = when {
            !r.ok -> "重启 $label 失败：${r.output.take(120)}"
            r.output.contains("not_running") -> "$label 当前未运行，无需重启；需要时会自动拉起"
            else -> "已重启 $label（$pkg）"
        }
        return lastResult!!
    }

    fun restartHosts(): String {
        val su = io.github.wumisc.dozebeat.rootbridge.RootBridge.suPath()
            ?: return "没有 root，无法自动重启宿主；请手动重启手机"
        val dollar = "$"
        val cmd = "for p in com.android.systemui com.miui.aod; do " +
            "pid=${dollar}(pidof ${dollar}p); if [ -n \"${dollar}pid\" ]; then kill -9 ${dollar}pid; fi; done; echo restarted"
        val r = io.github.wumisc.dozebeat.rootbridge.RootBridge.run(cmd, timeoutMs = 8000)
        lastResult = if (r.ok) "已重启宿主进程，等 20 秒看注入目标/回执" else "重启失败：${r.output.take(120)}"
        return lastResult!!
    }

    /** 急停：让宿主把已挂上的特效层全部摘掉（不重启 SystemUI） */
    fun hideAll(context: Context): String {
        var hit = 0
        for (pkg in HOSTS) {
            try {
                val i = android.content.Intent("io.github.wumisc.dozebeat.HIDE").setPackage(pkg)
                context.sendBroadcast(i)
                hit++
            } catch (_: Throwable) {
            }
        }
        lastResult = "已请求清除特效层（$hit 个宿主）"
        return lastResult!!
    }

    fun hostsCovered(): Boolean = snapshot().scope.containsAll(HOSTS)

    /**
     * 主动热重载：给运行中的 AOD 宿主发新配置 + 触发重载。
     *
     * 同时发一条配置广播，让已经挂上的测试层立刻按新颜色重绘；
     * 广播只是"立即生效"的快捷方式，真正的代码替换仍走 hotReloadModule。
     */
    /** 探测宿主进程里模块是否在线（宿主会回一条 pong 事件并刷新注入回执） */
    fun pingHosts(context: Context) {
        for (pkg in HOSTS) {
            try {
                val i = android.content.Intent("io.github.wumisc.dozebeat.PING").setPackage(pkg)
                context.sendBroadcast(i)
            } catch (_: Throwable) {
            }
        }
    }

    /** 只推送配置广播（不触发代码热重载），用于 App 内滑杆/开关实时同步到息屏层 */
    fun pushConfig(context: Context, extras: Bundle) {
        for (pkg in HOSTS) {
            try {
                val i = android.content.Intent(CONFIG_ACTION).setPackage(pkg)
                i.putExtras(extras)
                context.sendBroadcast(i)
            } catch (_: Throwable) {
            }
        }
    }

    /** 让下一次息屏重新播放一次满天星散开聚合动画 */
    fun resetIntro(context: Context) {
        for (pkg in HOSTS) {
            try {
                val i = android.content.Intent(CONFIG_ACTION).setPackage(pkg)
                i.putExtra("resetIntro", true)
                context.sendBroadcast(i)
            } catch (_: Throwable) {
            }
        }
    }

    fun hotReload(context: Context, extras: Bundle) {
        val s = service
        if (s == null) {
            lastResult = "未连接框架，无法热重载"
            return
        }
        // 1) 即时生效：广播给宿主进程里动态注册的 receiver
        for (pkg in HOSTS) {
            try {
                val i = android.content.Intent(CONFIG_ACTION).setPackage(pkg)
                i.putExtras(extras)
                context.sendBroadcast(i)
            } catch (_: Throwable) {
            }
        }

        // 2) 代码级重载：只对已注入且是本模块宿主的进程发起
        val targets = try {
            (s.runningTargets ?: emptyList()).filter { HOSTS.contains(it.processName) }
        } catch (t: Throwable) {
            lastResult = "读取运行目标失败：$t"
            return
        }
        if (targets.isEmpty()) {
            lastResult = "没有正在运行的宿主（先打开息屏显示，或确认作用域已勾选）"
            return
        }

        if (s.apiVersion < XposedService.API_102) {
            lastResult = "框架 API ${s.apiVersion} 不支持热重载（需要 102）"
            return
        }

        val results = StringBuilder()
        targets.forEach { target ->
            try {
                s.hotReloadModule(target, extras, object : XposedService.HotReloadCallback {
                    override fun onHotReloadResult(t: HookedTarget, r: HotReloadResult) {
                        main.post {
                            results.append(t.processName).append(" → ").append(r.status())
                                .append(r.message?.let { " ($it)" } ?: "").append('\n')
                            lastResult = results.toString().trimEnd()
                        }
                    }
                })
            } catch (t: Throwable) {
                results.append(target.processName).append(" → 发起失败：").append(t).append('\n')
                lastResult = results.toString().trimEnd()
            }
        }
    }
}