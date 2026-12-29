package io.github.wumisc.dozebeat.probe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.wumisc.dozebeat.service.HostRegistry
import org.json.JSONObject
import java.io.File

/**
 * 接收 hook 侧（SystemUI / AOD 进程）广播回来的探针事件，
 * 追加写入 files/hook_events.jsonl，供 ProbeRunner 并入 probe.json。
 *
 * M0 调试通道：只落盘，不做任何业务动作；单文件超过 256KB 轮转一次。
 */
class HookEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        try {
            val event = intent.getStringExtra("event") ?: return
            val detail = intent.getStringExtra("detail") ?: ""
            val ts = intent.getLongExtra("ts", System.currentTimeMillis())
            // 同一事件被多条广播/多个接收器重复送达时只落一条，否则日志里一次息屏四条
            val key = event + "|" + detail
            if (key == lastKey && ts - lastTs < 300L) return
            lastKey = key
            lastTs = ts
            val obj = JSONObject()
                .put("ts", ts)
                .put("process", intent.getStringExtra("process") ?: "?")
                .put("event", event)
                .put("detail", detail)
            val file = File(context.filesDir, EVENTS_FILE)
            if (file.length() > MAX_BYTES) {
                val bak = File(context.filesDir, "$EVENTS_FILE.1")
                bak.delete()
                file.renameTo(bak)
            }
            file.appendText(obj.toString() + "\n")
            if (event == "pong") {
                val proc = intent.getStringExtra("process") ?: ""
                val pid = Regex("""pid=(\d+)""").find(detail)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
                val uid = Regex("""uid=(\d+)""").find(detail)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
                if (proc.isNotBlank()) HostRegistry.record(context, proc, pid, uid)
            }
        } catch (_: Throwable) {
            // 探针事件丢失不影响任何功能
        }
    }

    companion object {
        private var lastKey: String? = null
        private var lastTs = 0L
        const val EVENTS_FILE = "hook_events.jsonl"
        private const val MAX_BYTES = 256L * 1024
    }
}