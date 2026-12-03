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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 息屏粒子层（M2）。
 *
 * 一段完整的入场叙事，而不是一个循环动画：
 *   1. 满天星：粒子先洒满全屏，各自闪烁漂移（息屏最初 2.6s）；
 *   2. 聚字：星星沿着最短路径飞向文字采样点，拼成一行字；
 *   3. 停留：字形轻微呼吸，让眼睛看清；
 *   4. 解字绕环：文字粒子散开，落到屏下指纹周围的椭圆轨道上，持续旋转。
 *
 * 性能口径（M0 计划已定）：12fps 上限、默认 600 粒子、不可见时立即停表。
 */
class AodEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    companion object {
        const val TAG_MARK = "dozebeat_layer"

        /** 渲染版本：挂在视图上的旧实例靠它识别自己是不是上一版，避免 hot reload 后永远复用旧代码 */
        const val BUILD_TAG = 27

        @Volatile
        private var traceSink: java.util.function.Consumer<String>? = null

        /** 真实屏下指纹中心（归一化）。由 SystemUI 里的 gxzw_touch 窗口实测后回填，读不到才用估算值 */
        @Volatile
        private var fodNormX = Float.NaN

        @Volatile
        private var fodNormY = Float.NaN

        @JvmStatic
        fun setFingerprintCenter(nx: Float, ny: Float) {
            if (nx.isNaN() || ny.isNaN()) return
            fodNormX = nx
            fodNormY = ny
            emitTrace("fod " + nx + "," + ny)
        }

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

        private const val TARGET_FPS = 9L
        private const val FRAME_MS = 1000L / TARGET_FPS

