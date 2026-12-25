package io.github.wumisc.dozebeat.effect

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 经典粒子特效点云（局部坐标：x 右、y 上、z 朝向观众，范围约 -1..1）。
 * AodEffectView 每帧做 3D 旋转/投影，呈现可旋转的 3D 玫瑰、爱心、银河、烟花、星球。
 */
object ShapePresets {
    const val ROSE = "rose"
    const val HEART = "heart"
    const val GALAXY = "galaxy"
    const val FIREWORKS = "fireworks"
    const val PLANET = "planet"

    val keys = listOf(ROSE, HEART, GALAXY, FIREWORKS, PLANET)

    fun label(key: String): String = when (key) {
        ROSE -> "3D 玫瑰"
        HEART -> "3D 爱心"
        GALAXY -> "旋转银河"
        FIREWORKS -> "粒子烟花"
        PLANET -> "3D 星球"
        else -> ""
    }

    fun build(key: String, count: Int): List<FloatArray> {
        val n = count.coerceIn(420, 1300)
        val rnd = Random(key.hashCode() * 31 + 17)
        return when (key) {
            ROSE -> rose(n, rnd)
            HEART -> heart(n, rnd)
            GALAXY -> galaxy(n, rnd)
            FIREWORKS -> fireworks(n, rnd)
            PLANET -> planet(n, rnd)
            else -> emptyList()
        }
    }

    /** 多层花瓣（黄金角螺旋排布 + 上翘花杯）+ 花茎 + 叶片 */
    private fun rose(n: Int, rnd: Random): List<FloatArray> {
        val out = ArrayList<FloatArray>(n)
        val petals = 22
        val petalPts = (n * 0.80f).toInt()
        val stemPts = (n * 0.11f).toInt()
        val leafPts = n - petalPts - stemPts
        repeat(petalPts) {
            val p = rnd.nextInt(petals)
            val f = p / (petals - 1f) // 0 内层花心 → 1 外层展开
            val phi = p * 2.399963f
            val s = rnd.nextFloat().pow(0.82f)
            val w = rnd.nextFloat() * 2f - 1f
            val radialLen = 0.16f + 0.78f * f
            val height = 0.92f - 0.30f * f
            val r = s * radialLen
            val hw = 0.30f * sin(PI * s).toFloat().pow(0.62f) * (0.45f + 0.55f * f)
            val off = w * hw
            val cup = 0.20f * w * w * s
            val y = -0.28f + s * height * 0.72f + cup + (rnd.nextFloat() - 0.5f) * 0.03f
            val x = cos(phi) * r + (-sin(phi)) * off
            val z = sin(phi) * r + cos(phi) * off
            out.add(floatArrayOf(x, y, z + 0.12f * (rnd.nextFloat() - 0.5f)))
        }
        repeat(stemPts) {
            val s = rnd.nextFloat()
            val y = -0.28f - s * 1.02f
            val x = 0.05f * sin(s * 3.1f) + (rnd.nextFloat() - 0.5f) * 0.045f
            val z = (rnd.nextFloat() - 0.5f) * 0.045f
            out.add(floatArrayOf(x, y, z))
        }
        repeat(leafPts) {
            val side = if (rnd.nextBoolean()) 1f else -1f
            val s = rnd.nextFloat()
            val w = rnd.nextFloat() * 2f - 1f
            val x = side * (0.08f + s * 0.56f)
            val y = -0.94f + s * 0.10f + w * 0.15f * sin(PI * s).toFloat() - s * s * 0.14f
            val z = 0.16f * side * s + 0.05f * w
            out.add(floatArrayOf(x, y, z))
        }
        return out
    }

    /** 经典心形曲线 + 深度缩放，形成可旋转的立体爱心 */
    private fun heart(n: Int, rnd: Random): List<FloatArray> {
        val out = ArrayList<FloatArray>(n)
        repeat(n) {
            val u = rnd.nextFloat() * 2f * PI.toFloat()
            val su = sin(u)
            val cu = cos(u)
            val hx = 16f * su * su * su
            val hy = 13f * cu - 5f * cos(2f * u) - 2f * cos(3f * u) - cos(4f * u)
            val depth = rnd.nextFloat() * 2f - 1f
            val phi = depth * (PI.toFloat() * 0.5f)
            val z = sin(phi) * 0.46f
            val scale = cos(phi).coerceAtLeast(0.02f)
            val x = (hx / 17f) * scale
            val y = ((hy - 1.2f) / 17f) * scale
            out.add(floatArrayOf(x, y, z))
        }
        return out
    }

