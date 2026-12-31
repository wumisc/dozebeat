package io.github.wumisc.dozebeat.effect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 息屏粒子文字（M2 重设计，只做文字，不再做指纹环）。
 *
 * 动效：
 *   1. 满天星：粒子散布全屏轻微闪烁漂移（约 1.2s）；
 *   2. 聚字：沿缓动轨迹飞向字形采样点，拼成粒子文字；
 *   3. 保持：字形轻微呼吸/微光，不散开、不转圈；
 *   4. 歌词：换句时不重建整层、不重播满天星，直接让同一批粒子从旧字形
 *      平滑飞向新一句的字形（每句只采样一次，粒子数最多约 1200）。
 *
 * 性能：9fps 入场 → 6fps → 2fps → 长时 1fps；常驻阶段只重绘文字带脏矩形。
 */
class AodEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    companion object {
        const val TAG_MARK = "dozebeat_layer"
        const val BUILD_TAG = 50

        @Volatile
        private var traceSink: java.util.function.Consumer<String>? = null

        /** 指纹环已移除；保留空实现兼容旧 hook 调用 */
        @JvmStatic
        @Deprecated("fingerprint ring removed; text only")
        fun setFingerprintCenter(nx: Float, ny: Float) {
            // no-op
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

        private const val FRAME_MS = 1000L / 18L
        private const val PRESET_FRAME_MS = 1000L / 24L
        private const val STAR_MS = 1200L
        private const val MORPH_MS = 1300L
        private const val LYRIC_MORPH_MS = 420L
        private const val FADE_MS = 300L
        private const val HOLD_LOOP_MS = 1600L
        private const val SCATTER_MS = 800L
        /** 记录"当前特效第一次满天星散开动画是否已播放过"（同进程跨 AOD 视图实例共享） */
        private const val PROP_INTRO_KEY = "dozebeat.intro.key"

        /** 清除入场记忆：下一次息屏重新播放一次满天星散开 */
        @JvmStatic
        fun resetIntroMemory() {
            runCatching { System.setProperty(PROP_INTRO_KEY, "") }
        }

        /** 主文字基线（无指纹后固定屏幕比例，签名在其下方） */
        private const val TEXT_BASE_Y_FRAC = 0.56f
        private const val SIGNATURE_Y_FRAC = 0.66f
        private const val NEXT_LYRIC_Y_FRAC = 0.715f
    }

    private val batchHi = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val batchMid = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val batchLow = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val ptsHi = FloatArray(4096)
    private val ptsMid = FloatArray(4096)
    private val ptsLow = FloatArray(4096)

    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private val infoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val boldTypeface = Typeface.create("sans-serif", Typeface.BOLD)
    private val sigTypeface = Typeface.create("sans-serif-light", Typeface.ITALIC)
    private val nextTypeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val infoPaintBaseTypeface = Typeface.create("sans-serif", Typeface.NORMAL)

    private class Particle {
        /** 目标字形点（归一化） */
        var tx = 0f
        var ty = 0f
        /** 星星起点（归一化） */
        var sx = 0f
        var sy = 0f
        /** 歌词换句时的起点（归一化），来自上一帧实际位置 */
        var fromX = 0f
        var fromY = 0f
        /** 上一帧实际位置（归一化），用于换句时无跳变衔接 */
        var curX = 0f
        var curY = 0f
        var phase = 0f
        var delay = 0L
    }

    private var particles = ArrayList<Particle>(1400)
    private val fading = ArrayList<Particle>(256)

    private var builtWidth = 0
    private var builtHeight = 0
    private var builtText = ""
    private var builtDensity = 0

    private var mode = EffectSettings.MODE_TEXT
    private var userText = EffectSettings.DEFAULT_TEXT
    private var signature = ""
    private var color = 0xFF00E5FF.toInt()
    private var density = 600
    private var particleSizeScale = 1f
    private var brightnessScale = 1f
    private var spinSpeedScale = 1f
    private var aodBurst = false
    private var aodBurstSynced = false
    private var lastAodBurstSetting = false
    private var loopBurst = false
    private var loopCycleStart = 0L
    private var loopPhaseMs = 0L
    private var loopScatterStart = 0L
    private var lyricLostAt = 0L
    private var lyricEnabled = true
    private var lyricOffsetMs = 0
    private var lyricSource: LyricSource? = null
    private var lyricActive = false
    private var lyricLine = ""
    private var lyricNext = ""
    private var lastLyricDiagAt = 0L
    private var imageData = ""
    private var imageAspect = 1f
    private var useImage = false
    private var presetKey = ""
    private var usePreset = false
    private var introKey = ""
    private var introInstant = false
    private var pendingInstant = false
    private var presetPoints: List<FloatArray> = emptyList()
    private val projTmp = FloatArray(3)
    private var pfCos = 1f
    private var pfSin = 0f
    private var pfScale = 1f
    private var pfHalf = 100f
    private var pfCx = 0f
    private var pfCy = 0f
    private val fireworks = FireworksShow()

    private var animStart = 0L
    private var lyricMorphStart = 0L
    private var fadeStartAt = 0L
    private var lastMorphAt = 0L
    private var pendingRestart = false
    private var snapshotMode = false
    private var running = false
    private var animationPaused = false
    private var burnOffsetY = 0f
    private var lastBurnShift = 0L
    private var firstFrameSeen = false
    private var frameCount = 0
    private var frameWindowStart = 0L
    private var nextTickAt = 0L
    private val tmpRect = Rect()
    private val batchCounts = IntArray(3)
    private var glyphBmp: Bitmap? = null
    private var sampleRow = IntArray(0)

