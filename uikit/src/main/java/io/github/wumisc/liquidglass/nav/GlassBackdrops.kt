package io.github.wumisc.liquidglass.nav

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * 文档 Backdrops 一节里五种 backdrop 的高层快捷方式。
 *
 * | 类型 | 用法 |
 * |---|---|
 * | `rememberGlassBackdrop(background)` | Layer backdrop：把「底色 + 内容」录进一层，最常用 |
 * | `rememberGlassCanvasBackdrop { }` | Canvas backdrop：自己画任意内容，不依赖坐标 |
 * | `emptyGlassBackdrop()` | Empty backdrop：什么都不画，常用于占位 / 调试 |
 *
 * 需要同时折射多块内容时，直接用底层的 `rememberCombinedBackdrop(a, b)`（见 Slider）。
 */
@Composable
fun rememberGlassBackdrop(background: androidx.compose.ui.graphics.Color): LayerBackdrop =
    rememberLayerBackdrop {
        drawRect(background)
        drawContent()
    }

/** Canvas backdrop：内容由 [onDraw] 自绘，不随布局坐标变化。 */
@Composable
fun rememberGlassCanvasBackdrop(onDraw: DrawScope.() -> Unit): Backdrop =
    rememberCanvasBackdrop(onDraw)

/** Empty backdrop：什么都不画。 */
fun emptyGlassBackdrop(): Backdrop = emptyBackdrop()
