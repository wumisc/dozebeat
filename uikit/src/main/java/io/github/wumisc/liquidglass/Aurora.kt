package io.github.wumisc.liquidglass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

/**
 * 给液态玻璃导航栏用的「夜店」配色。由一个 hue 推出一整套邻近色：
 * 主霓虹、偏移 62° 的副霓虹、偏移 188° 的金色和反方向的暖色高光。
 *
 * 不想自己算色时直接用 [fromHue]；想接自家设计系统时直接构造并传进
 * [AuroraGlassNavBar] 的 `palette`，所有光晕 / 胶囊 / 火花都只读这一组颜色。
 */
@Immutable
data class AuroraPalette(
    val neon: Color,
    val neonAlt: Color,
    val gold: Color,
    val hot: Color,
    val ink: Color = Color.White,
) {
    companion object {
        fun fromHue(hue: Float): AuroraPalette {
            val h = normalizeHue(hue)
            return AuroraPalette(
                neon = Color.hsv(h, 0.92f, 1f),
                neonAlt = Color.hsv(normalizeHue(h + 62f), 0.88f, 1f),
                gold = Color.hsv(normalizeHue(h + 188f), 0.78f, 1f),
                hot = Color.hsv(normalizeHue(h - 40f), 0.95f, 1f),
            )
        }

        private fun normalizeHue(hue: Float): Float {
            val h = hue % 360f
            return if (h < 0f) h + 360f else h
        }
    }
}

/**
 * Aurora 皮肤的固定尺寸。玻璃物理参数单独放在 [Glass] 里，想调厚薄就
 * `AuroraDefaults.Glass.copy(blurRadius = 34.dp)`，其他比例不会跟着坏。
 */
object AuroraDefaults {
    /** 66dp 玻璃条 + 上方 42dp 光晕空间。 */
    val Height: Dp = 66.dp
    val AuraSpace: Dp = 42.dp
    val OuterHeight: Dp = Height + AuraSpace
    val HorizontalPadding: Dp = 18.dp
    val CapsuleInset: Dp = 10.dp
    val CapsuleHeight: Dp = 50.dp

    /** 重玻璃：真实背景模糊 30dp、边缘折射 26/24dp、色散 0.62。 */
    val Glass: GlassStyle = GlassStyle.Heavy.copy(
        tint = Color(0x5C0B0714),
        contentColor = Color.White,
        indicatorColor = Color.Transparent,
        cornerRadius = 33.dp,
        height = Height,
        horizontalPadding = 0.dp,
        blurRadius = 30.dp,
        refractionHeight = 26.dp,
        refractionAmount = 24.dp,
        chromaticAberration = 0.62f,
    )
}

private val AuroraCapsuleShape = RoundedCornerShape(24.dp)

/**
 * 夜店风液态玻璃导航栏。
 *
 * 玻璃底仍然走 [LiquidGlassSurface]：真实背景模糊、圆角折射、边缘色散，AGSL 不可用时
 * 自动退化为半透明实底。在它之上叠五层现场感：
 *
 * 1. **霓虹光晕**：栏后三层错位径向光，颜色来自 [AuroraPalette]，亮度跟 [pulse] 与呼吸相位；
 * 2. **液态能量胶囊**：四段霓虹横向渐变 + 镜面高光 + 能量核心，随 [pulse] 轻微呼吸；
 * 3. **棱镜边框**：旋转 sweep 渐变，青 / 紫 / 金沿边缘流动；
 * 4. **周期扫光**：每 3.8 秒扫过一道 Screen 混合高光；
 * 5. **选中火花**：选中图标背后光斑 + 三颗绕行粒子，图标 spring 放大上移。
 *
 * 这个组件刻意不复用 [GlassStyle] 的指示器：Aurora 的胶囊是自绘的，不用库里的白色高亮块。
 *
 * ```kotlin
 * AuroraGlassNavBar(
 *     items = listOf(NavItem(Icons.Home, "首页"), NavItem(Icons.Build, "功能")),
 *     selectedIndex = page,
 *     onItemSelected = { scope.launch { pager.animateScrollToPage(it) } },
 *     palette = AuroraPalette.fromHue(live.hue),
 *     pulse = live.pulse,
 *     scrollProgress = { pager.currentPage + pager.currentPageOffsetFraction },
 * )
 * ```
 *
 * @param items 导航项；为空时不渲染
 * @param selectedIndex 当前选中下标，会夹到合法范围
 * @param onItemSelected 点击 tab 回调
 * @param modifier 外层修饰符；默认撑满宽度，横向留白由 [AuroraDefaults.HorizontalPadding] 控制
 * @param palette 夜店配色，默认紫红
 * @param pulse 0f..1f 的节拍强度，宿主可接音频能量；0 时仍有缓慢呼吸
 * @param scrollProgress 连续页进度（0f..lastIndex）。传了以后胶囊 1:1 跟手；
 *   不传则按 [selectedIndex] 做 spring 滑动
 * @param burnInProtect 是否启用 OLED 防烧屏微移
 * @param microMoveIntervalMs 微移周期
 * @param backdrop 背景采集层；同页多块玻璃可共用一个
 * @param labels 是否显示文字；只要图标时传 false
 * @param tabContent 完全接管 tab 内容（图标 / 文字 / 角标都可自定义）
 */
