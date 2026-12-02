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

        /** 爆开阶段回调（用 java.util.function.Consumer，Java/hook 侧可直接传 lambda） */
        @Volatile
        private var traceSink: java.util.function.Consumer<String>? = null

        @JvmStatic
        fun setTrace(consumer: java.util.function.Consumer<String>?) {
            traceSink = consumer
        }

        internal fun emitTrace(msg: String) {
            try {
                traceSink?.accept(msg)
            } catch (_: Throwable) {
            }
        }
        private const val TARGET_FPS = 12L
        private const val FRAME_MS = 1000L / TARGET_FPS
        private const val GATHER_MS = 1200L
        private const val HOLD_MS = 4200L
        private const val RELEASE_MS = 1800L
        private const val BURST_MS = 1600L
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

    // 高潮的"待发"状态：App 按钮是在亮屏时按的，此时粒子层是 GONE，
    // 直接爆会在看不见的时候放完。先挂起，等层真正可见（进入 AOD）再爆。
    private var pendingBurst = false
    private var aodBurst = false
    private var autoBurstUsed = false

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
        aodBurst = settings.aodBurst
        dotPaint.color = color
        ringPaint.color = color
        if (modeChanged || settings.text != builtText || settings.density != builtDensity) {
            particles.clear()
            builtWidth = 0
            animStart = SystemClock.elapsedRealtime()
        }
        invalidate()
    }

    /**
     * 高潮：字心向外爆开，再自动回到聚合状态。
     *
     * 不可见时挂起，等进入 AOD 的第一帧再爆 —— 否则"按了没反应"。
     */
    fun burst() {
        pendingBurst = true
        emitTrace("burst_arm shown=" + isShown + " vis=" + visibility)
        if (isShown && visibility == VISIBLE && windowVisibility == VISIBLE) {
            startBurst()
        } else {
            invalidate()
        }
    }

    private fun startBurst() {
        pendingBurst = false
        emitTrace("burst_start")
        burstAt = SystemClock.elapsedRealtime()
        animStart = burstAt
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
        if (visibility == VISIBLE) {
            ensureTicker()
            when {
                pendingBurst -> startBurst()
                aodBurst && !autoBurstUsed -> {
                    autoBurstUsed = true
                    postDelayed({ if (isShown) startBurst() }, 900L)
                }
            }
        } else {
            running = false
            removeCallbacks(ticker)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            ensureTicker()
            if (pendingBurst) startBurst()
        } else {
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
        // 首帧 buffer 未初始化时，HyperOS 合层偶尔会露出默认清屏色，先强制清透明
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        val now = SystemClock.elapsedRealtime()
        // 兜底：某些宿主不会发 visibility 回调，可见后的第一帧自己补爆
        if (pendingBurst && isShown && windowVisibility == VISIBLE && alpha > 0f) startBurst()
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
        if (burstAt > 0 && burstT > BURST_MS) {
            burstAt = 0
            emitTrace("burst_end")
        }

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
                val breath = sin(ht / 900f + p.delay % 7) * 0.35f
                x = tx + breath
                y = ty + sin(ht / 1100f + p.angle) * 0.35f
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
     * 文字 → 目标点。
     *
     * 关键不是"采多少点"，而是"点要连成笔画"：
     *  - 字号先按字数缩放，再按实测宽度回缩，保证整行完整落在层里；
     *  - 网格步长从 1px 递增，直到点数落进 [density, density*1.6]，
     *    取整段采样点而不是随机抽样 —— 随机抽样会把笔画打散成一团噪点；
     *  - 半径跟随步长（step*0.9），相邻点略有重叠，低密度下也看得出字形。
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

        val maxTextW = w * 0.88f
        var size = min(maxTextW / (text.length.coerceAtLeast(1) * 1.02f), h * 0.42f)
        textPaint.textSize = size
        var guard = 0
        while (textPaint.measureText(text) > maxTextW && guard++ < 12) {
            size *= 0.92f
            textPaint.textSize = size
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

        var grid = 1
        var chosen: List<Pair<Float, Float>> = emptyList()
        while (grid <= 8) {
            val pts = sample(bmp, w, h, grid)
            chosen = pts
            if (pts.size <= density * 1.5f) break
            grid++
        }
        bmp.recycle()

        if (chosen.isEmpty()) return
        // 极端超采样时按步长均匀抽稀（保持行序，不破坏笔画连续性）
        val limit = (density * 1.5f).toInt()
        val stepIdx = if (chosen.size > limit) (chosen.size + limit - 1) / limit else 1
        val picked = if (stepIdx == 1) chosen else chosen.filterIndexed { i, _ -> i % stepIdx == 0 }

        val radius = (grid * 0.95f + 0.7f).coerceIn(1.2f, 4.5f)
        val rand = Random(42)
        picked.forEach { (nx, ny) ->
            particles.add(
                Particle(
                    nx = nx,
                    ny = ny,
                    sx = rand.nextFloat(),
                    sy = rand.nextFloat(),
                    delay = (rand.nextFloat() * 650f).toLong(),
                    radius = radius + rand.nextFloat() * 0.5f,
                    angle = rand.nextFloat() * 6.283f,
                    speed = 0.4f + rand.nextFloat() * 1.2f,
                )
            )
        }
    }

    private fun sample(bmp: Bitmap, w: Int, h: Int, grid: Int): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>(2048)
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val px = row[x]
                val r = px shr 16 and 0xFF
                val g = px shr 8 and 0xFF
                val b = px and 0xFF
                if (r + g + b > 150) out.add(x.toFloat() / w to y.toFloat() / h)
                x += grid
            }
            y += grid
        }
        return out
    }
}