    /** 三旋臂星系盘 + 中心核球，绕轴旋转 */
    private fun galaxy(n: Int, rnd: Random): List<FloatArray> {
        val out = ArrayList<FloatArray>(n)
        val core = (n * 0.18f).toInt()
        repeat(core) {
            val t = rnd.nextFloat().pow(2.2f)
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = 0.03f + t * 0.28f
            val x = cos(a) * r
            val z = sin(a) * r
            val y = (rnd.nextFloat() - 0.5f) * (0.34f * (1f - t) + 0.06f)
            out.add(floatArrayOf(x, y, z))
        }
        repeat(n - core) {
            val arm = rnd.nextInt(3)
            val t = rnd.nextFloat().pow(0.62f)
            val jitter = (rnd.nextFloat() - 0.5f) * 0.42f * (0.4f + t)
            val angle = t * 5.4f + arm * (2f * PI.toFloat() / 3f) + jitter
            val r = 0.12f + t * 0.92f
            val x = cos(angle) * r
            val z = sin(angle) * r
            val y = (rnd.nextFloat() - 0.5f) * (0.16f * (1f - t * 0.55f)) - 0.10f * t * t
            out.add(floatArrayOf(x, y, z))
        }
        return out
    }

    /** 三组球形烟花：球壳 + 径向尾迹，整体呼吸膨胀 */
    private fun fireworks(n: Int, rnd: Random): List<FloatArray> {
        val out = ArrayList<FloatArray>(n)
        val centers = arrayOf(
            floatArrayOf(-0.55f, 0.18f, 0.05f),
            floatArrayOf(0.52f, 0.30f, -0.05f),
            floatArrayOf(0.02f, -0.32f, 0.10f),
        )
        repeat(n) {
            val c = centers[rnd.nextInt(centers.size)]
            val theta = acos((1f - 2f * rnd.nextFloat()).coerceIn(-1f, 1f))
            val phi = rnd.nextFloat() * 2f * PI.toFloat()
            val tail = rnd.nextFloat()
            val radius = (0.16f + 0.34f * sqrt(rnd.nextFloat())) * (0.72f + 0.28f * tail)
            val dx = sin(theta) * cos(phi)
            val dy = cos(theta)
            val dz = sin(theta) * sin(phi)
            out.add(floatArrayOf(c[0] + dx * radius, c[1] + dy * radius * 0.88f, c[2] + dz * radius))
        }
        return out
    }

    /** 行星球体 + 倾斜星环 */
    private fun planet(n: Int, rnd: Random): List<FloatArray> {
        val out = ArrayList<FloatArray>(n)
        val ringPts = (n * 0.38f).toInt()
        val tilt = 0.52f
        val ct = cos(tilt)
        val st = sin(tilt)
        repeat(n - ringPts) {
            val theta = acos((1f - 2f * rnd.nextFloat()).coerceIn(-1f, 1f))
            val phi = rnd.nextFloat() * 2f * PI.toFloat()
            val r = 0.54f + (rnd.nextFloat() - 0.5f) * 0.02f
            val x = r * sin(theta) * cos(phi)
            val y = r * cos(theta)
            val z = r * sin(theta) * sin(phi)
            out.add(floatArrayOf(x, y, z))
        }
        repeat(ringPts) {
            val a = rnd.nextFloat() * 2f * PI.toFloat()
            val r = 1.00f + 0.62f * rnd.nextFloat().pow(0.8f)
            val rx = cos(a) * r
            val rz = sin(a) * r
            val ry = 0f
            // 绕 X 轴倾斜星环
            val y = ry * ct - rz * st
            val z = ry * st + rz * ct
            out.add(floatArrayOf(rx, y - 0.05f, z))
        }
        return out
    }
}
