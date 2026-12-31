package io.github.wumisc.dozebeat.effect

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 粒子烟花秀（重做版）：
 * 真实烟花的四个阶段都用粒子表现——地面升空拖尾、顶点闪光、
 * 球形/环形/菊/垂柳/心形/双色爆裂、受重力下坠并闪烁的余烬，12 秒一轮循环。
 *
 * 所有方向、速度、延迟、尾迹长度都在 configure() 时一次性预计算；
 * 每帧只做代数运算和按颜色分桶的批量 drawPoints，不在绘制循环里创建对象。
 */
class FireworksShow {
    companion object {
        const val CYCLE_SECONDS = 12f
        private const val TAU = (PI * 2.0).toFloat()

        private const val TYPE_PEONY = 0
        private const val TYPE_RING = 1
        private const val TYPE_WILLOW = 2
        private const val TYPE_CHRYS = 3
        private const val TYPE_HEART = 4
        private const val TYPE_DOUBLE = 5

        private const val MAX_COLORS = 6
        private const val MAX_POINTS = 5000
        private const val FLASH_SECONDS = 0.16f

        private class Spark(
            val dx: Float,
            val dy: Float,
            val speed: Float,
            val delay: Float,
            val tail: Int,
            val phase: Float,
            val bright: Float,
            val color: Int,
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

        // 10 发烟火错峰覆盖整个 12 秒周期：牡丹、环形、垂柳、菊花、心形、双色环
        private val SHOW = arrayOf(
            Spec(1.05f, 0.42f, 0.30f, TYPE_PEONY, 0, 2, 0.215f, 2.05f, 0.050f, 0.38f),
            Spec(1.75f, 0.68f, 0.23f, TYPE_RING, 1, 5, 0.185f, 2.20f, 0.038f, 0.32f),
            Spec(2.55f, 0.27f, 0.34f, TYPE_WILLOW, 0, 0, 0.245f, 3.05f, 0.086f, 0.30f),
            Spec(3.45f, 0.55f, 0.19f, TYPE_CHRYS, 2, 0, 0.250f, 2.55f, 0.054f, 0.40f),
            Spec(4.35f, 0.79f, 0.33f, TYPE_PEONY, 3, 5, 0.205f, 2.05f, 0.050f, 0.36f),
            Spec(5.15f, 0.33f, 0.25f, TYPE_HEART, 2, 2, 0.225f, 2.35f, 0.026f, 0.32f),
            Spec(6.05f, 0.52f, 0.30f, TYPE_DOUBLE, 5, 1, 0.250f, 2.65f, 0.044f, 0.42f),
            Spec(7.15f, 0.19f, 0.21f, TYPE_WILLOW, 0, 0, 0.225f, 3.15f, 0.090f, 0.28f),
            Spec(8.35f, 0.73f, 0.27f, TYPE_RING, 1, 5, 0.195f, 2.20f, 0.038f, 0.32f),
            Spec(9.35f, 0.45f, 0.36f, TYPE_CHRYS, 4, 0, 0.235f, 2.45f, 0.054f, 0.38f),
        )
    }

    private val palette = IntArray(MAX_COLORS)
    private val paintsHi = Array(MAX_COLORS) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            isDither = true
        }
    }
    private val paintsLow = Array(MAX_COLORS) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            isDither = true
        }
    }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buffersHi = Array(MAX_COLORS) { FloatArray(MAX_POINTS * 2) }
    private val buffersLow = Array(MAX_COLORS) { FloatArray(MAX_POINTS * 2) }
    private val countsHi = IntArray(MAX_COLORS)
    private val countsLow = IntArray(MAX_COLORS)

    private var bursts: Array<Burst> = emptyArray()
    private var builtDensity = -1
    private var sizeScale = 1f
    private var brightness = 1f

    fun configure(baseColor: Int, density: Int, particleSize: Float, brightnessScale: Float) {
        sizeScale = particleSize.coerceIn(0.7f, 1.4f)
        brightness = brightnessScale.coerceIn(0.6f, 1.1f)
        palette[0] = 0xFFF6C14B.toInt() // 暖金
        palette[1] = baseColor              // 用户选色
        palette[2] = 0xFFFF5A7E.toInt() // 樱粉
        palette[3] = 0xFFA47CFF.toInt() // 星紫
        palette[4] = 0xFF4FE39B.toInt() // 极光绿
        palette[5] = 0xFF8FE3FF.toInt() // 冰蓝
        for (i in 0 until MAX_COLORS) {
            paintsHi[i].color = palette[i]
            paintsLow[i].color = palette[i]
            paintsHi[i].alpha = (244f * brightness).toInt().coerceIn(0, 255)
            paintsLow[i].alpha = (116f * brightness).toInt().coerceIn(0, 255)
        }
        if (density != builtDensity || bursts.isEmpty()) {
            builtDensity = density
            bursts = buildShow(density)
        }
    }

    /** elapsedSeconds 从本次息屏/重播开始计时；snapshot=true 时固定取展示效果最好的一帧。 */
    fun draw(canvas: Canvas, w: Float, h: Float, elapsedSeconds: Float, snapshot: Boolean) {
        if (bursts.isEmpty() || w <= 0f || h <= 0f) return
        val stroke = (w / 1280f * 4.5f).coerceIn(2.5f, 7.5f) * sizeScale
        for (i in 0 until MAX_COLORS) {
            paintsHi[i].strokeWidth = stroke
            paintsLow[i].strokeWidth = stroke * 0.92f
            countsHi[i] = 0
            countsLow[i] = 0
        }
        val t = if (snapshot) 2.98f else {
            val m = elapsedSeconds % CYCLE_SECONDS
            if (m < 0f) m + CYCLE_SECONDS else m
        }

        for (b in bursts) {
            // 1) 升空：金色拖尾从屏幕底部加速上升
            if (t >= b.launch && t <= b.start + 0.02f) {
                addRocket(t, b, w, h)
            }
            val age = t - b.start
            if (age < 0f) continue
            // 2) 顶点闪光
            if (age < FLASH_SECONDS) {
                val f = age / FLASH_SECONDS
                flashPaint.color = palette[b.color.coerceIn(0, MAX_COLORS - 1)]
                flashPaint.alpha = ((1f - f) * 135f * brightness).toInt().coerceIn(0, 255)
                canvas.drawCircle(b.cx * w, b.cy * h, w * (0.022f + 0.085f * f), flashPaint)
            }
            if (age >= b.life) continue

            // 3) 爆裂 + 余烬
            val radiusPx = b.radius * w
            val gravityPx = b.gravity * w
            val life = b.life
            for (s in b.sparks) {
                val tau = age - s.delay
                if (tau <= 0f) continue
                val fade = 1f - tau / life
                if (fade <= 0f) continue
                val env = sqrt(fade)
                val tw = 0.78f + 0.22f * sin(s.phase + tau * 21f)
                val baseAlpha = (255f * env * s.bright * tw * brightness).toInt().coerceIn(0, 255)
                if (baseAlpha <= 3) continue

                val speedRadius = s.speed * radiusPx
                val tailStep = 1f / (s.tail + 1)
                for (k in 0 until s.tail) {
                    val tk = tau - k * 0.045f
                    if (tk <= 0f) break
                    val disp = tk * 2.3f / (1f + 1.32f * tk)
                    val x = b.cx * w + s.dx * speedRadius * disp
                    val y = b.cy * h + s.dy * speedRadius * disp + gravityPx * tk * tk
                    val a = (baseAlpha * (1f - k * tailStep)).toInt()
                    addPoint(s.color, a, x, y)
                }
            }
        }

        for (i in 0 until MAX_COLORS) {
            val nHi = countsHi[i]
            if (nHi > 0) canvas.drawPoints(buffersHi[i], 0, nHi * 2, paintsHi[i])
            val nLow = countsLow[i]
            if (nLow > 0) canvas.drawPoints(buffersLow[i], 0, nLow * 2, paintsLow[i])
        }
    }

    private fun addRocket(t: Float, b: Burst, w: Float, h: Float) {
        val lead = (b.start - b.launch).coerceAtLeast(0.05f)
        val q = ((t - b.launch) / lead).coerceIn(0f, 1f)
        val baseY = h * 0.99f
        val apexY = b.cy * h
        val launchX = b.launchX * w
        val apexX = b.cx * w
        val tail = 11
        for (k in 0 until tail) {
            val qk = (q - k * 0.018f).coerceAtLeast(0f)
            val ek = 1f - (1f - qk) * (1f - qk) * (1f - qk)
            val x = launchX + (apexX - launchX) * qk + sin(qk * 7f) * w * 0.006f
            val y = baseY + (apexY - baseY) * ek
            val a = ((238f * (1f - k.toFloat() / tail) * brightness).toInt()).coerceIn(0, 255)
            addPoint(0, a, x, y)
        }
        // 火箭最前端的亮点
        val ease = 1f - (1f - q) * (1f - q) * (1f - q)
        val hx = launchX + (apexX - launchX) * q + sin(q * 7f) * w * 0.006f
        val hy = baseY + (apexY - baseY) * ease
        addPoint(0, 255, hx, hy)
    }

    private fun addPoint(colorIdx: Int, alpha: Int, x: Float, y: Float) {
        if (alpha <= 2) return
        val c = colorIdx.coerceIn(0, MAX_COLORS - 1)
        val hi = alpha >= 128
        val arr = if (hi) buffersHi[c] else buffersLow[c]
        val idx = if (hi) countsHi[c] else countsLow[c]
        if (idx >= MAX_POINTS) return
        arr[idx * 2] = x
        arr[idx * 2 + 1] = y
        if (hi) countsHi[c] = idx + 1 else countsLow[c] = idx + 1
    }

    private fun buildShow(density: Int): Array<Burst> {
        val out = ArrayList<Burst>(SHOW.size)
        SHOW.forEachIndexed { index, spec ->
            val rnd = Random(0x5EED + index * 7919)
            val lead = 0.78f + ((index * 37) % 11) * 0.012f
            val launchX = (spec.cx + sin(index * 1.9f) * 0.075f).coerceIn(0.12f, 0.88f)
            val count = (density * spec.densityFactor).toInt().coerceIn(70, 420)
            val sparks = ArrayList<Spark>(count)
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
                            tail = 3,
                            phase = rnd.nextFloat() * TAU,
                            bright = 0.62f + 0.38f * ((z + 1f) * 0.5f),
                            color = if (accent) spec.color2 else spec.color,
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
                                tail = if (core) 2 else 2,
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
                            tail = 6,
                            phase = rnd.nextFloat() * TAU,
                            bright = 0.65f + 0.35f * rnd.nextFloat(),
                            color = if (accent) spec.color2 else spec.color,
                        ),
                    )
                }

                TYPE_CHRYS -> {
                    val rays = 64
                    repeat(count) { i ->
                        val a = (i % rays).toFloat() / rays * TAU + (rnd.nextFloat() - 0.5f) * 0.035f
                        val accent = rnd.nextFloat() < 0.22f
                        sparks.add(
                            Spark(
                                dx = cos(a),
                                dy = sin(a),
                                speed = 0.58f + 0.46f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.14f,
                                tail = 4,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.68f + 0.32f * rnd.nextFloat(),
                                color = if (accent) spec.color2 else spec.color,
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
                            tail = if (inner) 1 else 2,
                            phase = rnd.nextFloat() * TAU,
                            bright = if (inner) 0.55f + 0.25f * rnd.nextFloat()
                            else 0.82f + 0.18f * rnd.nextFloat(),
                            color = spec.color,
                        ),
                    )
                }

                TYPE_DOUBLE -> {
                    val half = (count / 2).coerceAtLeast(1)
                    // 外环（冷色）
                    repeat(count - half) { i ->
                        val a = i.toFloat() / (count - half) * TAU + (rnd.nextFloat() - 0.5f) * 0.055f
                        sparks.add(
                            Spark(
                                dx = cos(a),
                                dy = sin(a),
                                speed = 0.92f + 0.10f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.04f,
                                tail = 4,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.82f + 0.18f * rnd.nextFloat(),
                                color = spec.color,
                            ),
                        )
                    }
                    // 内环（用户色 / 暖色）
                    repeat(half) { i ->
                        val a = i.toFloat() / half * TAU + (rnd.nextFloat() - 0.5f) * 0.05f
                        sparks.add(
                            Spark(
                                dx = cos(a),
                                dy = sin(a),
                                speed = 0.42f + 0.07f * rnd.nextFloat(),
                                delay = rnd.nextFloat() * 0.04f,
                                tail = 2,
                                phase = rnd.nextFloat() * TAU,
                                bright = 0.72f + 0.22f * rnd.nextFloat(),
                                color = spec.color2,
                            ),
                        )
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
                ),
            )
        }
        return out.toTypedArray()
    }
}
