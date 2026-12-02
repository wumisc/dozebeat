package io.github.wumisc.liquidglass.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedCornerStyle
import io.github.wumisc.liquidglass.AuroraPalette
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** 导航栏的一项。 */
@Immutable
data class LiquidNavItem(
    val label: String,
    val icon: ImageVector? = null,
)

/** 导航栏的皮肤。默认是文档里的白玻璃；[aurora] 换成夜店配色。 */
@Immutable
data class LiquidNavStyle(
    val background: Color = Color.White,
    val tint: Color = Color.White.copy(alpha = 0.5f),
    val contentColor: Color = Color.Black.copy(alpha = 0.85f),
    val accent: Color = Color(0xFF0088FF),
    val barHeight: Dp = 56.dp,
    val cornerRadius: Dp = 28.dp,
    val blurRadius: Dp = 4.dp,
    val refractionHeight: Dp = 16.dp,
    val refractionAmount: Dp = 32.dp,
    val aurora: AuroraTint? = null,
    /** 连续圆角（G2）：true 时用 Shapes 的 Continuous 胶囊，圆角过渡更像 iOS。 */
    val continuousCorners: Boolean = true,
    /** 边缘高光；null 关闭。 */
    val highlight: Highlight? = Highlight.Default,
    /** 外阴影；null 关闭。 */
    val shadow: Shadow? = Shadow.Default,
    /** 内阴影；null 关闭。 */
    val innerShadow: InnerShadow? = InnerShadow.Default,
    /** 背景调色：亮度 / 对比度 / 饱和度，顺序在 blur 之前。 */
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1.5f,
) {
    companion object {
        /** 文档 Get started 里的基础玻璃条。 */
        val Default = LiquidNavStyle()

        /** 夜店皮肤：深底、霓虹渐变指示器、棱镜边。 */
        fun neon(palette: AuroraPalette = AuroraPalette.fromHue(300f)) = LiquidNavStyle(
            background = Color(0xFF0B0714),
            tint = Color(0x5C0B0714),
            contentColor = Color.White,
            accent = palette.neon,
            aurora = AuroraTint(palette),
        )
    }
}

/** 夜店皮肤的渐变与光晕参数。 */
@Immutable
data class AuroraTint(
    val palette: AuroraPalette,
    val sweepSeconds: Int = 4,
)

/**
 * 以 [kyant.gitbook.io/backdrop](https://kyant.gitbook.io/backdrop) 的
 * Glass Bottom Bar / Interactive Glass Bottom Bar 为底子写的导航栏接口。
 *
 * 玻璃用 `drawBackdrop`：`vibrancy() + blur() + lens()`，按压放大放在
 * `layerBlock` 里，所以**内容缩放、背景不缩放**（文档第 2 步专门讲了这个坑）。
 *
 * 指示器不再是「换一个高亮色」，而是一颗会被阻尼动画拖着走的玻璃胶囊：
 * 位置 * 宽度都从 `selectedAnim.value` 插值，拖到两格之间时被拉长。
 *
 * ```kotlin
 * LiquidGlassNavScaffold(
 *     items = listOf(LiquidNavItem("首页", Icons.Home), LiquidNavItem("功能", Icons.Build)),
 *     selectedIndex = page,
 *     onSelected = { page = it },
 *     style = LiquidNavStyle.neon(),
 * ) { PageContent(page) }
 * ```
 *
 * 手势：整条栏上左右拖即跟手（内部按栏宽归一化），抬手吸附到最近一格并回调。
 * 整屏任意位置拖动的 `dispatchTouchEvent` 适配器后续单独加，这一版只做栏内拖拽。
 */
@Composable
fun LiquidGlassNavScaffold(
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    style: LiquidNavStyle = LiquidNavStyle.Default,
    bottomPadding: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    if (items.isEmpty()) return
    // 文档标准写法：backdrop 层先铺底色、再画内容，玻璃采样的是「背景 + 内容」
    val backdrop = rememberLayerBackdrop {
        drawRect(style.background)
        drawContent()
    }
    val barWidth = (80.dp * items.size).coerceAtMost(360.dp)

    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) { content() }
        LiquidGlassNavBar(
            items = items,
            selectedIndex = selectedIndex,
            onSelected = onSelected,
            backdrop = backdrop,
            style = style,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomPadding)
                .width(barWidth),
        )
    }
}

/**
 * 只要栏、不要脚手架时的入口。`backdrop` 必须包含页面内容，否则玻璃没有可折射的东西。
 */
