package io.github.wumisc.liquidglass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop

/**
 * 同一套玻璃配方，用在任意容器上。导航栏是它的一个特例；卡片、悬浮按钮、底部工具条
 * 都能直接套这个，保证一个 App 里的"玻璃"是同一种物理参数。
 *
 * ```kotlin
 * LiquidGlassSurface(style = GlassStyle.Dark) {
 *     Text("正在播放 · 00:12", Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
 * }
 * ```
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    style: GlassStyle = GlassStyle.Default,
    backdrop: LayerBackdrop = rememberLayerBackdrop(),
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(style.cornerRadius),
    contentPadding: androidx.compose.foundation.layout.PaddingValues =
        androidx.compose.foundation.layout.PaddingValues(12.dp),
    content: @Composable BoxScope.() -> Unit,
) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val blurPx = with(density) { style.blurRadius.toPx() }
    val refractionHeightPx = with(density) { style.refractionHeight.toPx() }
    val refractionAmountPx = with(density) { style.refractionAmount.toPx() }

    Box(
        modifier = modifier
            .drawBackdrop(
                backdrop = backdrop,
                shape = { shape },
                effects = {
                    vibrancy()
                    blur(blurPx, blurPx)
                    lens(
                        refractionHeight = refractionHeightPx,
                        refractionAmount = refractionAmountPx,
                        depthEffect = true,
                        chromaticAberration = style.chromaticAberration,
                    )
                },
                onDrawSurface = { drawRect(style.tint) },
            )
            .clip(shape)
            .padding(contentPadding),
        content = content,
    )
}
