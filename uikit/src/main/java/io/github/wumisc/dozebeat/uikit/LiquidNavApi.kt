package io.github.wumisc.dozebeat.uikit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import io.github.wumisc.liquidglass.AuroraGlassPagerNavBar
import io.github.wumisc.liquidglass.AuroraPalette
import io.github.wumisc.liquidglass.NavItem
import io.github.wumisc.liquidglass.nav.LiquidGlassNavBar
import io.github.wumisc.liquidglass.nav.LiquidNavItem
import io.github.wumisc.liquidglass.nav.LiquidNavStyle
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 通用液态导航栏接口层。
 *
 * 底层两套皮肤直接来自 liquid-glass-navbar / RGBBeat：
 *  - [LiquidNavSkin.Plain] / [LiquidNavSkin.Neon]：LiquidGlassNavBar（可选夜店渐变胶囊）；
 *  - [LiquidNavSkin.Aurora]：RGBBeat 在用的 Aurora 皮肤（霓虹光晕 + 棱镜边 + 扫光 + 火花）。
 *
 * 这一层的价值是把"页面"和"皮肤"从宿主里解耦：
 * 任何 App 只要给出 [LiquidNavPage] 列表，就能得到同一条栏，不用关心 backdrop、
 * pager、测量、烧屏微移这些细节。宿主也可以只取 [LiquidNavController] 自己画。
 */

/** 一个导航页：稳定 id + 文案 + 图标。id 用于持久化选中页，不随文案变化。 */
@Immutable
data class LiquidNavPage(
    val id: String,
    val label: String,
    val icon: ImageVector,
)

/** 皮肤选择。宿主只选皮肤，不碰玻璃参数；需要定制时传 [custom]。 */
@Immutable
sealed interface LiquidNavSkin {
    /** 白玻璃 + 深色图标，浅色界面用。 */
    @Immutable
    data object Plain : LiquidNavSkin

    /** 夜店渐变胶囊 + 霓虹描边，深色界面用。 */
    @Immutable
    data object Neon : LiquidNavSkin

    /** RGBBeat 的 Aurora 皮肤：霓虹光晕 / 棱镜边框 / 扫光 / 选中火花。 */
    @Immutable
    data class Aurora(
        val palette: AuroraPalette,
        /** 0f..1f 节拍强度；AOD 里通常给 0，只保留缓慢呼吸 */
        val pulse: Float = 0f,
        /** 是否显示文字标签；只要图标时传 false */
        val labels: Boolean = true,
    ) : LiquidNavSkin

    /** 自定义玻璃配方（[LiquidNavStyle] / [io.github.wumisc.liquidglass.GlassStyle] 都可）。 */
    @Immutable
    data class Custom(val style: LiquidNavStyle) : LiquidNavSkin
}

/**
 * 与宿主解耦的选中状态。不持有 Compose 之外的任何东西，
 * 方便宿主把选中页写进 SharedPreferences（按 [LiquidNavPage.id] 存）。
 */
@Stable
class LiquidNavController(pageCount: Int, initialIndex: Int = 0) {
    var pageCount: Int = pageCount
        private set

