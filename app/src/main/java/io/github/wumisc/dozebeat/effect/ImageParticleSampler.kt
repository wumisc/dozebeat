package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlin.math.max
import kotlin.math.min

/**
 * 把用户选择的图片采样成粒子点阵（归一化坐标 0..1000，按行用 ';' 分隔）。
 * 规则：
 *  - 图片有透明通道（PNG/贴纸）：取不透明像素；
 *  - 普通照片：亮底取暗色主体，暗底取亮色主体，保持轮廓可辨。
 */
object ImageParticleSampler {
    private const val MAX_SIDE = 128
    private const val TARGET_POINTS = 1100

    data class Result(val data: String, val aspect: Float, val count: Int)

    fun sample(context: Context, uri: Uri): Result? {
        val src = runCatching {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }.getOrNull() ?: return null
        val sw = src.width
        val sh = src.height
        if (sw <= 0 || sh <= 0) return null
        val aspect = sw.toFloat() / sh.toFloat()
        val scale = min(1f, MAX_SIDE.toFloat() / max(sw, sh))
        val bmp = if (scale < 1f) {
            Bitmap.createScaledBitmap(src, max(1, (sw * scale).toInt()), max(1, (sh * scale).toInt()), true)
        } else src
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        var transparent = 0
        var sumL = 0L
        var nonTrans = 0
        for (p in px) {
            val a = (p ushr 24) and 0xFF
            if (a < 128) {
                transparent++
            } else {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                sumL += (r * 299 + g * 587 + b * 114) / 1000
                nonTrans++
            }
        }
        val useAlpha = transparent > px.size * 0.06f
        val mean = if (nonTrans > 0) (sumL / nonTrans).toInt() else 128
        val darkSubject = mean >= 128

        val picked = ArrayList<Pair<Int, Int>>(2048)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = px[y * w + x]
                val a = (p ushr 24) and 0xFF
                if (useAlpha && a < 128) continue
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val l = (r * 299 + g * 587 + b * 114) / 1000
                val take = if (useAlpha) {
                    l > 12
                } else if (darkSubject) {
                    l < mean * 0.78f
                } else {
                    l > mean * 1.10f && l > 22
                }
                if (take) picked.add(x to y)
            }
        }
        // 极端图片（纯色/低对比）兜底：取最亮或最暗的 30% 像素
        var chosen: List<Pair<Int, Int>> = picked
        if (chosen.size < 60) {
            val all = ArrayList<Triple<Int, Int, Int>>(px.size)
            for (y in 0 until h) for (x in 0 until w) {
                val p = px[y * w + x]
                val a = (p ushr 24) and 0xFF
                if (useAlpha && a < 128) continue
                val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
                all.add(Triple(x, y, (r * 299 + g * 587 + b * 114) / 1000))
            }
            val sorted = if (darkSubject) all.sortedBy { it.third } else all.sortedByDescending { it.third }
            chosen = sorted.take(max(60, (sorted.size * 0.3f).toInt())).map { it.first to it.second }
        }
        if (chosen.size > TARGET_POINTS) {
            val step = (chosen.size + TARGET_POINTS - 1) / TARGET_POINTS
            chosen = chosen.filterIndexed { i, _ -> i % step == 0 }
        }
        val sb = StringBuilder(chosen.size * 8)
        chosen.forEachIndexed { i, (x, y) ->
            if (i > 0) sb.append(';')
            sb.append(((x + 0.5f) * 1000f / w).toInt()).append(',')
                .append(((y + 0.5f) * 1000f / h).toInt())
        }
        if (scale < 1f) bmp.recycle()
        src.recycle()
        return Result(sb.toString(), aspect, chosen.size)
    }
}
