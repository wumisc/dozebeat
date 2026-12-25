package io.github.wumisc.dozebeat.effect

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 生成息屏效果图并保存/分享（App 内离屏渲染，不依赖 root 或真实息屏）。 */
object EffectSnapshot {
    const val WIDTH = 1280
    const val HEIGHT = 2772

    /** 按当前配置渲染一张完整效果图（不含歌词汇演，固定展示设定的主文字与签名） */
    fun render(context: Context, settings: EffectSettings): Bitmap {
        val view = AodEffectView(context)
        view.apply(settings.copy(mode = EffectSettings.MODE_TEXT, lyricEnabled = false))
        return view.renderSettledBitmap(WIDTH, HEIGHT)
    }

    /** 写入相册 Pictures/DozeBeat，返回 MediaStore Uri */
    fun saveToGallery(context: Context, bitmap: Bitmap): Uri? = runCatching {
        val name = "DozeBeat_AOD_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DozeBeat")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        resolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        uri
    }.getOrNull()

    /** 写到 App 私有目录供 FileProvider 分享 */
    fun saveShareFile(context: Context, bitmap: Bitmap): File? = runCatching {
        val f = File(context.filesDir, "aod_preview.png")
        FileOutputStream(f).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        f
    }.getOrNull()
}