        /** 满天星 */
        private const val STAR_MS = 1800L
        /** 星星聚成文字 */
        private const val MORPH_MS = 1500L
        /** 文字停留 */
        private const val HOLD_MS = 2200L
        /** 文字散开、落到指纹环 */
        private const val ORBIT_IN_MS = 1200L
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    // 分三档透明度批量 drawPoints：672 个圆点从 672 次绘制降到 3 次，AOD 合成压力小一个量级
    private val batchHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val batchMid = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val batchLow = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val ptsHi = FloatArray(4096)
    private val ptsMid = FloatArray(4096)
    private val ptsLow = FloatArray(4096)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
    }

    // 顶部时间/日期/闹钟已移除：系统 AOD 自己就画，重复画只会压住通知卡片
    private val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }

    private class Particle {
        /** 文字目标点（归一化） */
        var tx = 0f
        var ty = 0f
        /** 星星起点（归一化） */
        var sx = 0f
        var sy = 0f
        var phase = 0f
        var twinkle = 1f
        var delay = 0L
        var radius = 2f
        /** 指纹环：半径、初始角度、角速度 */
        /** true=入环旋转；false=留在文字上保持可读 */
        var toRing = true
        var ringR = 120f
        var ringA = 0f
        var ringW = 0.5f
    }

    private val particles = ArrayList<Particle>(1400)
    private var builtWidth = 0
    private var builtHeight = 0
    private var builtText = ""
    private var builtDensity = 0

    private var mode = EffectSettings.MODE_TEXT
    private var text = "DozeBeat"
    private var signature = ""
    private var color = 0xFF00E5FF.toInt()
    private var density = 600
    private var aodBurst = false
    private var lyricEnabled = true
    private var lyricSource: LyricSource? = null
    private var lyricLine = ""
    private var lyricNext = ""
    private var lastLyricCheck = 0L

    private var animStart = 0L
    private var running = false
    private var burnOffsetY = 0f
    private var lastBurnShift = 0L
    private var autoBurstUsed = false

    private var lastFrameAt = 0L
    private val frameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            // 分级降频：入场 9fps → 成形 6fps → 绕环 2fps → 长时 1fps
            val age = now - animStart
            val interval = when {
                age > 30_000L -> 1000L
                age > 9_000L -> 500L
                age > 3_000L -> 160L
                else -> FRAME_MS
            }
            if (now - lastFrameAt >= interval) {
                lastFrameAt = now
                invalidateDirty()
            }
            if (age > 9_000L) {
                // 长时阶段不再每帧占一个 vsync 回调，改为普通延时，减少唤醒
                postDelayed(ticker, interval)
                return
            }
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            invalidateDirty()
            val age = SystemClock.elapsedRealtime() - animStart
            postDelayed(this, if (age > 30_000L) 1000L else 500L)
        }
    }

    /**
     * 脏矩形失效：绕环阶段的绘制区域只有指纹环那么大（约 560x300），
     * 不再整屏 1280x2772 重绘——这是功耗最大的一处浪费。
     */
    private fun invalidateDirty() {
        val r = dirtyRect()
        if (r == null) invalidate() else invalidate(r.left, r.top, r.right, r.bottom)
    }

    private fun dirtyRect(): android.graphics.Rect? {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return null
        val age = SystemClock.elapsedRealtime() - animStart
        // 满天星和聚字阶段粒子铺满屏幕，脏矩形没有意义，直接整屏
        if (age < 9_000L) return null
        val fx = (if (fodNormX.isNaN()) 0.5f else fodNormX) * w
        val fy = (if (fodNormY.isNaN()) 0.865f else fodNormY) * h
        val rx = 300f
        val ry = 200f
        val r = android.graphics.Rect(
            (fx - rx).toInt(), (fy - ry).toInt(),
            (fx + rx).toInt(), (fy + ry).toInt(),
        )
        if (signature.isNotBlank()) {
            r.union(0, (h * 0.615f).toInt(), w, (h * 0.675f).toInt())
        }
        if (lyricEnabled && lyricNext.isNotBlank()) {
            r.union(0, (h * 0.685f).toInt(), w, (h * 0.72f).toInt())
        }
        return r
    }

    init {
        for ((paint, a) in arrayOf(batchHi to 235, batchMid to 155, batchLow to 70)) {
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 4.2f
            paint.alpha = a
        }
        setTag(TAG_MARK)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setBackgroundColor(Color.TRANSPARENT)
    }

    /** 当前实例的渲染版本，hook 侧据此判断是否需要重建 */
    fun buildTag(): Int = BUILD_TAG

    fun apply(settings: EffectSettings) {
        val modeChanged = mode != settings.mode
        val textChanged = text != settings.text
        mode = settings.mode
        text = settings.text.ifBlank { "DozeBeat" }
        signature = settings.signature
        color = settings.color
        density = settings.density.coerceIn(200, 1400)
        aodBurst = settings.aodBurst
        lyricEnabled = settings.lyricEnabled
        if (lyricEnabled && lyricSource == null) lyricSource = LyricSource(context.applicationContext)
        dotPaint.color = color
        batchHi.color = color
        batchMid.color = color
        batchLow.color = color
        if (modeChanged || textChanged || settings.density != builtDensity) {
            particles.clear()
            builtWidth = 0
            animStart = SystemClock.elapsedRealtime()
            autoBurstUsed = false
        }
        invalidate()
    }

    /** 兼容旧接口：现在"高潮"就是绕环阶段，调用即从头重播一遍入场 */
    fun burst() {
        animStart = SystemClock.elapsedRealtime()
        autoBurstUsed = true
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
            animStart = SystemClock.elapsedRealtime()
            autoBurstUsed = false
            ensureTicker()
        } else {
            running = false
            removeCallbacks(ticker)
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            animStart = SystemClock.elapsedRealtime()
            ensureTicker()
        } else {
            running = false
            removeCallbacks(ticker)
        }
    }

    private fun ensureTicker() {
        if (running) return
        running = true
        lastFrameAt = 0L
        // 不开 LAYER_TYPE_HARDWARE：整屏 1280x2772 每帧重传纹理，是最大的功耗来源
        setLayerType(android.view.View.LAYER_TYPE_NONE, null)
        try {
            android.view.Choreographer.getInstance().postFrameCallback(frameCallback)
        } catch (_: Throwable) {
            postDelayed(ticker, FRAME_MS)
        }
        // 兜底：AOD 弱刷新时 Choreographer 可能被挂起，5 秒没帧就改用定时器驱动
        postDelayed({
            if (running && lastFrameAt == 0L) postDelayed(ticker, FRAME_MS)
        }, 5000L)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != builtWidth || h != builtHeight) {
            particles.clear()
            builtWidth = w
            builtHeight = h
        }
    }

    private var firstFrameSeen = false
    private var frameCount = 0
    private var frameWindowStart = 0L

    override fun onDraw(canvas: Canvas) {
        if (!firstFrameSeen) {
            firstFrameSeen = true
            emitTrace("first_frame t=" + (SystemClock.elapsedRealtime() - animStart) + "ms")
        }
        val nowStats = SystemClock.elapsedRealtime()
        if (frameWindowStart == 0L) frameWindowStart = nowStats
        frameCount++
        if (nowStats - frameWindowStart > 30_000L) {
            emitTrace("fps=" + frameCount + " in " + (nowStats - frameWindowStart) + "ms")
            frameCount = 0
            frameWindowStart = nowStats
        }
        // 清屏也要跟着脏矩形走：绕环阶段只清指纹环那块，不再整屏清
        val dirty = dirtyRect()
        if (dirty == null) {
            canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        } else {
            canvas.save()
            canvas.clipRect(dirty)
            canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
            canvas.restore()
        }
        if (lyricEnabled && width > 0) syncLyric()
        if (particles.isEmpty() && width > 0 && height > 0) buildParticles()
        if (particles.isEmpty()) {
            // 这里原来画时钟顶班；系统 AOD 自带时间和日期，重复画只会压住通知卡片
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (now - lastBurnShift > 60_000L) {
            lastBurnShift = now
            burnOffsetY = ((now / 60_000L) % 3 - 1) * 1.5f
        }

        val t = (now - animStart).coerceAtLeast(0L)
        val w = width.toFloat()
        val h = height.toFloat()
        // 指纹环心：优先用 gxzw_touch 窗口实测坐标，读不到才退回底部中央估算
        val fx = (if (fodNormX.isNaN()) 0.5f else fodNormX) * w
        val fy = (if (fodNormY.isNaN()) 0.865f else fodNormY) * h

        canvas.save()
        canvas.translate(0f, burnOffsetY)

        val morphEnd = STAR_MS + MORPH_MS
        val holdEnd = morphEnd + HOLD_MS
        val orbitEnd = holdEnd + ORBIT_IN_MS

        var cntHi = 0
        var cntMid = 0
        var cntLow = 0
        particles.forEach { p ->
            val starX = p.sx * w + sin(t / 900f + p.phase) * 26f
            val starY = p.sy * h + cos(t / 780f + p.phase) * 18f
            val textX = p.tx * w
            val textY = p.ty * h
            val ring = ringPos(p, fx, fy, now)

            var x: Float
            var y: Float
            var alpha: Int
            var r = p.radius

            when {
                // 1. 满天星
                t < STAR_MS -> {
                    x = starX
                    y = starY
                    val tw = sin(t / 240f + p.phase * 3f)
                    alpha = (110 + 105 * tw).toInt().coerceIn(20, 235)
                    r = p.radius * 0.85f
                }
                // 2. 聚字（带一点错峰，看起来像被"吸"过去）
                t < morphEnd -> {
                    val local = (t - STAR_MS - p.delay).coerceAtLeast(0L)
                    val k = easeInOut((local.toFloat() / MORPH_MS).coerceIn(0f, 1f))
                    x = starX + (textX - starX) * k
                    y = starY + (textY - starY) * k
                    alpha = (120 + 115 * k).toInt().coerceIn(0, 245)
                }
                // 3. 文字停留：轻微呼吸
                t < holdEnd -> {
                    val ht = (t - morphEnd).toFloat()
                    x = textX + sin(ht / 900f + p.phase) * 0.9f
                    y = textY + cos(ht / 1100f + p.phase) * 0.9f
                    alpha = (215 + 30 * sin(ht / 700f + p.phase)).toInt().coerceIn(0, 255)
                }
                // 4. 散字入环（只有 toRing 的粒子走，其余留在字上）
                t < orbitEnd -> {
                    val k = if (p.toRing) easeInOut((t - holdEnd).toFloat() / ORBIT_IN_MS) else 0f
                    x = textX + (ring.x - textX) * k
                    y = textY + (ring.y - textY) * k
                    alpha = 235
                }
                // 5. 常驻：一部分绕指纹转，一部分守着文字不让它消失
                else -> {
                    if (p.toRing) {
                        x = ring.x
                        y = ring.y
                        alpha = (195 + 45 * sin(t / 520f + p.phase)).toInt().coerceIn(120, 245)
                    } else {
                        x = textX + sin(t / 1500f + p.phase) * 0.8f
                        y = textY + cos(t / 1700f + p.phase) * 0.8f
                        alpha = (200 + 25 * sin(t / 900f + p.phase)).toInt().coerceIn(140, 235)
                    }
                }
            }

            val idx = when {
                alpha >= 200 -> 0
                alpha >= 120 -> 1
                else -> 2
            }
            val arr = if (idx == 0) ptsHi else if (idx == 1) ptsMid else ptsLow
            val at = (if (idx == 0) cntHi else if (idx == 1) cntMid else cntLow) * 2
            if (at + 1 < arr.size) {
                arr[at] = x
                arr[at + 1] = y
                if (idx == 0) cntHi++ else if (idx == 1) cntMid++ else cntLow++
            }

        }

        if (cntHi > 0) canvas.drawPoints(ptsHi, 0, cntHi * 2, batchHi)
        if (cntMid > 0) canvas.drawPoints(ptsMid, 0, cntMid * 2, batchMid)
        if (cntLow > 0) canvas.drawPoints(ptsLow, 0, cntLow * 2, batchLow)

        drawNextLyric(canvas, w, h)
        drawSignature(canvas, w, h)

        canvas.restore()
    }

    /**
     * 个性签名：跟着主文字一起"长出来"。
     * 逐字浮现（每字 120ms）+ 一层放大 1.6px 的低透明光晕，和粒子同色，
     * 不做成静态的一行字。
     */
    private fun drawSignature(canvas: Canvas, w: Float, h: Float) {
        if (signature.isBlank()) return
        val body = signature.take(40)
        val t = SystemClock.elapsedRealtime() - animStart
        // 主文字聚合成形之后才开始写签名
        val startAt = STAR_MS + MORPH_MS * 0.8f
        val shown = (((t - startAt) / 120L).toInt()).coerceIn(0, body.length)
        if (shown <= 0) return
        val partial = body.substring(0, shown)
        val size = h * 0.022f
        val y = h * 0.655f + sin(t / 900f) * 1.2f
        infoPaint.typeface = Typeface.create("sans-serif-light", Typeface.ITALIC)
        infoPaint.textSize = size

        // 光晕
        infoPaint.color = color
        infoPaint.alpha = 45
        infoPaint.textSize = size + 1.6f
        canvas.drawText(partial, w / 2f, y, infoPaint)

        // 实体
        infoPaint.textSize = size
        infoPaint.alpha = 150
        canvas.drawText(partial, w / 2f, y, infoPaint)

        // 光标：最后一个字后面闪一个小方块，像正在输入
        if (shown < body.length && (t / 500) % 2 == 0L) {
            val tw = infoPaint.measureText(partial)
            canvas.drawRect(
                w / 2f + tw / 2f + 6f, y - size * 0.9f,
                w / 2f + tw / 2f + 6f + size * 0.42f, y + size * 0.1f, infoPaint,
            )
        }
        infoPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }


    /**
     * 歌词同步：换句时不重播满天星，直接把粒子放到文字位置上重新采样，
     * 只做 0.6s 的透明度淡入，避免每句都来一次 2.4s 飞行。
     */
    private fun syncLyric() {
        val snap = lyricSource?.snapshot() ?: return
        if (snap.current == lyricLine) return
        lyricLine = snap.current
        lyricNext = snap.next
        text = snap.current.take(20)
        builtWidth = 0
        particles.clear()
        buildParticles()
        animStart = SystemClock.elapsedRealtime() - STAR_MS - MORPH_MS
        lyricFadeAt = SystemClock.elapsedRealtime()
        emitTrace("lyric=\"" + snap.current + "\"")
    }

    private var lyricFadeAt = 0L

    /** 下一句：小号、偏暗，给歌词一点"下一句要来"的预告 */
    private fun drawNextLyric(canvas: Canvas, w: Float, h: Float) {
        if (!lyricEnabled || lyricNext.isBlank()) return
        infoPaint.color = color
        infoPaint.alpha = 95
        infoPaint.textSize = h * 0.021f
        infoPaint.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        canvas.drawText(lyricNext.take(30), w / 2f, h * 0.705f, infoPaint)
    }

    private class P(val x: Float, val y: Float)

    /** 指纹环坐标：椭圆轨道，横向拉宽、纵向压扁，贴合屏下指纹的视觉位置 */
    private fun ringPos(p: Particle, fx: Float, fy: Float, now: Long): P {
        val a = p.ringA + now / 1000f * p.ringW
        val breathe = sin(now / 900f + p.phase) * 7f
        val rx = (p.ringR + breathe) * 1.45f
        val ry = (p.ringR + breathe) * 0.62f
        return P(fx + cos(a) * rx, fy + sin(a) * ry)
    }

    private fun easeInOut(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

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
        var size = minOf(maxTextW / (text.length.coerceAtLeast(1) * 1.02f), h * 0.36f)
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
        // 聚合位置贴着指纹环上方，而不是屏幕正中：文字和指纹要在一个视觉区域里
        val fpY = (if (fodNormY.isNaN()) 0.865f else fodNormY) * h
        val textCenterY = fpY - h * 0.17f
        val baseline = textCenterY - (textPaint.ascent() + textPaint.descent()) / 2f
        c.drawText(text, w / 2f, baseline, textPaint)

        var grid = 1
        var chosen: List<Pair<Float, Float>> = emptyList()
        while (grid <= 8) {
            chosen = sample(bmp, w, h, grid)
            if (chosen.size <= density * 1.5f) break
            grid++
        }
        bmp.recycle()
        if (chosen.isEmpty()) return

        // 严格不超过 density：1343 个点在 12fps 下已经开始掉帧，宁可疏一点
        val limit = density
        val stepIdx = if (chosen.size > limit) (chosen.size + limit - 1) / limit else 1
        val picked = if (stepIdx == 1) chosen else chosen.filterIndexed { i, _ -> i % stepIdx == 0 }

        // 目标点按极角排序，粒子索引也按极角排序后一一对应，飞行路径不会大面积交叉
        val cx = 0.5f
        val cy = 0.5f
        val ordered = picked.sortedBy { atan2(it.second - cy, it.first - cx) }

        val rand = Random(7)
        ordered.forEachIndexed { i, (nx, ny) ->
            val p = Particle()
            p.tx = nx
            p.ty = ny
            // 星星起点：避开文字中轴带，让"聚字"这一段看得出方向感
            p.sx = rand.nextFloat()
            // 顶部 32% 是系统通知卡片区，星星不要落进去，否则像"脏点"
            p.sy = 0.32f + rand.nextFloat() * 0.62f
            p.phase = rand.nextFloat() * 6.283f
            p.delay = (rand.nextFloat() * 260f).toLong()
            p.radius = ((grid * 0.95f + 0.7f) * 0.82f).coerceIn(1.2f, 3.6f) +
                rand.nextFloat() * 0.5f
            p.toRing = rand.nextFloat() > 0.38f
            p.ringR = 88f + rand.nextFloat() * 62f
            p.ringA = i.toFloat() / ordered.size * 6.283f + rand.nextFloat() * 0.2f
            p.ringW = 0.95f + rand.nextFloat() * 0.55f
            particles.add(p)
        }
        emitTrace("particles=" + particles.size + " text=" + text)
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
