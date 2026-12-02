package io.github.wumisc.liquidglass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 一整条导航栏的「玻璃配方」。所有参数都有默认值，只传 [LiquidGlassNavBar] 的三个必需参数也能跑。
 *
 * 物理参数（模糊 / 折射 / 色散）对应真实光学行为，不是装饰：
 * - [blurRadius]：背景模糊半径。越大越"厚"，但太大在低端 GPU 上会掉帧，22dp 是实测甜点。
 * - [refractionHeight]：胶囊边缘往内多少距离开始弯折光线。太薄没有玻璃感，太厚会啃进图标。
 * - [refractionAmount]：弯折强度。18dp 足够让边缘"吸"住背后的内容。
 * - [chromaticAberration]：边缘色散系数，0 关闭。0.45 是"看得出来但不脏"的值。
 *
 * 外观参数（颜色 / 尺寸）：
 * - [tint]：玻璃底色（含 alpha）。模糊不可用时它就是唯一的底色，务必给一个能看清图标的颜色。
 * - [contentColor] / [unselectedAlpha]：选中与未选中图标颜色。
 * - [indicatorColor]：选中胶囊的颜色，默认白色 35%。
 *
 * 动效参数（[liquidMotion] / [liquidStretch] / [indicatorDamping]）控制指示器
 * 切换时的液态形变；想退回成"纯位移高亮块"就把 [liquidMotion] 设 false。
 *
 * 预设见 [GlassStyle.Default] / [Dark] / [Compact] / [Heavy]。
 */
@Immutable
data class GlassStyle(
    val blurRadius: Dp = 22.dp,
    val refractionHeight: Dp = 20.dp,
    val refractionAmount: Dp = 18.dp,
    val chromaticAberration: Float = 0.45f,

    // 液态动效：指示器移动时的拉伸与倾斜。不是装饰——它在视觉上说明"这颗胶囊是被推过去的"，
    // 而不是瞬移式的高亮块。
    val liquidMotion: Boolean = true,
    /** 液态拉伸上限：以单格宽度为基准，胶囊最多被扯长这么多（0.35 ≈ 35%） */
    val liquidStretch: Float = 0.35f,
    /** 指示器弹簧阻尼：<1 会过冲一点，回弹就是"果冻"的来源 */
    val indicatorDamping: Float = 0.62f,

    val cornerRadius: Dp = 32.dp,
    val height: Dp = 64.dp,
    val horizontalPadding: Dp = 24.dp,
    val iconSize: Dp = 22.dp,
    val indicatorInset: Dp = 14.dp,
    val indicatorCornerRadius: Dp = 22.dp,

    val tint: Color = Color(0x59FFFFFF),
    val contentColor: Color = Color(0xFF141416),
    val unselectedAlpha: Float = 0.55f,
    val indicatorColor: Color = Color.White.copy(alpha = 0.35f),
) {
    companion object {
        /** 浅色背景上的默认配方：白玻璃 + 深色图标。 */
        val Default = GlassStyle()

        /** 深色 / 视频背景：烟灰玻璃 + 白图标。 */
        val Dark = GlassStyle(
            tint = Color(0x66141418),
            contentColor = Color(0xFFFFFFFF),
            indicatorColor = Color.White.copy(alpha = 0.22f),
            unselectedAlpha = 0.5f,
        )

        /** 更矮更收敛，适合内容密集的页面。 */
        val Compact = GlassStyle(
            height = 56.dp,
            cornerRadius = 28.dp,
            horizontalPadding = 20.dp,
            iconSize = 20.dp,
            indicatorCornerRadius = 18.dp,
            indicatorInset = 12.dp,
            blurRadius = 18.dp,
            refractionHeight = 16.dp,
            refractionAmount = 14.dp,
        )

        /** 极简：不要液态形变，只要一个平滑滑动的胶囊（无障碍 / 晕动敏感用户友好）。 */
        val Still = GlassStyle(
            liquidMotion = false,
            indicatorDamping = 1f,
        )

        /** 重玻璃：模糊与折射拉满，适合演示、宣传图，日常用会有点"腻"。 */
        val Heavy = GlassStyle(
            blurRadius = 34.dp,
            refractionHeight = 28.dp,
            refractionAmount = 26.dp,
            chromaticAberration = 0.62f,
            tint = Color(0x73FFFFFF),
        )
    }
}
