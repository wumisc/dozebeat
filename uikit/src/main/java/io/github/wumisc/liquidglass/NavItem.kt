package io.github.wumisc.liquidglass

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * 一个导航项。刻意只有三样东西：图标、无障碍标签、可选角标。
 *
 * 不做「标题 + 图标 + 选中图标」四件套，是因为底部导航大多数时候只放图标；
 * 需要文字或自定义排版时，用 [LiquidGlassNavBar] 的 `tabContent` 参数，而不是往这里堆字段。
 *
 * @param icon 图标（任意 [ImageVector]，Material / 自定义矢量都行）
 * @param label 无障碍标签，同时当作读屏文案；不要留空
 * @param badge 角标文字（如 "3"、"·"）。null 表示没有角标
 * @param badgeColor 角标底色；null 用样式里的 accent
 */
@Immutable
data class NavItem(
    val icon: ImageVector,
    val label: String,
    val badge: String? = null,
    val badgeColor: androidx.compose.ui.graphics.Color? = null,
)
