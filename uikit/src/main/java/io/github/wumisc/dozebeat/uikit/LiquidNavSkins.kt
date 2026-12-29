package io.github.wumisc.dozebeat.uikit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.wumisc.liquidglass.AuroraPalette
import io.github.wumisc.liquidglass.nav.LiquidNavStyle

/**
 * 皮肤预设。宿主一般只用一个：`LiquidNavSkin` 子类型 + 这里的工厂。
 *
 * DozeBeat 的默认皮肤走 Aurora 的冰蓝变体（hue 195）。理由：
 * 息屏特效项目的主视觉是冷光粒子，导航栏作为设置页入口要和它同一色温；
 * 同时 Aurora 的扫光周期与"待机呼吸"节奏一致，不会在暗色界面里显得躁。
 */
object LiquidNavSkins {

    /** DozeBeat 默认：AOD 冰蓝 Aurora，无节拍脉冲。 */
    fun doze(
        hue: Float = 195f,
        pulse: Float = 0f,
        labels: Boolean = true,
    ): LiquidNavSkin = LiquidNavSkin.Aurora(
        palette = AuroraPalette.fromHue(hue),
        pulse = pulse,
        labels = labels,
    )

    /** 没有 AGSL 的机器 / 想省电：退回普通玻璃条，保留液态胶囊。 */
    fun dozePlain(): LiquidNavSkin = LiquidNavSkin.Custom(
        LiquidNavStyle.Default.copy(
            background = Color(0xFF070A0E),
            tint = Color(0x59120E1A),
            contentColor = Color.White,
            accent = Color(0xFF7FD8FF),
            barHeight = 60.dp,
            blurRadius = 18.dp,
            refractionHeight = 20.dp,
            refractionAmount = 26.dp,
        ),
    )

    /** 浅色模式：白玻璃 + 深色图标，适配 App 日间主题。 */
    fun dozeLight(
        labels: Boolean = true,
    ): LiquidNavSkin = LiquidNavSkin.Custom(
        LiquidNavStyle.Default.copy(
            background = Color(0xFFF3F6FA),
            tint = Color(0xE6FFFFFF),
            contentColor = Color(0xFF12161D),
            accent = Color(0xFF0077A6),
            barHeight = 58.dp,
            blurRadius = 18.dp,
            refractionHeight = 20.dp,
            refractionAmount = 22.dp,
        ),
    )
}
