package io.github.wumisc.dozebeat.effect

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 粒子烟花秀（按真实烟花与抖音粒子特效的重做版）。
 *
 * 参考真实烟花的 7 个要素：
 *  1. 物理：空气阻力 + 重力，火星先快速撑圆，再受重力下垂；
 *  2. 拖尾：用连续线段画出火星过去约 0.3 秒的轨迹，而不是只画一个点；
 *  3. 高亮核心：爆裂瞬间用白热色，再回到本色；
 *  4. 泛光：给高亮轨迹额外叠一层更宽、更淡的圆头描边模拟辉光；
 *  5. 冷却变色：后期由彩色冷却成暗金余烬并闪烁；
 *  6. 层次：升空拖尾、闪光、球形/环形/垂柳/菊花/心形/双色环、锦冠二次爆炸；
 *  7. 多色混搭：暖金、用户选色、樱粉、星紫、极光绿、冰蓝。
 *
 * 所有方向、速度、延迟、分裂参数在 configure() 时一次性预计算；
 * 每帧只做代数运算与按颜色/明暗分桶的批量 drawLines，不创建临时对象。
 */
class FireworksShow {
    companion object {
        const val CYCLE_SECONDS = 13.5f
        private const val TAU = (PI * 2.0).toFloat()

        private const val TYPE_PEONY = 0
        private const val TYPE_RING = 1
        private const val TYPE_WILLOW = 2
        private const val TYPE_CHRYS = 3
        private const val TYPE_HEART = 4
        private const val TYPE_DOUBLE = 5
        private const val TYPE_CROSSETTE = 6

        private const val COLOR_GOLD = 0
        private const val COLOR_USER = 1
        private const val COLOR_PINK = 2
        private const val COLOR_VIOLET = 3
        private const val COLOR_GREEN = 4
        private const val COLOR_ICE = 5
        private const val COLOR_WHITE_HOT = 6
        private const val MAX_COLORS = 7
        /** 每个颜色每档明暗最多缓存的线段数（每条线段 4 个 float：x0,y0,x1,y1） */
        private const val MAX_SEGMENTS = 2400
        private const val FLASH_SECONDS = 0.16f
        private const val TRAIL_STEP = 0.045f
        private const val DISP_A = 2.3f
        private const val DISP_B = 1.32f

        private class Spark(
            val dx: Float,
            val dy: Float,
            val speed: Float,
            val delay: Float,
            val tail: Int,
            val phase: Float,
            val bright: Float,
            val color: Int,
            val glitter: Boolean = false,
            /** 二次爆炸子火星：对应父火星下标，-1 表示普通火星 */
            val parentIdx: Int = -1,
        )

        private class Burst(
            val launch: Float,
            val launchX: Float,
            val start: Float,
            val cx: Float,
            val cy: Float,
            val type: Int,
            val color: Int,
            val color2: Int,
            val radius: Float,
            val life: Float,
            val gravity: Float,
            val sparks: Array<Spark>,
            val children: Array<Spark> = emptyArray(),
            val splitAt: Float = 0f,
        )

        private class Spec(
            val start: Float,
            val cx: Float,
            val cy: Float,
            val type: Int,
            val color: Int,
            val color2: Int,
            val radius: Float,
            val life: Float,
            val gravity: Float,
            val densityFactor: Float,
        )

        // 16 发烟花在 13.5 秒里错峰绽放：牡丹、双色环、金柳、菊花、心形、锦冠二次爆炸，最后三连发收尾
        private val SHOW = arrayOf(
            Spec(0.90f, 0.44f, 0.30f, TYPE_PEONY, COLOR_GOLD, COLOR_PINK, 0.205f, 2.05f, 0.050f, 0.25f),
            Spec(1.55f, 0.70f, 0.23f, TYPE_DOUBLE, COLOR_ICE, COLOR_USER, 0.200f, 2.35f, 0.042f, 0.30f),
            Spec(2.20f, 0.26f, 0.34f, TYPE_WILLOW, COLOR_GOLD, COLOR_GOLD, 0.240f, 3.00f, 0.088f, 0.20f),
            Spec(2.95f, 0.56f, 0.19f, TYPE_CHRYS, COLOR_PINK, COLOR_GOLD, 0.245f, 2.50f, 0.054f, 0.27f),
            Spec(3.65f, 0.80f, 0.32f, TYPE_PEONY, COLOR_VIOLET, COLOR_ICE, 0.200f, 2.00f, 0.050f, 0.24f),
            Spec(4.30f, 0.34f, 0.25f, TYPE_HEART, COLOR_PINK, COLOR_PINK, 0.225f, 2.30f, 0.026f, 0.21f),
            Spec(4.95f, 0.62f, 0.27f, TYPE_CROSSETTE, COLOR_GOLD, COLOR_PINK, 0.240f, 2.65f, 0.045f, 0.09f),
            Spec(5.70f, 0.20f, 0.22f, TYPE_WILLOW, COLOR_GOLD, COLOR_GOLD, 0.230f, 3.05f, 0.090f, 0.18f),
            Spec(6.40f, 0.76f, 0.26f, TYPE_RING, COLOR_USER, COLOR_ICE, 0.190f, 2.20f, 0.038f, 0.22f),
            Spec(7.10f, 0.48f, 0.17f, TYPE_CHRYS, COLOR_GREEN, COLOR_GOLD, 0.250f, 2.45f, 0.054f, 0.25f),
            Spec(7.85f, 0.30f, 0.33f, TYPE_PEONY, COLOR_PINK, COLOR_ICE, 0.210f, 2.05f, 0.050f, 0.24f),
            Spec(8.55f, 0.70f, 0.30f, TYPE_DOUBLE, COLOR_VIOLET, COLOR_USER, 0.220f, 2.40f, 0.044f, 0.28f),
            Spec(9.25f, 0.45f, 0.27f, TYPE_CROSSETTE, COLOR_GOLD, COLOR_ICE, 0.260f, 2.70f, 0.045f, 0.10f),
            Spec(10.10f, 0.20f, 0.28f, TYPE_WILLOW, COLOR_GOLD, COLOR_GOLD, 0.250f, 3.20f, 0.092f, 0.22f),
            Spec(10.25f, 0.78f, 0.30f, TYPE_WILLOW, COLOR_GOLD, COLOR_GOLD, 0.240f, 3.15f, 0.090f, 0.20f),
            Spec(10.40f, 0.50f, 0.22f, TYPE_PEONY, COLOR_GOLD, COLOR_PINK, 0.270f, 2.35f, 0.050f, 0.28f),
        )
    }

