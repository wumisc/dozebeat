package io.github.wumisc.dozebeat.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.provider.Settings
import io.github.wumisc.dozebeat.effect.EffectSettings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.wumisc.dozebeat.effect.LyricSource
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 通知使用权服务：很多播放器不把歌词写进 MediaSession，或 SystemUI 进程无权读会话。
 * 用户授权后由 App 进程直接读取活动媒体会话；媒体会话里没歌词时按「歌名+歌手」在线匹配 LRC，
 * 再把当前句/下一句通过广播推给 SystemUI 里的 AOD 粒子层。
 */
class LyricAccessService : NotificationListenerService() {

    private val source by lazy { LyricSource(applicationContext) }
    private val executor = Executors.newSingleThreadScheduledExecutor()
    private val netExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var lastEmptySentAt = 0L
    @Volatile private var lastBroadcastAt = 0L
    @Volatile private var lastSentKey = ""
    private val lyricLock = Any()
    private var lyricCacheKey = ""
    private var lyricCacheRaw: String? = null
    private var netFetchKey = ""
    @Volatile private var netFetchPending = false

    override fun onCreate() {
        super.onCreate()
        executor.scheduleWithFixedDelay({ runCatching { pollOnce() } }, 0L, 250L, TimeUnit.MILLISECONDS)
    }

    override fun onDestroy() {
        executor.shutdownNow()
        netExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {}
    override fun onNotificationRemoved(sbn: StatusBarNotification?) {}

    private fun pollOnce() {
        source.positionOffsetMs = EffectSettings.load(applicationContext).lyricOffsetMs.toLong()
        val mgr = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        val comp = ComponentName(this, LyricAccessService::class.java)
        val sessions = runCatching { mgr?.getActiveSessions(comp) }.getOrNull().orEmpty()
        val c = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        if (c == null) {
            pushEmpty("")
            return
        }
        val meta = c.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
        val posNow = source.positionOf(c)
        var raw = source.rawOf(c)
        if (raw.isNullOrBlank() && title.isNotBlank()) {
            raw = fetchOnlineLyricCached(title, artist)
            if (raw == null) scheduleOnlineFetch(title, artist)
        }
        val snap = if (!raw.isNullOrBlank()) {
            source.snapshotFromRaw(raw, title, posNow)
        } else {
            source.snapshotFrom(c)
        }
        if (snap == null) {
            pushEmpty(title)
            return
        }
        push(snap.current, snap.next, snap.title.ifBlank { title }, raw, posNow)
    }

    private fun pushEmpty(title: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastEmptySentAt < 1500L && lastSentKey == "blank|" + title) return
        lastEmptySentAt = now
        lastSentKey = "blank|" + title
        lastBroadcastAt = now
        broadcast("", "", title, null, 0L)
    }

    private fun push(cur: String, next: String, title: String, raw: String?, posMs: Long) {
        val key = cur + "|" + next + "|" + title + "|" + (raw?.length ?: 0)
        val now = SystemClock.elapsedRealtime()
        // 同一句歌词不每 250ms 重复广播；每 900ms 发一次心跳，刷新播放位置让宿主继续本地推进
        if (key == lastSentKey && now - lastBroadcastAt < 900L) return
        lastSentKey = key
        lastBroadcastAt = now
        broadcast(cur, next, title, raw, posMs)
    }

    private fun broadcast(cur: String, next: String, title: String, raw: String?, posMs: Long) {
        val now = SystemClock.elapsedRealtime()
        for (pkg in listOf("com.android.systemui", "com.miui.aod")) {
            runCatching {
                val i = Intent(ACTION_LYRIC).setPackage(pkg)
                i.putExtra("cur", cur)
                i.putExtra("next", next)
                i.putExtra("title", title)
                i.putExtra("ts", now)
                if (!raw.isNullOrBlank()) {
                    i.putExtra("raw", raw)
                    i.putExtra("posMs", posMs)
                }
                sendBroadcast(i)
            }
        }
    }

    /** 联网匹配结果（只读缓存，不阻塞 250ms 轮询） */
    private fun fetchOnlineLyricCached(title: String, artist: String): String? {
        val key = title.trim().lowercase() + "|" + artist.trim().lowercase()
        synchronized(lyricLock) {
            if (key != lyricCacheKey) return null
            return lyricCacheRaw
        }
    }

    /** 后台线程联网匹配 LRC；同一首歌只请求一次 */
    private fun scheduleOnlineFetch(title: String, artist: String) {
        val key = title.trim().lowercase() + "|" + artist.trim().lowercase()
        synchronized(lyricLock) {
            if (key == netFetchKey || netFetchPending) return
            if (key == lyricCacheKey && lyricCacheRaw != null) return
            netFetchKey = key
            netFetchPending = true
        }
        runCatching {
            netExecutor.execute {
                val raw = runCatching { searchNetease(title, artist) }.getOrNull()
                synchronized(lyricLock) {
                    if (netFetchKey == key) {
                        lyricCacheKey = key
                        lyricCacheRaw = if (!raw.isNullOrBlank() && raw.contains("[") && raw.contains("]")) raw else null
                        netFetchPending = false
                    }
                }
            }
        }.onFailure {
            synchronized(lyricLock) { netFetchPending = false }
        }
    }

    private fun searchNetease(title: String, artist: String): String? {
        val q = URLEncoder.encode((title + " " + artist).trim(), "UTF-8")
        val searchUrl = "https://music.163.com/api/search/get/web?s=$q&type=1&offset=0&total=true&limit=5"
        val search = httpGet(searchUrl) ?: return null
        val songs = JSONObject(search).optJSONObject("result")?.optJSONArray("songs") ?: return null
        val target = title.trim().lowercase()
        var bestId = -1L
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val id = s.optLong("id", -1L)
            val name = s.optString("name", "").lowercase()
            if (id <= 0) continue
            if (bestId < 0) bestId = id
            if (name.contains(target) || target.contains(name)) {
                bestId = id
                break
            }
        }
        if (bestId <= 0) return null
        val lyricJson = httpGet("https://music.163.com/api/song/lyric?id=$bestId&lv=1&kv=1&tv=-1") ?: return null
        return JSONObject(lyricJson).optJSONObject("lrc")?.optString("lyric", "")
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 3000
                readTimeout = 3500
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 16)")
                setRequestProperty("Referer", "https://music.163.com/")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    companion object {
        const val ACTION_LYRIC = "io.github.wumisc.dozebeat.LYRIC"

        fun isEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            return flat.split(':').any { part ->
                ComponentName.unflattenFromString(part)?.packageName == context.packageName
            }
        }
    }
}