    var selectedIndex by mutableIntStateOf(initialIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
        private set

    fun select(index: Int) {
        selectedIndex = index.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    }

    fun next() = select(selectedIndex + 1)

    fun previous() = select(selectedIndex - 1)

    /** 给 pager 用的连续进度回调：胶囊会 1:1 跟手，而不是跳格 */
    fun progress(pager: PagerState): () -> Float =
        { pager.currentPage + pager.currentPageOffsetFraction }
}

/** 一步到位：页面 + 控制器 + pager 三者绑定。 */
@Stable
class LiquidNavState(
    val pages: List<LiquidNavPage>,
    val controller: LiquidNavController,
    val pager: PagerState,
)

@Composable
fun rememberLiquidNavState(
    pages: List<LiquidNavPage>,
    initialIndex: Int = 0,
): LiquidNavState {
    val pager = rememberPagerState(
        initialPage = initialIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
        pageCount = { pages.size },
    )
    val controller = remember(pages.size, initialIndex) {
        LiquidNavController(pages.size, initialIndex)
    }
    return remember(pages, pager, controller) { LiquidNavState(pages, controller, pager) }
}

/**
 * 完整脚手架：上面是页面区，下面是液态导航栏。
 *
 * ```kotlin
 * val state = rememberLiquidNavState(listOf(
 *     LiquidNavPage("probe", "探针", Icons.Filled.PlayArrow),
 *     LiquidNavPage("evidence", "证据", Icons.Filled.List),
 * ))
 * LiquidNavHost(state, skin = LiquidNavSkins.doze()) { index -> PageContent(index) }
 * ```
 *
 * @param state 页面 / 控制器 / pager 绑定
 * @param skin 皮肤；DozeBeat 默认用 [LiquidNavSkins.doze]
 * @param navBottomPadding 栏与屏幕底部的距离；调用方自行处理 navigationBarsPadding
 * @param background 玻璃背后要先铺的底色，避免透明页面上玻璃没东西可折射
 * @param page 页面内容，按 index 渲染
 */
@Composable
fun LiquidNavHost(
    state: LiquidNavState,
    modifier: Modifier = Modifier,
    skin: LiquidNavSkin = LiquidNavSkins.doze(),
    navBottomPadding: Dp = 16.dp,
    background: Color = Color.Black,
    page: @Composable (index: Int) -> Unit,
) {
    if (state.pages.isEmpty()) return
    val items = state.pages.map { NavItem(it.icon, it.label) }
    // 全面屏手势 / 三键导航都从系统 inset 取，不让宿主自己算高度；
    // 页面内容统一避开状态栏，避免顶到时间/信号栏下面。
    // 页面内容避开状态栏；导航条避开手势/三键区域，由各自根布局的 navigationBarsPadding 负责。

    // 玻璃物理依赖 AGSL / RenderEffect（API 33+）。低版本直接走降级条，
    // 不加载 backdrop 路径，避免旧机上类验证/运行时崩溃。
    if (android.os.Build.VERSION.SDK_INT < 33) {
        FallbackPagerShell(state, background, navBottomPadding, modifier, page)
        return
    }

    when (skin) {
        is LiquidNavSkin.Aurora -> AuroraGlassPagerNavBar(
            items = items,
            state = state.pager,
            modifier = modifier.navigationBarsPadding(),
            palette = skin.palette,
            pulse = skin.pulse,
            navBottomPadding = navBottomPadding,
            labels = skin.labels,
            page = { index -> StatusBarSafe { page(index) } },
        )

        else -> {
            val style = when (skin) {
                is LiquidNavSkin.Neon -> LiquidNavStyle.neon()
                is LiquidNavSkin.Custom -> skin.style
                else -> LiquidNavStyle.Default.copy(
                    background = background,
                    tint = Color(0x59141418),
                    contentColor = Color.White,
                )
            }
            PlainPagerShell(state, style, background, navBottomPadding, modifier, page)
        }
    }
}

/**
 * LiquidGlassNavBar 的 pager 外壳。
 *
 * 与官方 LiquidGlassNavScaffold 的差别只有两点：支持 pager 跟手、背景色可指定。
 * 玻璃采样层必须包住内容（`layerBackdrop { drawRect(bg); drawContent() }`），
 * 否则栏里只有一层死色，没有真实折射。
 */
@Composable
private fun PlainPagerShell(
    state: LiquidNavState,
    style: LiquidNavStyle,
    background: Color,
    navBottomPadding: Dp,
    modifier: Modifier,
    page: @Composable (index: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val backdrop = rememberLayerBackdrop {
        drawRect(background)
        drawContent()
    }
    // 页面滚动时同步选中态，让外部读 controller.selectedIndex 也是对的
    val scrollProgress = { state.pager.currentPage + state.pager.currentPageOffsetFraction }
    val smoothIndex by animateFloatAsState(
        targetValue = scrollProgress(),
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 900f),
        label = "liquidNavIndex",
    )

    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop),
        ) {
            HorizontalPager(
                state = state.pager,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = navBottomPadding + style.barHeight + 24.dp),
            ) { index ->
                StatusBarSafe { page(index) }
            }
        }
        LiquidGlassNavBar(
            items = state.pages.map { LiquidNavItem(it.label, it.icon) },
            selectedIndex = smoothIndex.roundToInt().coerceIn(0, state.pages.lastIndex),
            onSelected = { index ->
                state.controller.select(index)
                scope.launch { state.pager.animateScrollToPage(index) }
            },
            backdrop = backdrop,
            style = style,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = navBottomPadding)
                .fillMaxWidth(0.9f),
        )
    }
}

/**
 * 低版本降级条（API < 33）：无模糊、无折射，只保留「液态胶囊 + 滑动阻尼」这一层，
 * 保证导航结构与交互一致，不会因为玻璃跑不起来就没有导航。
 */
@Composable
private fun FallbackPagerShell(
    state: LiquidNavState,
    background: Color,
    navBottomPadding: Dp,
    modifier: Modifier,
    page: @Composable (index: Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxSize()) {
        HorizontalPager(
            state = state.pager,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = navBottomPadding + 88.dp),
        ) { index -> StatusBarSafe { page(index) } }
        androidx.compose.foundation.layout.Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = navBottomPadding)
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(56.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.pages.forEachIndexed { index, p ->
                val selected = index == state.pager.currentPage
                androidx.compose.foundation.layout.Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clickable {
                            state.controller.select(index)
                            scope.launch { state.pager.animateScrollToPage(index) }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.material3.Icon(
                        imageVector = p.icon,
                        contentDescription = p.label,
                        tint = if (selected) Color(0xFF7FD8FF) else Color(0x88FFFFFF),
                    )
                }
            }
        }
    }
}

/** 页面内容的统一安全区：避开状态栏（刘海 / 挖孔 / 胶囊都吃这一层 inset）。 */
@Composable
private fun StatusBarSafe(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) { content() }
}