    private val palette = IntArray(MAX_COLORS)
    private val paintsHi = Array(MAX_COLORS) { strokePaint() }
    private val paintsLow = Array(MAX_COLORS) { strokePaint() }
    private val paintsGlow = Array(MAX_COLORS) { strokePaint() }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val segHi = Array(MAX_COLORS) { FloatArray(MAX_SEGMENTS * 4) }
    private val segLow = Array(MAX_COLORS) { FloatArray(MAX_SEGMENTS * 4) }
    private val countHi = IntArray(MAX_COLORS)
    private val countLow = IntArray(MAX_COLORS)

    private var bursts: Array<Burst> = emptyArray()
    private var builtDensity = -1
    private var sizeScale = 1f
    private var brightness = 1f

    private fun strokePaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        isDither = true
    }

    fun configure(baseColor: Int, density: Int, particleSize: Float, brightnessScale: Float) {
        sizeScale = particleSize.coerceIn(0.7f, 1.4f)
        brightness = brightnessScale.coerceIn(0.6f, 1.1f)
        palette[COLOR_GOLD] = 0xFFF6C14B.toInt()
        palette[COLOR_USER] = baseColor
        palette[COLOR_PINK] = 0xFFFF5A7E.toInt()
        palette[COLOR_VIOLET] = 0xFFA47CFF.toInt()
        palette[COLOR_GREEN] = 0xFF4FE39B.toInt()
        palette[COLOR_ICE] = 0xFF8FE3FF.toInt()
        palette[COLOR_WHITE_HOT] = 0xFFFFF4D6.toInt()
        for (i in 0 until MAX_COLORS) {
            paintsHi[i].color = palette[i]
            paintsLow[i].color = palette[i]
            paintsGlow[i].color = palette[i]
            paintsHi[i].alpha = (246f * brightness).toInt().coerceIn(0, 255)
            paintsLow[i].alpha = (112f * brightness).toInt().coerceIn(0, 255)
            paintsGlow[i].alpha = (42f * brightness).toInt().coerceIn(0, 255)
        }
        if (density != builtDensity || bursts.isEmpty()) {
            builtDensity = density
            bursts = buildShow(density)
        }
    }

    /** elapsedSeconds 从本次息屏/重播开始计时；snapshot=true 时固定取展示效果最好的一帧。 */
    fun draw(canvas: Canvas, w: Float, h: Float, elapsedSeconds: Float, snapshot: Boolean) {
        if (bursts.isEmpty() || w <= 0f || h <= 0f) return
        val stroke = (w / 1280f * 4.4f).coerceIn(2.4f, 7.5f) * sizeScale
        for (i in 0 until MAX_COLORS) {
            paintsHi[i].strokeWidth = stroke
            paintsLow[i].strokeWidth = stroke * 0.88f
            paintsGlow[i].strokeWidth = stroke * 2.5f
            countHi[i] = 0
            countLow[i] = 0
        }
        val t = if (snapshot) 5.85f else {
            val m = elapsedSeconds % CYCLE_SECONDS
            if (m < 0f) m + CYCLE_SECONDS else m
        }

        for (b in bursts) {
            // 1) 升空拖尾
            if (t >= b.launch && t <= b.start + 0.02f) addRocket(t, b, w, h)
            val age = t - b.start
            if (age < 0f) continue

            // 2) 顶点闪光
            if (age < FLASH_SECONDS) {
                val f = age / FLASH_SECONDS
                flashPaint.color = palette[b.color.coerceIn(0, MAX_COLORS - 1)]
                flashPaint.alpha = ((1f - f) * 140f * brightness).toInt().coerceIn(0, 255)
                canvas.drawCircle(b.cx * w, b.cy * h, w * (0.020f + 0.085f * f), flashPaint)
            }
            if (age >= b.life) continue

            val radiusPx = b.radius * w
            val gravityPx = b.gravity * w

            // 3) 主火星：带连续拖尾与冷却变色
            for (s in b.sparks) {
                val tau = age - s.delay
                if (tau <= 0f) continue
                drawSparkTrail(b, s, tau, w, h, radiusPx, gravityPx, b.life, b.cx * w, b.cy * h, 1f)
            }

            // 4) 锦冠 / 二次爆炸：主火星飞到约一半生命时分裂出 5 颗子火星
            if (b.children.isNotEmpty() && age > b.splitAt) {
                val ts = b.splitAt
                for (c in b.children) {
                    val parent = b.sparks[c.parentIdx]
                    val pTau = (ts - parent.delay).coerceAtLeast(0.001f)
                    val dispP = pTau * DISP_A / (1f + DISP_B * pTau)
                    val sx = b.cx * w + parent.dx * parent.speed * radiusPx * dispP
                    val sy = b.cy * h + parent.dy * parent.speed * radiusPx * dispP + gravityPx * pTau * pTau
                    val childAge = age - ts - c.delay
                    if (childAge <= 0f) continue
                    val remain = (b.life - ts).coerceAtLeast(0.3f)
                    drawSparkTrail(
                        b, c, childAge, w, h,
                        radiusPx * 0.34f, gravityPx * 0.55f, remain,
                        sx, sy, 1f,
                    )
                }
            }
        }

        // 先画宽而淡的泛光层，再画正常亮线与暗线
        for (i in 0 until MAX_COLORS) {
            val gl = countHi[i]
            if (gl > 0) canvas.drawLines(segHi[i], 0, gl * 4, paintsGlow[i])
        }
        for (i in 0 until MAX_COLORS) {
            val hi = countHi[i]
            if (hi > 0) canvas.drawLines(segHi[i], 0, hi * 4, paintsHi[i])
            val lo = countLow[i]
            if (lo > 0) canvas.drawLines(segLow[i], 0, lo * 4, paintsLow[i])
        }
    }

    /**
     * 画一颗火星的历史轨迹：从头位置往回采样 tail 个点，用线段连起来。
     * originX/originY 非 0 时表示二次爆炸子火星从父位置开始。
     */
    private fun drawSparkTrail(
        b: Burst,
        s: Spark,
        tau: Float,
        w: Float,
        h: Float,
        radiusPx: Float,
        gravityPx: Float,
        life: Float,
        originX: Float,
        originY: Float,
        alphaScale: Float,
    ) {
        val fade = 1f - (tau / life)
        if (fade <= 0f) return
        val tw = if (s.glitter) {
            0.55f + 0.45f * sin(s.phase + tau * 46f)
        } else {
            0.78f + 0.22f * sin(s.phase + tau * 21f)
        }
        val baseAlpha = (255f * sqrt(fade) * s.bright * tw * brightness * alphaScale).toInt().coerceIn(0, 255)
        if (baseAlpha <= 3) return

        val n = s.tail
        var lastX = 0f
        var lastY = 0f
        var drew = false
        for (k in 0 until n) {
            val tk = tau - k * TRAIL_STEP
            if (tk <= 0f) break
            val disp = tk * DISP_A / (1f + DISP_B * tk)
            val x = originX + s.dx * s.speed * radiusPx * disp
            val y = originY + s.dy * s.speed * radiusPx * disp + gravityPx * tk * tk
            if (k == 0) {
                lastX = x
                lastY = y
            } else {
                val a = (baseAlpha * (1f - k.toFloat() / (n + 1))).toInt()
                if (a > 2) {
                    addSegment(colorAt(s, tk, life), a, lastX, lastY, x, y)
                    drew = true
                }
                lastX = x
                lastY = y
            }
        }
        if (!drew) {
            // 刚爆出、还不足一个拖尾采样间隔：画一段 2px 短线让亮点可见
            val disp = tau * DISP_A / (1f + DISP_B * tau)
            val x0 = originX + s.dx * s.speed * radiusPx * disp
            val y0 = originY + s.dy * s.speed * radiusPx * disp + gravityPx * tau * tau
            addSegment(colorAt(s, tau, life), baseAlpha, x0, y0, x0 - s.dx * 2.2f, y0 - s.dy * 2.2f)
        }
    }

    /** 颜色冷却：新爆出白热 → 本色 → 后期暗金余烬；闪烁火星偶尔闪白 */
    private fun colorAt(s: Spark, tk: Float, life: Float): Int {
        if (tk < 0.085f) return COLOR_WHITE_HOT
        if (s.glitter && ((tk * 27f + s.phase).toInt() and 3) == 0) return COLOR_WHITE_HOT
        if (tk > life * 0.62f) return COLOR_GOLD
        return s.color
    }

    private fun addRocket(t: Float, b: Burst, w: Float, h: Float) {
        val lead = (b.start - b.launch).coerceAtLeast(0.05f)
        val q = ((t - b.launch) / lead).coerceIn(0f, 1f)
        val baseY = h * 0.99f
        val apexY = b.cy * h
        val launchX = b.launchX * w
        val apexX = b.cx * w
        val tail = 9
        var lastX = 0f
        var lastY = 0f
        for (k in 0..tail) {
            val qk = (q - k * 0.018f).coerceAtLeast(0f)
            val ek = 1f - (1f - qk) * (1f - qk) * (1f - qk)
            val x = launchX + (apexX - launchX) * qk + sin(qk * 7f) * w * 0.006f +
                sin(k * 7.1f + q * 90f) * w * 0.0012f * k
            val y = baseY + (apexY - baseY) * ek
            if (k == 0) {
                lastX = x
                lastY = y
                // 火箭头
                addSegment(COLOR_WHITE_HOT, 255, x, y, x, y - 1.5f)
            } else {
                val a = ((236f * (1f - k.toFloat() / (tail + 1)) * brightness).toInt()).coerceIn(0, 255)
                if (a > 2) addSegment(if (k <= 1) COLOR_WHITE_HOT else COLOR_GOLD, a, lastX, lastY, x, y)
                lastX = x
                lastY = y
            }
        }
    }

    private fun addSegment(colorIdx: Int, alpha: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        if (alpha <= 2) return
        val c = colorIdx.coerceIn(0, MAX_COLORS - 1)
        val hi = alpha >= 128
        val arr = if (hi) segHi[c] else segLow[c]
        val idx = if (hi) countHi[c] else countLow[c]
        if (idx >= MAX_SEGMENTS) return
        val at = idx * 4
        arr[at] = x0
        arr[at + 1] = y0
        arr[at + 2] = x1
        arr[at + 3] = y1
        if (hi) countHi[c] = idx + 1 else countLow[c] = idx + 1
    }

    private fun buildShow(density: Int): Array<Burst> {
        val out = ArrayList<Burst>(SHOW.size)
        SHOW.forEachIndexed { index, spec ->
            val rnd = Random(0x5EED + index * 7919)
            val lead = 0.78f + ((index * 37) % 11) * 0.012f
            val launchX = (spec.cx + sin(index * 1.9f) * 0.075f).coerceIn(0.12f, 0.88f)
            val count = (density * spec.densityFactor).toInt().coerceIn(45, 320)
            val sparks = ArrayList<Spark>(count)
            val children = ArrayList<Spark>()

            when (spec.type) {
                TYPE_PEONY -> repeat(count) {
                    val z = rnd.nextFloat() * 2f - 1f
                    val rxy = sqrt((1f - z * z).coerceAtLeast(0f))
                    val a = rnd.nextFloat() * TAU
                    val accent = rnd.nextFloat() < 0.12f
                    sparks.add(
                        Spark(
                            dx = cos(a) * rxy,
                            dy = sin(a) * rxy,
                            speed = 0.78f + 0.26f * rnd.nextFloat(),
                            delay = rnd.nextFloat() * 0.06f,
                            tail = 7,
                            phase = rnd.nextFloat() * TAU,
                            bright = 0.62f + 0.38f * ((z + 1f) * 0.5f),
                            color = if (accent) spec.color2 else spec.color,
                            glitter = accent && rnd.nextFloat() < 0.5f,
                        ),
                    )
                }

                TYPE_RING -> {
                    val ringN = (count * 0.86f).toInt().coerceAtLeast(1)
                    repeat(count) { i ->
                        val core = i >= ringN
                        val a = if (core) {
                            rnd.nextFloat() * TAU
                        } else {
                            i.toFloat() / ringN * TAU + (rnd.nextFloat() - 0.5f) * 0.045f
                        }
                        val dx = cos(a)
                        val dy = sin(a)
                        sparks.add(
                            Spark(
                                dx = dx,
                                dy = dy,
                                speed = if (core) 0.26f + 0.09f * rnd.nextFloat()
                                else 0.93f + 0.09f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.04f,
                                tail = if (core) 4 else 5,
                                phase = rnd.nextFloat() * TAU,
                                bright = if (core) 0.62f + 0.2f * rnd.nextFloat()
                                else 0.82f + 0.18f * rnd.nextFloat(),
                                color = if (core) spec.color2 else spec.color,
                            ),
                        )
                    }
                }

                TYPE_WILLOW -> repeat(count) {
                    val a = rnd.nextFloat() * TAU
                    val accent = rnd.nextFloat() < 0.07f
                    sparks.add(
                        Spark(
                            dx = cos(a),
                            dy = sin(a),
                            speed = 0.55f + 0.45f * rnd.nextFloat(),
                            delay = rnd.nextFloat() * 0.12f,
                            tail = 10,
                            phase = rnd.nextFloat() * TAU,
                            bright = 0.65f + 0.35f * rnd.nextFloat(),
                            color = if (accent) spec.color2 else spec.color,
                            glitter = accent,
                        ),
                    )
                }

                TYPE_CHRYS -> {
                    val rays = 48
                    repeat(count) { i ->
                        val a = (i % rays).toFloat() / rays * TAU + (rnd.nextFloat() - 0.5f) * 0.04f
                        val accent = rnd.nextFloat() < 0.22f
                        sparks.add(
                            Spark(
                                dx = cos(a),
                                dy = sin(a),
                                speed = 0.58f + 0.46f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.14f,
                                tail = 8,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.68f + 0.32f * rnd.nextFloat(),
                                color = if (accent) spec.color2 else spec.color,
                                glitter = accent && rnd.nextFloat() < 0.55f,
                            ),
                        )
                    }
                }

                TYPE_HEART -> repeat(count) {
                    val t = rnd.nextFloat() * TAU
                    val st = sin(t)
                    val ct = cos(t)
                    val hx = 16f * st * st * st
                    val hy = 13f * ct - 5f * cos(2f * t) - 2f * cos(3f * t) - cos(4f * t)
                    val nx = hx / 17f
                    val ny = -(hy / 17f + 0.36f)
                    val inner = rnd.nextFloat() < 0.38f
                    val s = if (inner) 0.32f + 0.6f * rnd.nextFloat() else 0.97f + 0.05f * rnd.nextFloat()
                    sparks.add(
                        Spark(
                            dx = nx * s,
                            dy = ny * s,
                            speed = 1f,
                            delay = rnd.nextFloat() * 0.05f,
                            tail = if (inner) 3 else 5,
                            phase = rnd.nextFloat() * TAU,
                            bright = if (inner) 0.55f + 0.25f * rnd.nextFloat()
                            else 0.82f + 0.18f * rnd.nextFloat(),
                            color = spec.color,
                        ),
                    )
                }

                TYPE_DOUBLE -> {
                    val half = (count / 2).coerceAtLeast(1)
                    repeat(count - half) { i ->
                        val a = i.toFloat() / (count - half) * TAU + (rnd.nextFloat() - 0.5f) * 0.055f
                        sparks.add(
                            Spark(
                                dx = cos(a),
                                dy = sin(a),
                                speed = 0.92f + 0.10f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.04f,
                                tail = 7,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.82f + 0.18f * rnd.nextFloat(),
                                color = spec.color,
                            ),
                        )
                    }
                    repeat(half) { i ->
                        val a = i.toFloat() / half * TAU + (rnd.nextFloat() - 0.5f) * 0.05f
                        sparks.add(
                            Spark(
                                dx = cos(a),
                                dy = sin(a),
                                speed = 0.42f + 0.07f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.04f,
                                tail = 4,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.72f + 0.22f * rnd.nextFloat(),
                                color = spec.color2,
                            ),
                        )
                    }
                }

                TYPE_CROSSETTE -> {
                    // 锦冠：主火星数量少、拖尾长，飞到一半时二次爆炸成 5 颗子火星
                    val parents = count
                    repeat(parents) { i ->
                        val a = i.toFloat() / parents * TAU + (rnd.nextFloat() - 0.5f) * 0.12f
                        val dx = cos(a)
                        val dy = sin(a)
                        sparks.add(
                            Spark(
                                dx = dx,
                                dy = dy,
                                speed = 0.58f + 0.38f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.06f,
                                tail = 6,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.82f + 0.18f * rnd.nextFloat(),
                                color = spec.color,
                            ),
                        )
                        repeat(5) { j ->
                            val ca = a + j * TAU / 5f + (rnd.nextFloat() - 0.5f) * 0.45f
                            children.add(
                                Spark(
                                    dx = cos(ca),
                                    dy = sin(ca),
                                    speed = 0.58f + 0.40f * rnd.nextFloat(),
                                    delay = rnd.nextFloat() * 0.06f,
                                    tail = 4,
                                    phase = rnd.nextFloat() * TAU,
                                    bright = 0.74f + 0.26f * rnd.nextFloat(),
                                    color = if (j == 0) spec.color2 else spec.color,
                                    glitter = true,
                                    parentIdx = i,
                                ),
                            )
                        }
                    }
                }
            }
            out.add(
                Burst(
                    launch = spec.start - lead,
                    launchX = launchX,
                    start = spec.start,
                    cx = spec.cx,
                    cy = spec.cy,
                    type = spec.type,
                    color = spec.color,
                    color2 = spec.color2,
                    radius = spec.radius,
                    life = spec.life,
                    gravity = spec.gravity,
                    sparks = sparks.toTypedArray(),
                    children = children.toTypedArray(),
                    splitAt = if (spec.type == TYPE_CROSSETTE) 0.68f else 0f,
                ),
            )
        }
        return out.toTypedArray()
    }
}
