package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/**
 * 歌词源：从系统媒体会话里读歌词，不依赖任何第三方 App 的内部接口。
 *
 * 读取优先级（都读 MediaMetadata，越靠前越优先）：
 *  1. lyricInfo —— LyricInfo 写入的标准化字段（JSON 或 LRC 文本都兼容）；
 *  2. lyric —— MIUI / 部分播放器写入的 LRC；
 *  3. 数值键 1000 —— 小米历史字段（MediaMetadataRetriever.METADATA_KEY_LYRIC）。
 *
 * 拿到歌词后按 LRC 时间轴切片，用播放进度（position + 已流逝时间 × 速率）定位当前句，
 * 这样 AOD 里显示的永远是"正在唱的那一句"，而不是静态整段。
 */
class LyricSource(private val context: Context) {

    data class Snapshot(
        val current: String,
        val next: String,
        val title: String,
    )

    private data class Line(val atMs: Long, val text: String)

    private var lines: List<Line> = emptyList()
    private var trackKey = ""
    private var lastPollAt = 0L
    private var cached: Snapshot? = null

    /** 每秒最多查一次，避免在 onDraw 里反复 binder 调用 */
    fun snapshot(): Snapshot? {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPollAt < 1000L) return cached
        lastPollAt = now
        cached = runCatching { read() }.getOrNull()
        return cached
    }

    private fun read(): Snapshot? {
        val sessions = runCatching {
            (context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager)
                .getActiveSessions(null)
        }.getOrNull().orEmpty()
        if (sessions.isEmpty()) return null

        val controller = sessions.firstOrNull { c ->
            val st = c.playbackState
            st != null && st.state == PlaybackState.STATE_PLAYING
        } ?: return null

        val meta = controller.metadata ?: return null
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val raw = lyricOf(meta) ?: return null
        if (raw.isBlank()) return null

        val key = title + "|" + raw.length
        if (key != trackKey) {
            trackKey = key
            lines = parse(raw)
        }
        if (lines.isEmpty()) return null

        val posMs = positionMs(controller)
        var idx = 0
        for (i in lines.indices) {
            if (lines[i].atMs <= posMs) idx = i else break
        }
        val cur = lines[idx].text
        val next = lines.getOrNull(idx + 1)?.text ?: ""
        if (cur.isBlank()) return null
        return Snapshot(cur, next, title)
    }

    private fun lyricOf(meta: MediaMetadata): String? {
        for (key in listOf("lyricInfo", "lyric", "android.media.metadata.LYRIC")) {
            val v = runCatching { meta.getString(key) }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }
        // 小米历史字段：1000
        return runCatching { meta.getString("1000") }.getOrNull()
    }

    private fun positionMs(c: MediaController): Long {
        val st = c.playbackState ?: return 0L
        val base = st.position
        if (st.state != PlaybackState.STATE_PLAYING) return base
        val elapsed = SystemClock.elapsedRealtime() - st.lastPositionUpdateTime
        return base + (elapsed * (st.playbackSpeed.takeIf { it > 0f } ?: 1f)).toLong()
    }

    /** 兼容三种输入：标准 LRC、{lines:[{time,text}]} JSON、以及 {"lrc":"..."} 包装 */
    private fun parse(raw: String): List<Line> {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            parseJson(trimmed)?.let { if (it.isNotEmpty()) return it }
        }
        return parseLrc(raw)
    }

    private fun parseJson(json: String): List<Line>? = runCatching {
        val obj = JSONObject(json)
        for (key in listOf("lrc", "lyric", "text")) {
            val s = obj.optString(key, "")
            if (s.isNotBlank()) return parseLrc(s)
        }
        val arr = obj.optJSONArray("lines") ?: return null
        val out = ArrayList<Line>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optLong("time", o.optLong("startTime", -1L))
            val text = o.optString("text", o.optString("content", ""))
            if (text.isNotBlank()) out.add(Line(t, text))
        }
        out.sortedBy { it.atMs }
    }.getOrNull()

    private fun parseLrc(lrc: String): List<Line> {
        val out = ArrayList<Line>(256)
        val re = Regex("""\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        lrc.lineSequence().forEach { line ->
            val times = re.findAll(line).toList()
            if (times.isEmpty()) return@forEach
            val text = line.substring(times.last().range.last + 1).trim()
            if (text.isEmpty()) return@forEach
            times.forEach { m ->
                val mm = m.groupValues[1].toLongOrNull() ?: 0
                val ss = m.groupValues[2].toLongOrNull() ?: 0
                val fracRaw = m.groupValues[3]
                val ms = if (fracRaw.isEmpty()) 0L else {
                    val v = fracRaw.toLong()
                    if (fracRaw.length == 3) v else v * 10
                }
                out.add(Line(mm * 60_000 + ss * 1000 + ms, text))
            }
        }
        return out.sortedBy { it.atMs }
    }
}