@Composable
fun AuroraGlassNavBar(
    items: List<NavItem>,
    selectedIndex: Int,
    onItemSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    palette: AuroraPalette = AuroraPalette.fromHue(300f),
    pulse: Float = 0f,
    scrollProgress: (() -> Float)? = null,
    burnInProtect: Boolean = true,
    microMoveIntervalMs: Long = 45_000L,
    backdrop: LayerBackdrop = rememberLayerBackdrop(),
    labels: Boolean = true,
    tabContent: (@Composable BoxScope.(index: Int, item: NavItem, selected: Boolean) -> Unit)? = null,
) {
    if (items.isEmpty()) return
    val safeIndex = selectedIndex.coerceIn(0, items.lastIndex)
    val density = LocalDensity.current
    val accent = palette
    val energy = pulse.coerceIn(0f, 1f)

    val rawProgress = (scrollProgress?.invoke() ?: safeIndex.toFloat())
        .coerceIn(0f, items.lastIndex.toFloat())
    val smoothProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f),
        label = "auroraProgress",
    )
    val progress = if (scrollProgress != null) rawProgress else smoothProgress
    val focus = progress.roundToInt().coerceIn(0, items.lastIndex)

    // 一条 9 秒主时钟派生所有周期：扫光 3.8s、棱镜 9s、呼吸 2.4s、火花 3s。
    // 只用一个 InfiniteTransition，避免四条动画各自驱动一次重组。
    val phase by rememberInfiniteTransition(label = "auroraPhase").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9_000, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val shimmer = (phase * 9f / 3.8f) % 1f
    val spin = phase * 360f
    val breathe = (sin(phase * 2.0f * Math.PI.toFloat() * 3.75f - Math.PI.toFloat() / 2f) + 1f) / 2f
    val orbit = phase * 2.0f * Math.PI.toFloat() * 3f

    val burnOffset = rememberBurnInOffset(burnInProtect, microMoveIntervalMs)
    val barShape = RoundedCornerShape(AuroraDefaults.Glass.cornerRadius)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(AuroraDefaults.OuterHeight)
            .offset { IntOffset(0, burnOffset.roundToPx()) }
            .padding(horizontal = AuroraDefaults.HorizontalPadding),
    ) {
        // ---- 栏后霓虹光晕：三层错位径向光，随节拍呼吸 ----
        Canvas(Modifier.fillMaxSize()) {
            val barH = AuroraDefaults.Height.toPx()
            val cy = size.height - barH / 2f
            val cx = size.width * ((progress + 0.5f) / items.size)
            val boost = (0.55f + 0.45f * energy + 0.15f * breathe).coerceAtMost(1.2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.neon.copy(alpha = 0.34f * boost), accent.neon.copy(alpha = 0f)),
                    center = Offset(cx, cy),
                    radius = size.width * 0.42f,
                ),
                radius = size.width * 0.42f,
                center = Offset(cx, cy),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.neonAlt.copy(alpha = 0.22f * boost), accent.neonAlt.copy(alpha = 0f)),
                    center = Offset(size.width * 0.76f, cy + 8.dp.toPx()),
                    radius = size.width * 0.36f,
                ),
                radius = size.width * 0.36f,
                center = Offset(size.width * 0.76f, cy + 8.dp.toPx()),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(accent.gold.copy(alpha = 0.14f * boost), accent.gold.copy(alpha = 0f)),
                    center = Offset(size.width * 0.2f, cy - 4.dp.toPx()),
                    radius = size.width * 0.30f,
                ),
                radius = size.width * 0.30f,
                center = Offset(size.width * 0.2f, cy - 4.dp.toPx()),
            )
            // 贴底反射光：让玻璃像悬在一条霓虹灯带上
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(
                        accent.neon.copy(alpha = 0f),
                        accent.neon.copy(alpha = 0.10f * boost),
                        accent.neon.copy(alpha = 0f),
                    ),
                    startY = size.height - barH - 18.dp.toPx(),
                    endY = size.height,
                ),
                topLeft = Offset(0f, size.height - barH - 18.dp.toPx()),
                size = Size(size.width, barH + 18.dp.toPx()),
                blendMode = BlendMode.Screen,
            )
        }

        LiquidGlassSurface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(AuroraDefaults.Height)
                .graphicsLayer {
                    // 低音鼓点：整条玻璃极轻微呼吸，不抢内容
                    val s = 1f + 0.012f * energy
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 1f)
                },
            style = AuroraDefaults.Glass,
            backdrop = backdrop,
            shape = barShape,
            contentPadding = PaddingValues(0.dp),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val itemWidth = maxWidth / items.size
                val itemWidthPx = with(density) { itemWidth.toPx() }
                val insetPx = with(density) { AuroraDefaults.CapsuleInset.toPx() }
                val baseWidthPx = (itemWidthPx - insetPx * 2f).coerceAtLeast(0f)
                val targetPx = progress * itemWidthPx + insetPx
                // 拖动 / 点击动画中途按“离整页多远”给一点拉伸，落页收拢。
                val journey = abs(progress - progress.roundToInt()) * 2f
                val stretch = baseWidthPx * 0.22f * journey
                val capsuleWidthPx = baseWidthPx + stretch
                val capsuleX = targetPx - stretch / 2f

                // ---- 液态能量胶囊 ----
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset(capsuleX.roundToInt(), 0) }
                        .width(with(density) { capsuleWidthPx.toDp() })
                        .height(AuroraDefaults.CapsuleHeight)
                        .graphicsLayer {
                            scaleY = 1f + 0.055f * energy
                            transformOrigin = TransformOrigin(0.5f, 0.5f)
                        }
                        .shadow(
                            elevation = 16.dp,
                            shape = AuroraCapsuleShape,
                            ambientColor = accent.neon,
                            spotColor = accent.neonAlt,
                        )
                        .clip(AuroraCapsuleShape)
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    accent.hot.copy(alpha = 0.68f),
                                    accent.neon.copy(alpha = 0.58f),
                                    accent.neonAlt.copy(alpha = 0.62f),
                                    accent.gold.copy(alpha = 0.42f),
                                ),
                            )
                        )
                        .border(
                            1.dp,
                            Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.75f), Color.White.copy(alpha = 0.12f)),
                            ),
                            AuroraCapsuleShape,
                        ),
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        // 顶部镜面高光
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0f)),
                                endY = size.height * 0.55f,
                            ),
                            cornerRadius = CornerRadius(size.height / 2f),
                            size = Size(size.width, size.height * 0.55f),
                            blendMode = BlendMode.Screen,
                        )
                        // 能量核心：跟着鼓点点亮
                        val r = size.height * (0.14f + 0.10f * energy)
                        drawCircle(
                            brush = Brush.radialGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.85f),
                                    accent.neon.copy(alpha = 0.35f),
                                    accent.neon.copy(alpha = 0f),
                                ),
                                center = Offset(size.width / 2f, size.height / 2f),
                                radius = r,
                            ),
                            radius = r,
                            center = Offset(size.width / 2f, size.height / 2f),
                            blendMode = BlendMode.Screen,
                        )
                    }
                }

                // ---- 周期扫光 ----
                Canvas(Modifier.fillMaxSize()) {
                    val x = (shimmer * 1.8f - 0.4f) * size.width
                    val half = 90.dp.toPx()
                    drawRect(
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0f),
                                Color.White.copy(alpha = 0.14f),
                                Color.White.copy(alpha = 0f),
                            ),
                            start = Offset(x - half, 0f),
                            end = Offset(x + half, size.height),
                        ),
                        blendMode = BlendMode.Screen,
                    )
                }

                // ---- 图标 + 文字 ----
                Row(Modifier.fillMaxSize()) {
                    items.forEachIndexed { index, item ->
                        val selected = index == focus
                        val scale by animateFloatAsState(
                            targetValue = if (selected) 1.10f else 1f,
                            animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
                            label = "auroraScale$index",
                        )
                        val lift by animateFloatAsState(
                            targetValue = if (selected) -2f else 0f,
                            animationSpec = spring(dampingRatio = 0.7f, stiffness = 400f),
                            label = "auroraLift$index",
                        )
                        val labelColor by animateColorAsState(
                            targetValue = if (selected) accent.ink else accent.ink.copy(alpha = 0.55f),
                            label = "auroraLabel$index",
                        )

                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .semantics(mergeDescendants = true) {
                                    contentDescription = item.label
                                    role = Role.Tab
                                    this.selected = selected
                                }
                                .clickable { onItemSelected(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (tabContent != null) {
                                tabContent(index, item, selected)
                            } else {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationY = lift
                                    },
                                ) {
                                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                                        if (selected) {
                                            // 图标背后的霓虹光斑
                                            Canvas(Modifier.fillMaxSize()) {
                                                drawCircle(
                                                    brush = Brush.radialGradient(
                                                        listOf(
                                                            accent.neon.copy(alpha = 0.42f + 0.30f * energy),
                                                            accent.neon.copy(alpha = 0f),
                                                        ),
                                                        center = center,
                                                        radius = size.minDimension / 2f,
                                                    ),
                                                    radius = size.minDimension / 2f,
                                                )
                                                // 三颗绕行火花
                                                val t = orbit + index * 1.7f
                                                repeat(3) { k ->
                                                    val a = t * 1.6f + k * 2.094f
                                                    val px = center.x + cos(a) * size.minDimension * 0.36f
                                                    val py = center.y + sin(a) * size.minDimension * 0.36f
                                                    drawCircle(
                                                        color = if (k % 2 == 0) {
                                                            Color.White.copy(alpha = 0.55f + 0.35f * energy)
                                                        } else {
                                                            accent.neonAlt.copy(alpha = 0.55f + 0.35f * energy)
                                                        },
                                                        radius = 1.6.dp.toPx() * (0.7f + 0.5f * energy),
                                                        center = Offset(px, py),
                                                    )
                                                }
                                            }
                                        }
                                        Icon(
                                            imageVector = item.icon,
                                            contentDescription = null,
                                            tint = if (selected) accent.ink else accent.ink.copy(alpha = 0.62f),
                                            modifier = Modifier.size(20.dp),
                                        )
                                        item.badge?.let {
                                            AuroraBadge(
                                                text = it,
                                                color = item.badgeColor ?: accent.neonAlt,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .offset(x = 6.dp, y = (-4).dp),
                                            )
                                        }
                                    }
                                    if (labels) {
                                        Spacer(Modifier.height(2.dp))
                                        val textStyle = if (selected) {
                                            TextStyle(
                                                brush = Brush.horizontalGradient(
                                                    listOf(accent.ink, accent.neon, accent.ink),
                                                ),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 0.8.sp,
                                            )
                                        } else {
                                            TextStyle(
                                                color = labelColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                letterSpacing = 0.8.sp,
                                            )
                                        }
                                        Text(text = item.label, style = textStyle, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }

                // ---- 棱镜边框：画在最上层，但不拦截点击 ----
                Canvas(Modifier.fillMaxSize()) {
                    rotate(spin) {
                        drawRoundRect(
                            brush = Brush.sweepGradient(
                                colors = listOf(
                                    accent.neon.copy(alpha = 0.85f),
                                    accent.neon.copy(alpha = 0f),
                                    accent.neonAlt.copy(alpha = 0.85f),
                                    accent.neonAlt.copy(alpha = 0f),
                                    accent.gold.copy(alpha = 0.70f),
                                    accent.gold.copy(alpha = 0f),
                                    accent.neon.copy(alpha = 0.85f),
                                ),
                                center = Offset(size.width / 2f, size.height / 2f),
                            ),
                            cornerRadius = CornerRadius(AuroraDefaults.Glass.cornerRadius.toPx()),
                            style = Stroke(width = 1.2.dp.toPx()),
                        )
                    }
                    // 外侧一圈很淡的辉光
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                accent.neon.copy(alpha = 0.18f),
                                accent.neon.copy(alpha = 0f),
                                accent.neonAlt.copy(alpha = 0.16f),
                            ),
                        ),
                        cornerRadius = CornerRadius(AuroraDefaults.Glass.cornerRadius.toPx()),
                        style = Stroke(width = 5.dp.toPx()),
                        blendMode = BlendMode.Screen,
                    )
                }
            }
        }
    }
}