    // 歌词在后台线程读媒体会话，避免 binder 卡住主线程导致动画停住
    private var lyricPoller: HandlerThread? = null
    @Volatile private var lyricSnap: LyricSource.Snapshot? = null
    @Volatile private var lyricDiagStr = ""

    private val ticker = object : Runnable {
        override fun run() {
            if (!running || animationPaused) return
            invalidateDirty()
            val now = SystemClock.elapsedRealtime()
            val iv = frameInterval(now)
            // 固定节拍调度；如果主线程偶发卡顿，跳过欠下的帧而不是连续补帧造成二次卡顿
            nextTickAt = if (nextTickAt == 0L || now - nextTickAt > iv * 4) now + iv else nextTickAt + iv
            postDelayed(this, (nextTickAt - now).coerceAtLeast(12L))
        }
    }

    /** 入场、聚字、歌词变形阶段回到 9fps；空闲后逐级降到 1fps */
    private fun frameInterval(now: Long): Long {
        if (usePreset) return PRESET_FRAME_MS
        if (now - animStart < STAR_MS + MORPH_MS + 150L) return FRAME_MS
        if (lyricMorphStart > 0L && now - lyricMorphStart < LYRIC_MORPH_MS + 200L) return FRAME_MS
        if (loopScatterStart > 0L) return FRAME_MS
        if (fading.isNotEmpty() && now - fadeStartAt < FADE_MS + 100L) return FRAME_MS
        val idle = now - maxOf(animStart, lastMorphAt)
        return when {
            idle > 60_000L -> 900L
            idle > 12_000L -> 320L
            else -> 110L
        }
    }

    private fun kick() {
        if (animationPaused) return
        if (!running) {
            ensureTicker()
            return
        }
        removeCallbacks(ticker)
        val first = if (usePreset) PRESET_FRAME_MS else FRAME_MS
        nextTickAt = SystemClock.elapsedRealtime() + first
        postDelayed(ticker, first)
    }

    private fun invalidateDirty() {
        val r = dirtyRect()
        if (r == null) invalidate() else invalidate(r.left, r.top, r.right, r.bottom)
    }

    private fun dirtyRect(): Rect? {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return null
        // 烟花秀覆盖整个屏幕，需要整屏清屏
        if (usePreset && presetKey == ShapePresets.FIREWORKS) return null
        val age = SystemClock.elapsedRealtime() - animStart
        // 满天星、聚字、循环散开阶段粒子铺满全屏，需要整屏清；成形后只重绘文字/签名带
        if (age < STAR_MS + MORPH_MS + 100L) return null
        if (loopScatterStart > 0L) return null
        if (usePreset) {
            val half = minOf(w * 0.30f, h * 0.40f)
            val cy = h * 0.44f
            val top = (cy - half - 36f).toInt().coerceIn(0, h - 1)
            var bottomF = cy + half + 36f
            if (signature.isNotBlank()) bottomF = maxOf(bottomF, h * 0.72f)
            val bottom = bottomF.toInt().coerceIn(top + 1, h)
            tmpRect.set(0, top, w, bottom)
            return tmpRect
        }
        val top = (h * 0.36f).toInt()
        val bottom = (h * 0.78f).toInt().coerceAtLeast(top + 1)
        tmpRect.set(0, top, w, bottom)
        return tmpRect
    }

    init {
        for ((paint, a) in arrayOf(batchHi to 240, batchMid to 155, batchLow to 75)) {
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = 4.4f
            paint.alpha = a
        }
        setTag(TAG_MARK)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun buildTag(): Int = BUILD_TAG

    /** App 预览页切走时暂停动画，避免后台继续刷新拖慢页面滑动 */
    fun setAnimationPaused(paused: Boolean) {
        if (animationPaused == paused) return
        animationPaused = paused
        if (paused) {
            running = false
            removeCallbacks(ticker)
            stopLyricPoller()
        } else if (isAttachedToWindow && visibility == VISIBLE) {
            ensureTicker()
            kick()
            if (lyricEnabled) startLyricPoller()
        }
    }

    /**
     * 离屏渲染一张"已聚合完成"的 AOD 效果图（1280x2772，黑底），
     * 不依赖 SystemUI/息屏，用于 App 内生成分享图。
     */
    fun renderSettledBitmap(targetW: Int, targetH: Int): Bitmap {
        val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        snapshotMode = true
        try {
            measure(
                MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY),
            )
            layout(0, 0, targetW, targetH)
            // 第一遍会按入场(满天星)建好粒子；第二遍跳到聚字完成后的保持阶段
            draw(c)
            val now = SystemClock.elapsedRealtime()
            animStart = now - STAR_MS - MORPH_MS - 6000L
            lyricMorphStart = 0L
            loopScatterStart = 0L
            lastMorphAt = animStart
            fading.clear()
            c.drawColor(Color.BLACK)
            draw(c)
        } finally {
            snapshotMode = false
            running = false
            removeCallbacks(ticker)
        }
        return bmp
    }

