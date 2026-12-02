package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 息屏粒子层（M2）。
 *
 * 一条自绘 View，直接挂进 AOD 宿主的 View 树，不依赖 Compose / GL：
 *  1. 把一行文字画进离屏 Bitmap，按网格采样出目标点；
 *  2. 粒子从随机位置聚合成字（gather），停留时轻微呼吸（hold），到点散开（release）；
 *  3. 高潮：从字心向外爆开 + 一圈扩散环，随后重新聚合。
 *
 * 性能口径（M0 计划已定）：12fps 上限、默认 600 粒子、不可见时立即停表。
 * AOD 里没人看的时候不烧电，比"跑满 60fps 但被系统限帧"更划算。
 */
class AodEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    companion object {
        const val TAG_MARK = "dozebeat_layer"
        private const val TARGET_FPS = 12L
        private const val FRAME_MS = 1000L / TARGET_FPS
        private const val GATHER_MS = 1200L
        private const val HOLD_MS = 4200L
        private const val RELEASE_MS = 1800L
        private const val BURST_MS = 1100L
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
    }

    private class Particle(
        val nx: Float,
        val ny: Float,
        val sx: Float,
        val sy: Float,
        val delay: Long,
        val radius: Float,
        val angle: Float,
        val speed: Float,
    )

    private val particles = ArrayList<Particle>(1024)
    private var builtWidth = 0
    private var builtHeight = 0
    private var builtText = ""
    private var builtDensity = 0

    private var mode = EffectSettings.MODE_TEXT
    private var text = "DozeBeat"
    private var color = 0xFF00E5FF.toInt()
    private var density = 600

    private var animStart = 0L
    private var burstAt = 0L
    private var running = false
    private var burnOffsetY = 0f
    private var lastBurnShift = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            postDelayed(this, FRAME_MS)
        }
    }

    init {
        setTag(TAG_MARK)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun apply(settings: EffectSettings) {
        val modeChanged = mode != settings.mode
        mode = settings.mode
        text = settings.text.ifBlank { "DozeBeat" }
        color = settings.color
        density = settings.density.coerceIn(200, 1400)
        dotPaint.color = color
        ringPaint.color = color
        if (modeChanged || settings.text != builtText || settings.density != builtDensity) {
            particles.clear()
            builtWidth = 0
            animStart = SystemClock.elapsedRealtime()
        }
        invalidate()
    }

    /** 高潮：字心向外爆开，再自动回到聚合状态 */
    fun burst() {
        burstAt = SystemClock.elapsedRealtime()
        animStart = SystemClock.elapsedRealtime()
        ensureTicker()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animStart = SystemClock.elapsedRealtime()
        ensureTicker()
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) ensureTicker() else {
            running = false
            removeCallbacks(ticker)
        }
    }

    private fun ensureTicker() {
        if (running) return
        running = true
        postDelayed(ticker, FRAME_MS)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != builtWidth || h != builtHeight) {
            particles.clear()
            builtWidth = w
            builtHeight = h
        }
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        if (particles.isEmpty() && width > 0 && height > 0) buildParticles()
        if (particles.isEmpty()) return

        // 烧屏位移：每分钟整体挪 1~2px，肉眼看不出，像素不固定烧在同一处
        if (now - lastBurnShift > 60_000L) {
            lastBurnShift = now
            burnOffsetY = ((now / 60_000L) % 3 - 1) * 1.5f
        }
        canvas.save()
        canvas.translate(0f, burnOffsetY)

        val t = now - animStart
        if (mode == EffectSettings.MODE_BURST && burstAt == 0L) burstAt = now
        val burstT = if (burstAt > 0) now - burstAt else Long.MAX_VALUE
        if (burstAt > 0 && burstT > BURST_MS) burstAt = 0

        val cx = width / 2f
        val cy = height / 2f
        val phaseHoldEnd = GATHER_MS + HOLD_MS
        val cycle = phaseHoldEnd + RELEASE_MS

        particles.forEach { p ->
            val tx = p.nx * width
            val ty = p.ny * height
            val local = t - p.delay
            val alpha: Int
            val x: Float
            val y: Float
            val r: Float

            if (burstT <= BURST_MS) {
                // 爆开：从字心向外，速度按距离衰减
                val k = burstT.toFloat() / BURST_MS
                val dist = max(60f, hypot(tx - cx, ty - cy))
                val travel = dist * 0.55f * k + p.speed * 40f * k
                x = tx + cos(p.angle) * travel
                y = ty + sin(p.angle) * travel
                alpha = ((1f - k) * 235f).toInt().coerceIn(0, 255)
                r = p.radius * (1f + k * 0.4f)
            } else if (local < 0) {
                x = p.sx * width
                y = p.sy * height
                alpha = 0
                r = p.radius
            } else if (local < GATHER_MS) {
                val k = easeOutCubic(local.toFloat() / GATHER_MS)
                x = p.sx * width + (tx - p.sx * width) * k
                y = p.sy * height + (ty - p.sy * height) * k
                alpha = (255 * min(1f, k * 2.2f)).toInt()
                r = p.radius
            } else if (local < phaseHoldEnd) {
                // 呼吸：整体做正弦缩放，单粒子加一点相位噪声
                val ht = (local - GATHER_MS).toFloat()
                val breath = sin(ht / 900f + p.delay % 7) * 0.8f
                x = tx + breath
                y = ty + sin(ht / 1100f + p.angle) * 0.8f
                alpha = 235 + (sin(ht / 700f) * 20f).toInt()
                r = p.radius
            } else if (local < cycle) {
                val k = (local - phaseHoldEnd).toFloat() / RELEASE_MS
                x = tx + cos(p.angle) * 26f * k
                y = ty + sin(p.angle) * 26f * k - 8f * k
                alpha = (235 * (1f - k)).toInt().coerceIn(0, 255)
                r = p.radius
            } else {
                // 进入下一轮：换一批起点重新聚合
                x = p.sx * width
                y = p.sy * height
                alpha = 0
                r = p.radius
            }

            dotPaint.alpha = alpha.coerceIn(0, 255)
            dotPaint.color = color
            canvas.drawCircle(x, y, r, dotPaint)
        }

        // 高潮扩散环
        if (burstT <= BURST_MS) {
            val k = burstT.toFloat() / BURST_MS
            ringPaint.alpha = ((1f - k) * 160f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, width * 0.15f + width * 0.55f * k, ringPaint)
        }
        canvas.restore()

        // 循环：整体时间轴推进一个周期，而不是把起点重置成 now
        // （后者会让 t 永远≈0，粒子卡在聚合起始帧不动）
        if (t > cycle + 1500L) {
            animStart += cycle
        }
    }

    private fun hypot(a: Float, b: Float): Float = kotlin.math.sqrt(a * a + b * b)

    private fun easeOutCubic(x: Float): Float {
        val t = x.coerceIn(0f, 1f) - 1f
        return t * t * t + 1f
    }

    /**
     * 文字 → 目标点：画一次离屏 Bitmap，按 2px 网格扫 alpha，
     * 超过密度上限时随机丢点（保持字形分布，不做顺序截断）。
     */
    private fun buildParticles() {
        builtWidth = width
        builtHeight = height
        builtText = text
        builtDensity = density
        particles.clear()

        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val maxTextW = w * 0.86f
        var textSize = min(h * 0.34f, (maxTextW / max(1, text.length)) * 1.9f)
        textSize = max(textSize, h * 0.08f)
        textPaint.textSize = textSize
        var measured = textPaint.measureText(text)
        if (measured > maxTextW) {
            textSize *= maxTextW / measured
            textPaint.textSize = textSize
            measured = textPaint.measureText(text)
        }

        val bmp = try {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        }
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        val baseline = h / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        c.drawText(text, w / 2f, baseline, textPaint)

        val grid = 2
        val points = ArrayList<Pair<Float, Float>>(density * 2)
        val row = IntArray(w)
        for (y in 0 until h step grid) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w step grid) {
                val px = row[x]
                val lum = ((px shr 16 and 0xFF) + (px shr 8 and 0xFF) + (px and 0xFF)) / 3
                if (lum > 40) points.add(x.toFloat() / w to y.toFloat() / h)
            }
        }
        bmp.recycle()

        if (points.isEmpty()) return
        val picked = if (points.size <= density) points else {
            val rnd = Random(SystemClock.elapsedRealtime())
            points.shuffled(rnd).subList(0, density)
        }
        val rand = Random(42)
        picked.forEach { (nx, ny) ->
            particles.add(
                Particle(
                    nx = nx,
                    ny = ny,
                    sx = rand.nextFloat(),
                    sy = rand.nextFloat(),
                    delay = (rand.nextFloat() * 700f).toLong(),
                    radius = 1.2f + rand.nextFloat() * 1.6f,
                    angle = rand.nextFloat() * 6.283f,
                    speed = 0.4f + rand.nextFloat() * 1.2f,
                )
            )
        }
    }
}
