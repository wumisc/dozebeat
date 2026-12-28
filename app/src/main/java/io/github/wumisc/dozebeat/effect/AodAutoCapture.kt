package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.wumisc.dozebeat.rootbridge.RootBridge
import java.io.File
import java.io.FileOutputStream

/**
 * 真实息屏截屏：用户点击后立刻在 root 侧挂一个后台任务，
 * 等屏幕熄灭进入 AOD、粒子聚合完成后用系统 screencap 截整屏，
 * 得到和系统截屏一致的画面（包含系统时钟、日期、组件和我们的粒子层）。
 *
 * 不依赖 App 进程存活：屏幕熄灭后 App 可能被冻结，截图任务在 root shell 里完成。
 */
object AodAutoCapture {
    private const val RAW_NAME = "aod_capture_raw.png"
    private const val SHARE_NAME = "aod_capture_share.png"

    fun rawFile(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, RAW_NAME)

    fun shareFile(context: Context): File = File(context.filesDir, SHARE_NAME)

    /** 挂后台等待息屏并截屏；成功返回 true 表示任务已挂上 */
    fun schedule(context: Context): Boolean {
        val f = rawFile(context)
        runCatching { if (f.exists()) f.delete() }
        val path = f.absolutePath
        val cmd = "sh -c '(until dumpsys power | grep -Eq \"mWakefulness=(Asleep|Dozing)\"; " +
            "do sleep 0.2; done; sleep 3; screencap -p \"$path\"; chmod 644 \"$path\") " +
            ">/dev/null 2>&1 &'"
        return RootBridge.run(cmd, timeoutMs = 4000).ok
    }

    /** 文件已写完（大小稳定且超过阈值） */
    fun isReady(context: Context): Boolean {
        val f = rawFile(context)
        val len = f.length()
        return f.exists() && len > 50_000L && System.currentTimeMillis() - f.lastModified() > 500L
    }

    fun readBitmap(context: Context): Bitmap? =
        runCatching { BitmapFactory.decodeFile(rawFile(context).absolutePath) }.getOrNull()

    /** 保存到相册并更新可分享副本，返回相册是否保存成功 */
    fun publish(context: Context, bmp: Bitmap): Pair<Boolean, File?> {
        val saved = EffectSnapshot.saveToGallery(context, bmp) != null
        val share = runCatching {
            val f = shareFile(context)
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
            f
        }.getOrNull()
        return saved to share
    }
}