    fun apply(settings: EffectSettings) {
        val modeChanged = mode != settings.mode
        val newText = settings.text.ifBlank { EffectSettings.DEFAULT_TEXT }
        val textChanged = userText != newText
        val densityChanged = settings.density != builtDensity
        val newImageData = settings.imageData ?: ""
        val newImageAspect = if (settings.imageAspect > 0.01f) settings.imageAspect else 1f
        val imageChanged = imageData != newImageData || kotlin.math.abs(imageAspect - newImageAspect) > 0.001f
        val wasImage = useImage
        val newPreset = settings.preset ?: ""
        val presetChanged = presetKey != newPreset
        mode = settings.mode
        userText = newText
        signature = settings.signature
        color = settings.color
        density = settings.density.coerceIn(200, 1400)
        lyricEnabled = settings.lyricEnabled
        imageData = newImageData
        imageAspect = newImageAspect
        presetKey = newPreset
        usePreset = newPreset.isNotBlank()
        val isFireworks = usePreset && newPreset == ShapePresets.FIREWORKS
        val presetRebuild = usePreset && !isFireworks && (presetChanged || densityChanged || presetPoints.isEmpty())
        presetPoints = when {
            !usePreset || isFireworks -> emptyList()
            presetRebuild -> ShapePresets.build(newPreset, density)
            else -> presetPoints
        }
        val oldParticleSize = particleSizeScale
        val oldBrightness = brightnessScale
        particleSizeScale = settings.particleSize.coerceIn(0.7f, 1.4f)
        brightnessScale = settings.brightness.coerceIn(0.6f, 1.1f)
        spinSpeedScale = settings.spinSpeed.coerceIn(0.3f, 1.8f)
        if (particleSizeScale != oldParticleSize) applyStrokeWidths(width)
        if (isFireworks) fireworks.configure(color, density, particleSizeScale, brightnessScale)
        useImage = !usePreset && newImageData.isNotBlank()
        aodBurst = settings.aodBurst
        loopBurst = false
        loopScatterStart = 0L
        lyricOffsetMs = settings.lyricOffsetMs
        if (lyricEnabled && lyricSource == null) lyricSource = LyricSource(context.applicationContext)
        lyricSource?.positionOffsetMs = lyricOffsetMs.toLong()
        if (lyricEnabled) startLyricPoller() else { stopLyricPoller(); lyricSnap = null }
        batchHi.color = color
        batchMid.color = color
        batchLow.color = color
        if (!lyricEnabled && lyricActive) {
            lyricActive = false
            lyricLine = ""
            lyricNext = ""
        }
        val newIntroKey = when {
            usePreset -> "preset:" + presetKey + ":" + density
            useImage -> "image:" + newImageData.hashCode() + ":" + density
            else -> "text:" + mode + ":" + userText + "|" + signature + ":" + density
        }
        val introAlreadyPlayed = runCatching {
            System.getProperty(PROP_INTRO_KEY)
        }.getOrNull() == newIntroKey
        val keyChanged = introKey != newIntroKey
        introKey = newIntroKey
        introInstant = introAlreadyPlayed
        val needRestart = modeChanged || textChanged || densityChanged || imageChanged || presetChanged || wasImage != useImage || keyChanged
        if (needRestart) {
            if (usePreset || useImage) {
                lyricActive = false
                lyricLine = ""
                lyricNext = ""
                restartIntro("")
            } else {
                val target = if (lyricEnabled && lyricActive && lyricLine.isNotBlank()) lyricLine else userText
                restartIntro(target)
            }
        }
        invalidate()
    }

    /** 高潮：满天星 → 聚成目标图形后一直保持，直到本次息屏结束；下次息屏再从星点重新聚形 */
    fun burst() {
        loopBurst = false
        loopScatterStart = 0L
        introInstant = false
        val target = if (usePreset || useImage) "" else if (lyricEnabled && lyricActive && lyricLine.isNotBlank()) lyricLine else userText
        restartIntro(target)
        ensureTicker()
        invalidate()
    }

    private fun restartIntro(target: String) {
        particles.clear()
        fading.clear()
        builtWidth = 0
        builtHeight = 0
        builtText = ""
        pendingRestart = true
        pendingInstant = introInstant
        presetText = target
        lyricMorphStart = 0L
        loopScatterStart = 0L
        animStart = SystemClock.elapsedRealtime()
        loopCycleStart = animStart
        loopPhaseMs = STAR_MS + MORPH_MS
        lastMorphAt = animStart
        kick()
    }

    private var presetText = ""

    private fun displayText(): String {
        return if (lyricEnabled && lyricActive && lyricLine.isNotBlank()) lyricLine else userText
    }

    private fun ensureTicker() {
        if (running || animationPaused) return
        running = true
        setLayerType(android.view.View.LAYER_TYPE_NONE, null)
        val first = if (usePreset) PRESET_FRAME_MS else FRAME_MS
        nextTickAt = SystemClock.elapsedRealtime() + first
        postDelayed(ticker, first)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (animationPaused) return
        if (lyricEnabled) startLyricPoller()
        animStart = SystemClock.elapsedRealtime()
        lastMorphAt = animStart
        pendingRestart = true
        ensureTicker()
        kick()
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(ticker)
        stopLyricPoller()
        runCatching { glyphBmp?.recycle() }
        glyphBmp = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            // 同一特效只有第一次进入 AOD 播放满天星散开；之后再次息屏直接保持 3D 形态
            val played = introKey.isNotBlank() && runCatching {
                System.getProperty(PROP_INTRO_KEY)
            }.getOrNull() == introKey
            particles.clear()
            fading.clear()
            builtWidth = 0
            builtHeight = 0
            builtText = ""
            loopScatterStart = 0L
            lyricMorphStart = 0L
            animStart = SystemClock.elapsedRealtime()
            lastMorphAt = animStart
            pendingRestart = true
            pendingInstant = played
            if (lyricEnabled) startLyricPoller()
            ensureTicker()
            kick()
        } else {
            running = false
            removeCallbacks(ticker)
            stopLyricPoller()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            ensureTicker()
            kick()
        } else {
            running = false
            removeCallbacks(ticker)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyStrokeWidths(w)
        if (w != builtWidth || h != builtHeight) {
            particles.clear()
            fading.clear()
            builtWidth = 0
            builtHeight = 0
            pendingRestart = true
            presetText = displayText()
        }
    }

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