/**
 * 「页面 + Aurora 导航栏」的整体件，交互约定与 [LiquidGlassPagerNavBar] 一致：
 * 左右滑页时胶囊贴手，点 tab 时页面滚过去。
 */
@Composable
fun AuroraGlassPagerNavBar(
    items: List<NavItem>,
    state: PagerState,
    modifier: Modifier = Modifier,
    palette: AuroraPalette = AuroraPalette.fromHue(300f),
    pulse: Float = 0f,
    burnInProtect: Boolean = true,
    navBottomPadding: Dp = 16.dp,
    labels: Boolean = true,
    page: @Composable (index: Int) -> Unit,
) {
    if (items.isEmpty()) return
    val pageInset = navBottomPadding + AuroraDefaults.OuterHeight
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxSize()) {
        HorizontalPager(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = pageInset),
        ) { index ->
            page(index)
        }
        AuroraGlassNavBar(
            items = items,
            selectedIndex = state.currentPage.coerceIn(0, items.lastIndex),
            onItemSelected = { index ->
                scope.launch { state.animateScrollToPage(index) }
            },
            palette = palette,
            pulse = pulse,
            burnInProtect = burnInProtect,
            scrollProgress = { state.currentPage + state.currentPageOffsetFraction },
            labels = labels,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = navBottomPadding),
        )
    }
}

/** 角标：Aurora 自己的小圆点，比图标小一号，不抢光效。 */
@Composable
private fun AuroraBadge(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(14.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(color.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = Color.White, fontSize = 9.sp, maxLines = 1)
    }
}
