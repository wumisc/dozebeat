package io.github.wumisc.dozebeat.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build

/**
 * 宿主注入回执登记表。
 *
 * 框架的 `runningTargets` 有时是空的（进程刚起、框架未登记），
 * 所以另开一条不依赖框架的旁路：模块在宿主进程里 `onPackageLoaded` 成功后直接发 HELLO，
 * App 侧登记 pkg / pid / uid / 时间。有回执 = 代码真的进去了，没回执 = 没进去。
 */
object HostRegistry {

    const val ACTION_HELLO = "io.github.wumisc.dozebeat.HELLO"
    private const val PREF = "host_hello"

    data class Entry(
        val pkg: String,
        val pid: Int,
        val uid: Int,
        val at: Long,
    ) {
        fun label(): String = "$pkg pid=$pid uid=$uid"
    }

    @Volatile private var initialized = false
    @Volatile private var entries: List<Entry> = emptyList()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        entries = load(context).filter { it.pkg.isNotBlank() }
        try {
            val filter = IntentFilter(ACTION_HELLO)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    val pkg = intent?.getStringExtra("pkg")?.ifBlank { null } ?: return
                    val entry = Entry(
                        pkg = pkg,
                        pid = intent.getIntExtra("pid", -1),
                        uid = intent.getIntExtra("uid", -1),
                        at = intent.getLongExtra("at", System.currentTimeMillis()),
                    )
                    entries = (entries.filterNot { it.pkg == pkg } + entry).takeLast(8)
                    save(c ?: context, entries)
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
        } catch (_: Throwable) {
        }
    }

    fun snapshot(): List<Entry> = entries

    fun labels(): List<String> = entries.map { it.label() }

    /** 收到宿主 pong 时刷新回执（避免旧 pid 一直留在日志里） */
    fun record(context: Context, pkg: String, pid: Int, uid: Int) {
        if (pkg.isBlank()) return
        val entry = Entry(pkg, pid, uid, System.currentTimeMillis())
        entries = (entries.filterNot { it.pkg == pkg } + entry).takeLast(8)
        save(context, entries)
    }

    fun clear(context: Context) {
        entries = emptyList()
        save(context, entries)
    }

    private fun load(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("list", null)
            ?: return emptyList()
        return raw.split('|').mapNotNull { item ->
            val parts = item.split(',')
            if (parts.size < 4) return@mapNotNull null
            Entry(parts[0], parts[1].toIntOrNull() ?: -1, parts[2].toIntOrNull() ?: -1,
                parts[3].toLongOrNull() ?: 0L)
        }
    }

    private fun save(context: Context, list: List<Entry>) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("list", list.joinToString("|") { "${it.pkg},${it.pid},${it.uid},${it.at}" })
            .apply()
    }
}