        if (!snapshotMode) {
            val dirty = dirtyRect()
            if (dirty == null) {
                canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
            } else {
                canvas.save()
                canvas.clipRect(dirty)
                canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
                canvas.restore()
            }
        }

        if (width <= 0 || height <= 0) return

        // 烟花秀使用独立的时间线（升空→爆裂→余烬），不走普通 3D 点云投影
        if (usePreset && presetKey == ShapePresets.FIREWORKS) {
            pendingRestart = false
            val elapsed = (SystemClock.elapsedRealtime() - animStart).coerceAtLeast(0L) / 1000f
            fireworks.draw(canvas, width.toFloat(), height.toFloat(), elapsed * spinSpeedScale, snapshotMode)
            return
        }

        // 先按当前状态完成入场/重启，再同步歌词，避免首帧歌词刚建好又被 presetText（用户文字）覆盖
        if (pendingRestart) {
            pendingRestart = false
            val instant = pendingInstant
            pendingInstant = false
            val target = presetText.ifBlank { displayText() }
            presetText = ""
            if (!instant && introKey.isNotBlank()) {
                runCatching { System.setProperty(PROP_INTRO_KEY, introKey) }
            }
            when {
                usePreset -> morphToPreset(intro = true, instant = instant)
                useImage -> morphToImage(intro = true, instant = instant)
                else -> morphTo(target, intro = true, instant = instant,
                        lyricMode = lyricActive && lyricEnabled)
            }
        } else if (particles.isEmpty()) {
            val targetNow = if (usePreset || useImage) "" else displayText()
            val alreadyTriedEmpty = !usePreset && !useImage &&
                    builtText == targetNow && builtWidth == width && builtHeight == height
            if (!alreadyTriedEmpty) {
                val instant = introInstant
                if (!instant && introKey.isNotBlank()) {
                    runCatching { System.setProperty(PROP_INTRO_KEY, introKey) }
                }
                when {
                    usePreset -> morphToPreset(intro = true, instant = instant)
                    useImage -> morphToImage(intro = true, instant = instant)
                    else -> morphTo(displayText(), intro = true, instant = instant,
                            lyricMode = lyricActive && lyricEnabled)
                }
            }
        }