@Composable
fun LiquidGlassNavBar(
    items: List<LiquidNavItem>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    style: LiquidNavStyle = LiquidNavStyle.Default,
) {
    if (items.isEmpty()) return
    val density = LocalDensity.current
    val shape: androidx.compose.ui.graphics.Shape =
        if (style.continuousCorners) Capsule(RoundedCornerStyle.Continuous)
        else RoundedCornerShape(style.cornerRadius)
    val springSpec = spring(1f, 1000f, 0.001f)

    val selectedAnim = remember { Animatable(selectedIndex.toFloat()) }
    val pressAnim = remember { Animatable(0f) }
    val animationScope = androidx.compose.runtime.rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }

    // 外部切页：只在没拖拽时吸附，拖拽中由手指驱动，避免两个来源抢同一个值
    LaunchedEffect(selectedIndex) {
        if (!dragging) selectedAnim.animateTo(selectedIndex.toFloat(), springSpec)
    }

    val sweep by rememberInfiniteTransition(label = "aurora-sweep").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = (style.aurora?.sweepSeconds ?: 4) * 1000,
                easing = LinearEasing,
            ),
        ),
        label = "sweep",
    )

    BoxWithConstraints(modifier.height(style.barHeight)) {
        val tabWidthPx = constraints.maxWidth.toFloat() / items.size
        val barHeightPx = constraints.maxHeight.toFloat()
        val inset = with(density) { 4.dp.toPx() }
        val capsuleWidthPx = tabWidthPx - inset * 2
        val maxIndex = (items.size - 1).coerceAtLeast(1)

        // 拖动：在栏上横向拖，进度按栏宽归一化；每帧给弹簧一个新目标，得到阻尼跟手
        val dragModifier = Modifier.pointerInput(items.size, tabWidthPx) {
            val slop = with(density) { 8.dp.toPx() }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val base = selectedAnim.value
                var tracking = false
                var dx = 0f
                var dy = 0f
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    dx = c.position.x - down.position.x
                    dy = c.position.y - down.position.y
                    if (!tracking && abs(dx) > slop && abs(dx) > abs(dy) * 1.5f) {
                        tracking = true
                        dragging = true
                        animationScope.launch { pressAnim.animateTo(1f, spring(0.7f, 300f, 0.001f)) }
                    }
                    if (tracking) {
                        c.consume()
                        val target = (base - dx / tabWidthPx).coerceIn(0f, maxIndex.toFloat())
                        animationScope.launch { selectedAnim.animateTo(target, springSpec) }
                    }
                    if (c.changedToUpIgnoreConsumed()) break
                }
                animationScope.launch { pressAnim.animateTo(0f, spring(0.7f, 300f, 0.001f)) }
                if (tracking) {
                    val target = selectedAnim.value.roundToInt().coerceIn(0, items.lastIndex)
                    animationScope.launch { selectedAnim.animateTo(target.toFloat(), springSpec) }
                    onSelected(target)
                }
                dragging = false
            }
        }

        // 指示器：玻璃胶囊 + 夜店渐变；位置与宽度都从动画值插值（跨格被拉长）
        Box(
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset(
                    ((selectedAnim.value * tabWidthPx) + inset).roundToInt(),
                    inset.roundToInt(),
                ) }
                .width(with(density) { capsuleWidthPx.toDp() })
                .height(with(density) { (barHeightPx - inset * 2).toDp() })
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        colorControls(
                            brightness = style.brightness,
                            contrast = style.contrast,
                            saturation = style.saturation,
                        )
                        blur(with(density) { style.blurRadius.toPx() })
                        lens(
                            refractionHeight = with(density) { style.refractionHeight.toPx() },
                            refractionAmount = with(density) { style.refractionAmount.toPx() },
                            depthEffect = true,
                            chromaticAberration = style.aurora != null,
                        )
                    },
                    highlight = { style.highlight },
                    shadow = { style.shadow },
                    innerShadow = { style.innerShadow },
                    layerBlock = {
                        val scale = lerp(1f, 1f + (16.dp.toPx() / size.width), pressAnim.value)
                        scaleX = scale
                        scaleY = scale
                    },
                    onDrawSurface = {
                        val aurora = style.aurora
                        if (aurora == null) {
                            drawRect(style.tint)
                        } else {
                            val p = aurora.palette
                            val shift = sweep * 2f * 3.1415f
                            val x0 = size.width * (0.5f + 0.5f * kotlin.math.cos(shift)) - size.width * 0.5f
                            drawRect(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        p.neon.copy(alpha = 0.42f),
                                        p.neonAlt.copy(alpha = 0.38f),
                                        p.hot.copy(alpha = 0.30f),
                                    ),
                                    startX = x0,
                                    endX = x0 + size.width,
                                ),
                            )
                            drawRect(Color.White.copy(alpha = 0.10f))
                        }
                    },
                )
                .clip(shape)
        )

        // tab 内容：点击直接驱动同一颗胶囊；按压时整条按透一点
        Row(
            Modifier
                .fillMaxSize()
                .then(dragModifier),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { idx, item ->
                TabCell(
                    item = item,
                    style = style,
                    selected = idx == selectedIndex,
                    onClick = {
                        animationScope.launch { selectedAnim.animateTo(idx.toFloat(), springSpec) }
                        onSelected(idx)
                    },
                )
            }
        }
    }
}

@Composable
private fun RowScope.TabCell(
    item: LiquidNavItem,
    style: LiquidNavStyle,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .weight(1f)
            .height(style.barHeight)
            .clip(RoundedCornerShape(style.cornerRadius))
            .clickable(interactionSource = null, indication = null, onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item.icon?.let {
            Icon(
                it,
                contentDescription = item.label,
                tint = style.contentColor,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            item.label,
            style = TextStyle(color = style.contentColor, fontSize = 12.sp),
            maxLines = 1,
        )
    }
}
