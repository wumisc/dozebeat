package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 歌词源：
 *  1. 优先读 App 侧通知使用权服务（LyricAccessService）广播过来的当前句（可联网补全歌词）；
 *  2. 其次在宿主进程内直接读系统媒体会话 MediaMetadata：扫描所有字符串字段 + extras，
 *     兼容 LyricInfo / LRC 文本 / 小米 1000 / 各类 JSON 包装。
 */
class LyricSource(private val context: Context) {

    data class Snapshot(
        val current: String,
        val next: String,
        val title: String,
    )

    data class Line(val atMs: Long, val text: String)

    /** 歌词同步偏移（毫秒）：正值让歌词提前显示 */
    @Volatile var positionOffsetMs: Long = 0L

    private var lines: List<Line> = emptyList()
    private var trackKey = ""
    private var pushedDecodedTs = -1L
    private var pushedDecodedRaw: String? = null
    private var lastPollAt = 0L
    private var cached: Snapshot? = null

    @Volatile var lastDiag: String = ""
        private set

    /** 宿主进程心跳节流：每秒最多读一次 */
    fun snapshot(): Snapshot? {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPollAt < 180L) return cached
        lastPollAt = now
        cached = runCatching { read() }.getOrNull()
        return cached
    }

    /** App 的通知使用权服务拿到 MediaController 后调用 */
    fun snapshotFrom(controller: MediaController): Snapshot? {
        return runCatching { readController(controller) }.getOrNull()
    }

    /** 用外部拿到的整段歌词（例如 App 联网匹配结果）+ 当前播放进度定位当前句 */
    fun snapshotFromRaw(raw: String, title: String, posMs: Long): Snapshot? {
        val parsed = ensureLines(title + "|" + raw.length, raw)
        if (parsed.isEmpty()) return null
        return locate(parsed, posMs, title)
    }

    fun positionOf(c: MediaController): Long = positionMs(c)

    /** 读取媒体会话里的原始歌词文本（LRC/JSON），供 App 侧把整段歌词推给宿主本地推进 */
    fun rawOf(c: MediaController): String? = runCatching {
        val meta = c.metadata ?: return@runCatching null
        lyricOf(meta)
    }.getOrNull()

    private fun read(): Snapshot? {
        readPushed()?.let { return it }
        // App 的通知使用权服务在持续心跳（即使当前没歌也是空句）时，直接信任它的结果，避免宿主每 250ms 再 binder 查一遍媒体会话
        if (pushedFresh()) return null
        val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        if (mgr == null) {
            lastDiag = "no MediaSessionManager"
            return null
        }
        val sessions = runCatching { mgr.getActiveSessions(null) }.getOrElse {
            lastDiag = "getActiveSessions:" + it.javaClass.simpleName + ":" + it.message
            return null
        }
        if (sessions.isEmpty()) {
            lastDiag = "sessions=0"
            return null
        }
        val playing = sessions.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val controller = playing.firstOrNull() ?: run {
            lastDiag = "sessions=" + sessions.size + " playing=0"
            return null
        }
        return readController(controller)
    }

    private fun pushedProp(): String? = runCatching {
        System.getProperty("dozebeat.cfg." + Process.myPid() + ".pushLyric")
    }.getOrNull()

    private fun pushedFresh(): Boolean {
        val prop = pushedProp() ?: return false
        val ts = prop.substringBefore('\u0001').toLongOrNull() ?: return false
        val age = SystemClock.elapsedRealtime() - ts
        return age in 0..5000L
    }

    /**
     * 读取 App 服务推送的歌词（同进程内跨 classloader 共享）。
     * 新格式带整段 LRC + 推送时的播放位置：App 在息屏后被系统冻结也不影响，
     * 宿主进程按本地时钟继续推进当前句/下一句，不会播两句就断掉。
     * 旧格式只有当前句/下一句，作为兼容保留。
     */
    private fun readPushed(): Snapshot? {
        val prop = pushedProp() ?: return null
        val parts = prop.split('\u0001')
        if (parts.size < 4) return null
        val ts = parts[0].toLongOrNull() ?: return null
        val now = SystemClock.elapsedRealtime()
        val age = now - ts
        if (age < 0) return null
        val cur = parts[1]
        val next = parts[2]
        val title = parts[3]
        if (parts.size >= 6 && parts[4].isNotBlank()) {
            val maxAge = 15 * 60_000L
            if (age > maxAge) return null
            val raw = if (pushedDecodedTs == ts && pushedDecodedRaw != null) {
                pushedDecodedRaw
            } else {
                runCatching {
                    String(Base64.decode(parts[4], Base64.NO_WRAP), Charsets.UTF_8)
                }.getOrNull()?.also {
                    pushedDecodedTs = ts
                    pushedDecodedRaw = it
                }
            }
            val pos0 = parts[5].toLongOrNull() ?: 0L
            if (!raw.isNullOrBlank()) {
                val parsed = ensureLines("pushed|" + title + "|" + raw.length, raw)
                if (parsed.isNotEmpty()) {
                    val posNow = pos0 + age
                    locate(parsed, posNow, title)?.let {
                        lastDiag = "pushed_raw title=" + title + " pos=" + posNow
                        return it
                    }
                }
            }
        }
        if (age > 5000L) return null
        if (cur.isBlank()) {
            lastDiag = "pushed_empty title=" + title
            return null
        }
        lastDiag = "pushed title=" + title + " cur=" + cur
        return Snapshot(cur, next, title)
    }

    private fun readController(controller: MediaController): Snapshot? {
        val st = controller.playbackState
        if (st != null && st.state != PlaybackState.STATE_PLAYING) return null
        val meta = controller.metadata
        if (meta == null) {
            lastDiag = "no metadata"
            return null
        }
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val raw = lyricOf(meta)
        if (raw.isNullOrBlank()) {
            val keys = runCatching { meta.keySet().joinToString(",") }.getOrNull() ?: ""
            lastDiag = "no lyric title=" + title + " keys=" + keys.take(160)
            return null
        }
        val parsed = ensureLines(title + "|" + raw.length, raw)
        if (parsed.isEmpty()) {
            lastDiag = "parse_empty title=" + title + " rawLen=" + raw.length
            return null
        }
        val snap = locate(parsed, positionMs(controller), title)
        lastDiag = "ok title=" + title + " lines=" + parsed.size + " cur=" + (snap?.current ?: "")
        return snap
    }

    private fun ensureLines(key: String, raw: String): List<Line> {
        if (key != trackKey) {
            trackKey = key
            lines = parse(raw)
        }
        return lines
    }

    private fun locate(lines: List<Line>, posMs: Long, title: String): Snapshot? {
        if (lines.isEmpty()) return null
        var idx = 0
        for (i in lines.indices) {
            if (lines[i].atMs <= posMs) idx = i else break
        }
        val cur = lines[idx].text.trim()
        val next = lines.getOrNull(idx + 1)?.text?.trim() ?: ""
        if (cur.isBlank()) return null
        return Snapshot(cur, next, title)
    }

    private fun lyricOf(meta: MediaMetadata): String? {
        val preferred = listOf(
            "lyricInfo", "lyric", "android.media.metadata.LYRIC", "1000",
            "lrc", "lyrics", "lyricText", "songLyric",
        )
        for (key in preferred) {
            val v = runCatching { meta.getString(key) }.getOrNull()
            if (looksLikeLyric(v)) return v
        }
        val keys = runCatching { meta.keySet() }.getOrNull().orEmpty()
        for (key in keys) {
            if (key in preferred) continue
            val v = runCatching { meta.getString(key) }.getOrNull()
            if (looksLikeLyric(v)) return v
        }
        val extras: Bundle? = try { meta.description?.extras } catch (_: Throwable) { null }
        findLyricInBundle(extras, 0)?.let { return it }
        return null
    }

    private fun looksLikeLyric(s: String?): Boolean {
        if (s.isNullOrBlank()) return false
        val t = s.trim()
        if (t.length < 8) return false
        if (t.startsWith("{")) {
            return t.contains("\"lyric") || t.contains("\"lrc") || t.contains("\"lines\"") || t.contains("\"text\"")
        }
        if (t.startsWith("[")) {
            if (Regex("""\[\d{1,2}:\d{1,2}""").containsMatchIn(t)) return true
        }
        return false
    }

    private fun findLyricInBundle(b: Bundle?, depth: Int): String? {
        if (b == null || depth > 3) return null
        for (key in runCatching { b.keySet() }.getOrNull().orEmpty()) {
            val v = runCatching { b.get(key) }.getOrNull() ?: continue
            when (v) {
                is String -> if (looksLikeLyric(v)) return v
                is CharSequence -> if (looksLikeLyric(v.toString())) return v.toString()
                is Bundle -> findLyricInBundle(v, depth + 1)?.let { return it }
                is Array<*> -> v.firstOrNull { it is String && looksLikeLyric(it) }?.let { return it.toString() }
                is ArrayList<*> -> v.firstOrNull { it is String && looksLikeLyric(it) }?.let { return it.toString() }
            }
        }
        return null
    }

    private fun positionMs(c: MediaController): Long {
        val st = c.playbackState ?: return positionOffsetMs.coerceAtLeast(0L)
        val base = st.position
        if (st.state != PlaybackState.STATE_PLAYING) return (base + positionOffsetMs).coerceAtLeast(0L)
        // 部分播放器不写 lastPositionUpdateTime（为 0），此时不能拿开机时长当播放时长，否则歌词直接跳到结尾
        val last = st.lastPositionUpdateTime
        val elapsed = if (last > 0L) SystemClock.elapsedRealtime() - last else 0L
        val extra = if (elapsed in 0L..120_000L) {
            (elapsed * (st.playbackSpeed.takeIf { it > 0f } ?: 1f)).toLong()
        } else 0L
        return (base + extra + positionOffsetMs).coerceAtLeast(0L)
    }

    /** 兼容 LRC、{lines:[{time,text}]} JSON、嵌套 JSON、{"lrc":"..."} 包装 */
    private fun parse(raw: String): List<Line> {
        val trimmed = raw.trim().removePrefix("\uFEFF")
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val fromJson = runCatching { parseJsonValue(JSONTokener(trimmed).nextValue(), 0) }.getOrNull()
            if (!fromJson.isNullOrEmpty()) return fromJson
        }
        return parseLrc(raw)
    }

    private fun parseJsonValue(v: Any?, depth: Int): List<Line>? {
        if (v == null || depth > 6) return null
        when (v) {
            is String -> return parseLrc(v).takeIf { it.isNotEmpty() }
            is JSONObject -> {
                // 优先解析结构化 lines 数组
                val arr = v.optJSONArray("lines")
                if (arr != null) {
                    val out = ArrayList<Line>(arr.length())
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        var t = o.optLong("time", o.optLong("startTime", o.optLong("start", -1L)))
                        if (t in 0..7200) t *= 1000L // 秒 → 毫秒
                        val text = o.optString("text", o.optString("content", o.optString("line", "")))
                        if (t >= 0 && text.isNotBlank()) out.add(Line(t, text))
                    }
                    if (out.isNotEmpty()) {
                        out.sortBy { it.atMs }
                        return out
                    }
                }
                for (key in listOf("lrc", "lyric", "lyricInfo", "text", "rawLyric")) {
                    parseJsonValue(v.opt(key), depth + 1)?.let { if (it.isNotEmpty()) return it }
                }
                val it = v.keys()
                while (it.hasNext()) {
                    val key = it.next()
                    parseJsonValue(v.opt(key), depth + 1)?.let { if (it.isNotEmpty()) return it }
                }
            }
            is JSONArray -> {
                for (i in 0 until v.length()) {
                    parseJsonValue(v.opt(i), depth + 1)?.let { if (it.isNotEmpty()) return it }
                }
            }
        }
        return null
    }

    private fun parseLrc(lrc: String): List<Line> {
        val out = ArrayList<Line>(256)
        val re = Regex("""\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
        var offset = 0L
        Regex("""\[offset:\s*([+-]?\d+)]""").find(lrc)?.let {
            offset = it.groupValues[1].toLongOrNull() ?: 0L
        }
        lrc.lineSequence().forEach { line ->
            val times = re.findAll(line).toList()
            if (times.isEmpty()) return@forEach
            val text = line.substring(times.last().range.last + 1).trim()
            if (text.isEmpty()) return@forEach
            times.forEach { m ->
                val mm = m.groupValues[1].toLongOrNull() ?: 0
                val ss = m.groupValues[2].toLongOrNull() ?: 0
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> fracRaw.toLong() * 100L
                    2 -> fracRaw.toLong() * 10L
                    else -> fracRaw.take(3).toLong()
                }
                out.add(Line((mm * 60_000 + ss * 1000 + ms - offset).coerceAtLeast(0L), text))
            }
        }
        out.sortBy { it.atMs }
        // 过滤纯制作信息行（作词/作曲/编曲等），歌词太少时不过滤以免只剩空白
        val credit = Regex(
            """^\s*(作词|作曲|编曲|制作人|制作|混音|母带|录音|和声|监制|出品|词|曲|编|演唱|原唱|OP|SP)\s*[:：]""",
            RegexOption.IGNORE_CASE,
        )
        val filtered = out.filter { !credit.containsMatchIn(it.text) }
        val base = if (filtered.size >= 3) filtered else out
        // 同时间戳（原文 + 翻译）合并成同一句，两行排版同时显示，不再只留一条
        val merged = ArrayList<Line>(base.size)
        for (l in base) {
            val last = merged.lastOrNull()
            if (last != null && last.atMs == l.atMs) {
                if (l.text != last.text && !last.text.contains(l.text)) {
                    merged[merged.size - 1] = Line(last.atMs, last.text + "  " + l.text)
                }
            } else {
                merged.add(l)
            }
        }
        return merged
    }
}
