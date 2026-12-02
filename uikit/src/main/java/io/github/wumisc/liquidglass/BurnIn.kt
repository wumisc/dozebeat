package io.github.wumisc.liquidglass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * 悬浮导航栏的防烧屏微移：整条栏每隔 [intervalMs] 上下挪 [shift]，避免固定像素长期压在
 * OLED 的同一批子像素上。
 *
 * 为什么是「一整条一起挪」而不是渐变透明：透明会让栏本身变糊、影响可读性；
 * 位移 1dp 在视觉上几乎察觉不到，但足以把常亮像素摊到相邻子像素。
 *
 * 只返回要施加的偏移量，不直接改 Modifier —— 调用方可以用 `Modifier.offset { ... }`
 * 拿到「不占布局、不触发重组测量」的位移（lambda 版 offset 只在绘制阶段生效）。
 *
 * @param enabled 关掉就恒为 0.dp，不再起协程
 * @param intervalMs 每个方向的停留时长，默认 45 秒
 * @param shift 位移幅度，默认 1dp（再大就能看出来抖了）
 */
@Composable
fun rememberBurnInOffset(
    enabled: Boolean = true,
    intervalMs: Long = 45_000L,
    shift: Dp = 1.dp,
): Dp {
    var offset by remember { mutableStateOf(0.dp) }
    LaunchedEffect(enabled, intervalMs, shift) {
        if (!enabled) {
            offset = 0.dp
            return@LaunchedEffect
        }
        while (true) {
            offset = shift
            delay(intervalMs)
            offset = 0.dp
            delay(intervalMs)
        }
    }
    return offset
}