        // 歌词：高频轻量查询；换句时只做粒子目标重定向（经典特效/图片粒子模式优先）
        if (!snapshotMode && lyricEnabled && !useImage && !usePreset) syncLyric()
        if (particles.isEmpty()) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastBurnShift > 60_000L) {
            lastBurnShift = now
            burnOffsetY = ((now / 60_000L) % 3 - 1) * 1.5f
        }

        val w = width.toFloat()
        val h = height.toFloat()
        if (usePreset) preparePresetFrame(now, w, h)
        val t = (now - animStart).coerceAtLeast(0L)
        val starEnd = STAR_MS
        val morphEnd = STAR_MS + MORPH_MS

        // 每帧只算一次的公共量，避免在逐粒子循环里重复做除法和呼吸相位三角函数
        val invW = 1f / w
        val invH = 1f / h
        val scatterX = now / 520f
        val scatterY = now / 600f
        val starX = t / 900f
        val starY = t / 780f
        val twinkleT = t / 240f
        val holdX = now / 2200f
        val holdY = now / 2500f
        val holdTw = now / 1300f
        val holdBreath = 0.93f + 0.07f * sin(now / 1800f)
        val holdBase = 208f * holdBreath

        canvas.save()
        canvas.translate(0f, burnOffsetY)

        batchCounts[0] = 0
        batchCounts[1] = 0
        batchCounts[2] = 0

        particles.forEachIndexed { idx, p ->
            var targetX = p.tx * w
            var targetY = p.ty * h
            var depthBoost = 1f
            if (usePreset && idx < presetPoints.size) {
                projectPresetPoint(presetPoints[idx], projTmp)
                targetX = projTmp[0]
                targetY = projTmp[1]
                depthBoost = 0.70f + 0.30f * projTmp[2]
                p.tx = targetX * invW
                p.ty = targetY * invH
            }
            var x: Float
            var y: Float
            var alpha: Int

            when {
                // 0. 高潮循环：从字形散回新的星点
                loopScatterStart > 0L -> {
                    val prog = ((now - loopScatterStart).toFloat() / SCATTER_MS).coerceIn(0f, 1f)
                    val k = easeInOut(prog)
                    val fx = p.fromX * w
                    val fy = p.fromY * h
                    x = fx + (p.sx * w - fx) * k + sin(scatterX + p.phase) * 6f * prog
                    y = fy + (p.sy * h - fy) * k + cos(scatterY + p.phase) * 4f * prog
                    alpha = (205 - 70 * prog).toInt()
                }
                // 1. 满天星
                lyricMorphStart == 0L && t < starEnd -> {
                    x = p.sx * w + sin(starX + p.phase) * 24f
                    y = p.sy * h + cos(starY + p.phase) * 16f
                    alpha = (105 + 100 * sin(twinkleT + p.phase * 3f)).toInt()
                }
                // 2. 满天星 → 字形
                lyricMorphStart == 0L && t < morphEnd -> {
                    val loc = (t - STAR_MS - p.delay).coerceIn(0L, MORPH_MS)
                    val k = easeInOut(loc.toFloat() / MORPH_MS)
                    val sx = p.sx * w + sin(starX + p.phase) * 24f
                    val sy = p.sy * h + cos(starY + p.phase) * 16f
                    x = sx + (targetX - sx) * k
                    y = sy + (targetY - sy) * k
                    alpha = (135 + 110 * k).toInt()
                }
                // 3. 歌词换句：从旧位置平滑飞到新字形
                lyricMorphStart > 0L && now - lyricMorphStart < LYRIC_MORPH_MS + 180L -> {
                    val loc = (now - lyricMorphStart - p.delay).coerceIn(0L, LYRIC_MORPH_MS)
                    val k = easeInOut(loc.toFloat() / LYRIC_MORPH_MS)
                    val fx = p.fromX * w
                    val fy = p.fromY * h
                    x = fx + (targetX - fx) * k
                    y = fy + (targetY - fy) * k
                    alpha = (165 + 80 * k).toInt()
                }
                // 4. 常驻：字形轻微呼吸 + 微光闪动，不散开
                else -> {
                    x = targetX + sin(holdX + p.phase) * 0.65f
                    y = targetY + cos(holdY + p.phase) * 0.65f
                    val tw = sin(holdTw + p.phase * 1.63f)
                    alpha = ((holdBase + 36f * holdBreath * tw) * depthBoost).toInt()
                }
            }
            p.curX = x * invW
            p.curY = y * invH
            addPoint(x, y, alpha)
        }

        // 歌词变短时多出来的粒子：向外飘散淡出，不突然消失
        if (fading.isNotEmpty()) {
            val prog = ((now - fadeStartAt).toFloat() / FADE_MS).coerceIn(0f, 1f)
            if (prog >= 1f) {
                fading.clear()
            } else {
                val fadeX = now / 420f
                val fadeY = now / 500f
                fading.forEach { p ->
                    val x = p.fromX * w + sin(fadeX + p.phase) * 18f * prog
                    val y = p.fromY * h + cos(fadeY + p.phase) * 12f * prog
                    addPoint(x, y, (170 * (1f - prog)).toInt())
                }
            }
        }

        val cntHi = batchCounts[0]
        val cntMid = batchCounts[1]
        val cntLow = batchCounts[2]
        if (cntHi > 0) canvas.drawPoints(ptsHi, 0, cntHi * 2, batchHi)
        if (cntMid > 0) canvas.drawPoints(ptsMid, 0, cntMid * 2, batchMid)
        if (cntLow > 0) canvas.drawPoints(ptsLow, 0, cntLow * 2, batchLow)

        drawSignature(canvas, w, h, t)
        drawNextLyric(canvas, w, h)

        canvas.restore()
    }

    private fun applyStrokeWidths(w: Int) {
        if (w <= 0) return
        val sw = (w / 1280f * 4.8f).coerceIn(3.0f, 8.0f) * particleSizeScale
        batchHi.strokeWidth = sw
        batchMid.strokeWidth = sw * 0.92f
        batchLow.strokeWidth = sw * 0.85f
    }

    private fun addPoint(x: Float, y: Float, alpha: Int) {
        val a = (alpha * brightnessScale).toInt().coerceIn(0, 250)
        val idx = when {
            a >= 195 -> 0
            a >= 115 -> 1
            else -> 2
        }
        val arr = if (idx == 0) ptsHi else if (idx == 1) ptsMid else ptsLow
        val at = batchCounts[idx] * 2
        if (at + 1 < arr.size) {
            arr[at] = x
            arr[at + 1] = y
            batchCounts[idx]++
        }
    }

    private fun startLyricPoller() {
        if (lyricPoller != null || lyricSource == null) return
        val t = HandlerThread("dozebeat-lyric")
        t.start()
        lyricPoller = t
        val h = Handler(t.looper)
        val task = object : Runnable {
            override fun run() {
                if (lyricPoller == null) return
                val prev = lyricSnap
                val snap = try { lyricSource?.snapshot() } catch (_: Throwable) { null }
                lyricSnap = snap
                lyricDiagStr = lyricSource?.lastDiag ?: ""
                if (snap?.current != prev?.current || snap?.next != prev?.next) {
                    post {
                        if (running || isAttachedToWindow) {
                            kick()
                            invalidateDirty()
                        }
                    }
                }
                // 无歌词时降低轮询频率，有歌词播放中才保持 250ms
                if (lyricPoller != null) h.postDelayed(this, if (snap?.current.isNullOrBlank()) 600L else 250L)
            }
        }
        h.post(task)
    }

    private fun stopLyricPoller() {
        val t = lyricPoller ?: return
        lyricPoller = null
        runCatching { t.quitSafely() }
    }

    private fun startLoopScatter(now: Long) {
        loopScatterStart = now
        val rand = Random(now.toInt() xor 0x5bd1e995)
        for (p in particles) {
            p.fromX = if (p.curX.isFinite() && p.curX > 0f) p.curX else p.tx
            p.fromY = if (p.curY.isFinite() && p.curY > 0f) p.curY else p.ty
            p.sx = rand.nextFloat()
            p.sy = 0.08f + rand.nextFloat() * 0.84f
            p.phase = rand.nextFloat() * 6.283f
            p.delay = (rand.nextFloat() * 80f).toLong()
        }
        kick()
    }

    private fun drawSignature(canvas: Canvas, w: Float, h: Float, t: Long) {
        if (signature.isBlank()) return
        val body = signature.take(40)
        val startAt = STAR_MS + MORPH_MS * 0.75f
        val shown = (((t - startAt) / 110L).toInt()).coerceIn(0, body.length)
        if (shown <= 0) return
        val size = h * 0.022f
        val y = h * SIGNATURE_Y_FRAC + sin(t / 900f) * 1.2f
        infoPaint.typeface = sigTypeface
        infoPaint.textSize = size
        infoPaint.color = color
        infoPaint.alpha = 45
        infoPaint.textSize = size + 1.6f
        canvas.drawText(body, 0, shown, w / 2f, y, infoPaint)
        infoPaint.textSize = size
        infoPaint.alpha = 160
        canvas.drawText(body, 0, shown, w / 2f, y, infoPaint)
        if (shown < body.length && (t / 500) % 2 == 0L) {
            val tw = infoPaint.measureText(body, 0, shown)
            canvas.drawRect(
                w / 2f + tw / 2f + 6f, y - size * 0.9f,
                w / 2f + tw / 2f + 6f + size * 0.42f, y + size * 0.1f, infoPaint,
            )
        }
        infoPaint.typeface = infoPaintBaseTypeface
    }

    private fun drawNextLyric(canvas: Canvas, w: Float, h: Float) {
        if (usePreset || useImage || !lyricEnabled || lyricNext.isBlank()) return
        infoPaint.color = color
        infoPaint.alpha = 95
        infoPaint.textSize = h * 0.021f
        infoPaint.typeface = nextTypeface
        canvas.drawText(lyricNext, w / 2f, h * NEXT_LYRIC_Y_FRAC, infoPaint)
    }

    /**
     * 歌词同步：换句时调用 morphTo(cur, intro=false)，
     * 粒子从旧字形平滑飞到新字形，单句成本只是一次字形位图采样（不重建 View/不重播入场）。
     */
    private fun syncLyric() {
        if (!lyricEnabled || useImage || usePreset) return
        val snap = lyricSnap
        val nowL = SystemClock.elapsedRealtime()
        if (snap == null || snap.current.isBlank()) {
            if (nowL - lastLyricDiagAt > 5000L) {
                lastLyricDiagAt = nowL
                emitTrace("lyric_diag=" + lyricDiagStr.ifBlank { "no_source" })
            }
            if (lyricActive) {
                // 短暂读不到（换句/刷新/服务短暂空推）先保留当前句，避免闪回用户文字
                if (lyricLostAt == 0L) lyricLostAt = nowL
                if (nowL - lyricLostAt > 2400L) {
                    lyricLostAt = 0L
                    lyricActive = false
                    lyricLine = ""
                    lyricNext = ""
                    if (width > 0 && height > 0) morphTo(userText, intro = false, lyricMode = false)
                }
            }
            return
        }
        lyricLostAt = 0L
        val cur = snap.current.trim().take(28)
        lyricNext = snap.next.trim().take(30)
        if (cur == lyricLine && lyricActive) return
        lyricActive = true
        lyricLine = cur
        emitTrace("lyric=\"" + cur + "\"")
        if (width > 0 && height > 0) {
            if (cur != builtText) morphTo(cur, intro = false, lyricMode = true)
        } else {
            presetText = cur
            pendingRestart = true
        }
    }

    private fun easeInOut(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** 把新文本采样成粒子目标；intro=true 从星星飞入，否则从粒子当前帧位置变形过去 */
    private fun morphTo(
        newText: String,
        intro: Boolean,
        quiet: Boolean = false,
        instant: Boolean = false,
        lyricMode: Boolean = false,
    ) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val pts = sampleGlyphs(newText, w, h, lyricMode)
        if (pts.isEmpty()) {
            // 纯空白/纯符号/表情等采样不到点：标记已尝试，避免每帧重复采样把主线程卡住
            builtText = newText
            builtWidth = w
            builtHeight = h
            builtDensity = density
            return
        }
        applyTargets(pts, newText, intro, lyricMorph = !intro, quiet = quiet, instant = instant)
    }

    /** 经典粒子特效：生成 3D 点云，渲染时每帧旋转/投影 */
    private fun morphToPreset(intro: Boolean, quiet: Boolean = false, instant: Boolean = false) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || !usePreset) return
        if (presetPoints.isEmpty()) presetPoints = ShapePresets.build(presetKey, density)
        if (presetPoints.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        preparePresetFrame(now, w.toFloat(), h.toFloat())
        val tmp = FloatArray(3)
        val pts = ArrayList<Pair<Float, Float>>(presetPoints.size)
        for (pt in presetPoints) {
            projectPresetPoint(pt, tmp)
            pts.add((tmp[0] / w) to (tmp[1] / h))
        }
        applyTargets(pts, "preset:" + presetKey, intro, lyricMorph = !intro, quiet = quiet, instant = instant)
    }

    /** 每帧只算一次旋转角/缩放/投影中心，避免每粒子重复三角函数与临时数组分配 */
    private fun preparePresetFrame(now: Long, w: Float, h: Float) {
        val t = now / 1000f * spinSpeedScale
        val ang = when (presetKey) {
            ShapePresets.HEART -> sin(t * 0.85f) * 0.62f
            ShapePresets.FIREWORKS -> t * 0.22f
            ShapePresets.GALAXY -> t * 0.38f
            ShapePresets.PLANET -> t * 0.46f
            else -> t * 0.50f
        }
        var scale = 1f
        when (presetKey) {
            ShapePresets.HEART -> {
                val s = sin(t * 3.4f)
                scale = 1f + 0.05f * (s * s * s + s * 0.4f)
            }
            ShapePresets.FIREWORKS -> scale = 0.84f + 0.17f * sin(t * 1.9f)
            else -> {}
        }
        pfCos = cos(ang)
        pfSin = sin(ang)
        pfScale = scale
        pfHalf = minOf(w * 0.30f, h * 0.40f)
        pfCx = w * 0.5f
        pfCy = h * 0.44f
    }

    /** 3D 点云 → 屏幕像素：绕 Y 轴旋转 + 轻微透视；out[2] 输出前后深度（0 后 → 1 前） */
    private fun projectPresetPoint(pt: FloatArray, out: FloatArray) {
        val x = pt[0]
        val y = pt[1]
        val z = pt[2]
        val rx = x * pfCos + z * pfSin
        val rz = -x * pfSin + z * pfCos
        val persp = 1f / (1f + rz * 0.14f)
        out[0] = pfCx + rx * pfScale * persp * pfHalf
        out[1] = pfCy - y * pfScale * persp * pfHalf
        out[2] = ((rz + 1.1f) / 2.2f).coerceIn(0f, 1f)
    }

    /** 图片粒子模式：把图片轮廓点映射到主文字位置（居中、保持原比例，不压住下方签名） */
    private fun morphToImage(intro: Boolean, quiet: Boolean = false, instant: Boolean = false) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val raw = parseImagePoints(imageData)
        if (raw.isEmpty()) return
        val aspect = if (imageAspect > 0.01f) imageAspect else 1f
        val maxW = w * 0.68f
        val maxH = h * 0.30f
        var bw = maxW
        var bh = bw / aspect
        if (bh > maxH) {
            bh = maxH
            bw = bh * aspect
        }
        val cx = w * 0.5f
        val cy = h * 0.43f
        val pts = raw.map { (nx, ny) ->
            ((cx + (nx - 0.5f) * bw) / w) to ((cy + (ny - 0.5f) * bh) / h)
        }
        applyTargets(pts, "image", intro, lyricMorph = !intro, quiet = quiet, instant = instant)
    }

    private fun parseImagePoints(data: String): List<Pair<Float, Float>> {
        if (data.isBlank()) return emptyList()
        val out = ArrayList<Pair<Float, Float>>(1300)
        data.split(';').forEach { seg ->
            val i = seg.indexOf(',')
            if (i > 0) {
                val x = seg.substring(0, i).toFloatOrNull()
                val y = seg.substring(i + 1).toFloatOrNull()
                if (x != null && y != null) out.add((x / 1000f).coerceIn(0f, 1f) to (y / 1000f).coerceIn(0f, 1f))
            }
        }
        return out
    }

    private fun applyTargets(pts: List<Pair<Float, Float>>, label: String, intro: Boolean, lyricMorph: Boolean, quiet: Boolean = false, instant: Boolean = false) {
        val w = width
        val h = height
        val now = SystemClock.elapsedRealtime()
        val old = ArrayList(particles)
        val rand = Random((label.hashCode() * 31 + if (intro) 7 else 13).toLong() xor now)
        val next = ArrayList<Particle>(pts.size + 8)
        for ((i, pt) in pts.withIndex()) {
            val p = if (i < old.size) {
                old[i]
            } else {
                Particle().also {
                    it.sx = rand.nextFloat()
                    it.sy = 0.08f + rand.nextFloat() * 0.84f
                    it.phase = rand.nextFloat() * 6.283f
                    it.curX = it.sx
                    it.curY = it.sy
                }
            }
            if (intro) {
                p.fromX = p.sx
                p.fromY = p.sy
            } else {
                p.fromX = if (p.curX.isFinite() && p.curX > 0f) p.curX else p.sx
                p.fromY = if (p.curY.isFinite() && p.curY > 0f) p.curY else p.sy
            }
            p.tx = pt.first
            p.ty = pt.second
            p.delay = (rand.nextFloat() * if (intro) 180f else 55f).toLong()
            next.add(p)
        }

        fading.clear()
        if (!intro && old.size > pts.size) {
            for (i in pts.size until old.size) {
                val p = old[i]
                p.fromX = if (p.curX.isFinite() && p.curX > 0f) p.curX else p.sx
                p.fromY = if (p.curY.isFinite() && p.curY > 0f) p.curY else p.sy
                if (fading.size < 500) fading.add(p)
            }
            fadeStartAt = now
        }

        particles = next
        builtWidth = w
        builtHeight = h
        builtText = label
        builtDensity = density
        lastMorphAt = now
        loopCycleStart = now
        loopPhaseMs = if (intro) STAR_MS + MORPH_MS else LYRIC_MORPH_MS
        loopScatterStart = 0L
        if (intro) {
            if (instant) {
                // 直接呈现已聚合完成的状态（后续息屏不再散开）
                animStart = now - STAR_MS - MORPH_MS - 4000L
                lyricMorphStart = 0L
                lastMorphAt = animStart
            } else {
                animStart = now
                lyricMorphStart = 0L
            }
        } else {
            lyricMorphStart = now
            if (animStart == 0L) animStart = now - STAR_MS - MORPH_MS
        }
        kick()
        if (!quiet) {
            emitTrace("particles=" + particles.size + " text=" + label + " style=dot"
                    + if (lyricMorph) " lyric_morph=1" else "")
        }
    }

    /** 长歌词拆成最多两行，优先在空格/标点处断开，避免 28 字挤成一小行 */
    private fun splitLyricLines(body: String): List<String> {
        if (body.length <= 13) return listOf(body)
        val mid = body.length / 2
        var cut = -1
        val breakable = " ，,。.!！?？、;；:：/|·"
        for (d in 0..6) {
            val right = mid + d
            if (right in 1 until body.length && body[right - 1] in breakable) {
                cut = right
                break
            }
            val left = mid - d
            if (left in 1 until body.length && body[left - 1] in breakable) {
                cut = left
                break
            }
        }
        if (cut <= 0) cut = mid
        val a = body.substring(0, cut).trim()
        val b = body.substring(cut).trim()
        if (a.isEmpty()) return listOf(body)
        if (b.isEmpty()) return listOf(body)
        return listOf(a, b)
    }

    /** 位图采样字形：只分配文字带高度，逐格扫描，按密度控制粒子上限；歌词长句自动两行排版 */
    private fun sampleGlyphs(str: String, w: Int, h: Int, lyricMode: Boolean = false): List<Pair<Float, Float>> {
        val body = str.trim().take(28).ifBlank { " " }
        val lines = if (lyricMode) splitLyricLines(body) else listOf(body)
        val longest = lines.maxOf { it.length }.coerceAtLeast(1)
        val heightFrac = if (lines.size == 1) 0.118f else 0.090f
        var size = minOf(w * 0.86f / (longest * 1.04f), h * heightFrac)
        maskPaint.textSize = size
        maskPaint.textAlign = Paint.Align.CENTER
        maskPaint.typeface = boldTypeface
        var guard = 0
        while (lines.any { maskPaint.measureText(it) > w * 0.88f } && guard++ < 10) {
            size *= 0.94f
            maskPaint.textSize = size
        }
        val centerY = h * TEXT_BASE_Y_FRAC
        val lineGap = size * 0.98f
        val baselines = if (lines.size == 1) {
            floatArrayOf(centerY)
        } else {
            floatArrayOf(centerY - lineGap * 0.5f, centerY + lineGap * 0.5f)
        }
        val bandTop = (baselines.first() - size * 1.28f).toInt().coerceIn(0, h - 2)
        val bandBottom = (baselines.last() + size * 0.44f).toInt().coerceIn(bandTop + 1, h)
        val bandH = bandBottom - bandTop

        val maxPts = (density * 1.4f).toInt().coerceIn(380, 1300)
        var pts: List<Pair<Float, Float>> = emptyList()
        // 固定大小的采样位图：单行/双行、长句/短句复用同一张，换句时不再反复分配回收 1MB 位图
        val fixedTop = (h * 0.38f).toInt()
        val fixedBottom = (h * 0.68f).toInt().coerceAtLeast(fixedTop + 1)
        val fixedH = fixedBottom - fixedTop
        var bmp = glyphBmp
        if (bmp == null || bmp.isRecycled || bmp.width != w || bmp.height != fixedH) {
            runCatching { bmp?.recycle() }
            bmp = runCatching { Bitmap.createBitmap(w, fixedH, Bitmap.Config.RGB_565) }
                .getOrElse { Bitmap.createBitmap(w, fixedH, Bitmap.Config.ARGB_8888) }
            glyphBmp = bmp
        }
        if (sampleRow.size != w) sampleRow = IntArray(w)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        // maskPaint 始终白字不透明，避免上次绘制残留的色值/透明度把字形采样亮度压低
        maskPaint.color = Color.WHITE
        maskPaint.alpha = 255
        maskPaint.textSize = size
        for (i in lines.indices) {
            c.drawText(lines[i], w / 2f, baselines[i] - fixedTop, maskPaint)
        }
        val localTop = (bandTop - fixedTop).coerceIn(0, fixedH - 1)
        val localBottom = (bandBottom - fixedTop).coerceIn(localTop + 1, fixedH)

        var grid = 2
        while (grid <= 14) {
            pts = sampleBand(bmp, w, localTop, localBottom, grid, bandTop, h)
            if (pts.size <= maxPts) break
            grid++
        }
        if (pts.size > maxPts) {
            val step = (pts.size + maxPts - 1) / maxPts
            pts = pts.filterIndexed { i, _ -> i % step == 0 }
        }
        return pts
    }

    private fun sampleBand(
        bmp: Bitmap,
        w: Int,
        srcTop: Int,
        srcBottom: Int,
        grid: Int,
        bandTop: Int,
        screenH: Int,
    ): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>(2048)
        val row = sampleRow
        var y = srcTop
        while (y < srcBottom) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val px = row[x]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                if (r + g + b > 165) {
                    out.add(x.toFloat() / w to (bandTop + y - srcTop).toFloat() / screenH)
                }
                x += grid
            }
            y += grid
        }
        return out
    }
}
