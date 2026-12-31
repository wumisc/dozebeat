package io.github.wumisc.dozebeat.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import io.github.wumisc.dozebeat.effect.AodAutoCapture
import io.github.wumisc.dozebeat.effect.AodEffectView
import io.github.wumisc.dozebeat.effect.EffectSettings
import io.github.wumisc.dozebeat.effect.EffectSnapshot
import io.github.wumisc.dozebeat.effect.ImageParticleSampler
import io.github.wumisc.dozebeat.effect.ShapePresets
import io.github.wumisc.dozebeat.probe.ProbeRunner
import io.github.wumisc.dozebeat.rootbridge.RootBridge
import io.github.wumisc.dozebeat.service.HostRegistry
import io.github.wumisc.dozebeat.service.LogCenter
import io.github.wumisc.dozebeat.service.LyricAccessService
import io.github.wumisc.dozebeat.service.ModuleServiceBridge
import io.github.wumisc.dozebeat.uikit.LiquidNavHost
import io.github.wumisc.dozebeat.uikit.LiquidNavPage
import io.github.wumisc.dozebeat.uikit.LiquidNavSkins
import io.github.wumisc.dozebeat.uikit.rememberLiquidNavState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@Immutable
private data class AppColors(
    val bg: Color,
    val card: Color,
    val cardAlt: Color,
    val text: Color,
    val sub: Color,
    val section: Color,
    val accent: Color,
    val onAccent: Color,
    val chipBg: Color,
    val chipText: Color,
    val outline: Color,
    val previewTop: Color,
    val previewBottom: Color,
    val previewBorder: Color,
    val green: Color,
    val amber: Color,
    val danger: Color,
    val codeBg: Color,
    val codeText: Color,
    val resultText: Color,
    val sliderTitle: Color,
    val swatchBorder: Color,
    val swatchSelected: Color,
)

private val DarkAppColors = AppColors(
    bg = Color.Black,
    card = Color(0xFF101218),
    cardAlt = Color(0xFF0B0D12),
    text = Color.White,
    sub = Color(0xFF8E94A3),
    section = Color(0xFFB8C0D0),
    accent = Color(0xFF7FD8FF),
    onAccent = Color(0xFF061018),
    chipBg = Color(0xFF161922),
    chipText = Color(0xFFDCE2EE),
    outline = Color(0x22FFFFFF),
    previewTop = Color(0xFF0A0D15),
    previewBottom = Color.Black,
    previewBorder = Color(0x1FFFFFFF),
    green = Color(0xFF66E28A),
    amber = Color(0xFFFFB74D),
    danger = Color(0xFFE57373),
    codeBg = Color(0xFF0B0D12),
    codeText = Color(0xFFE0E0E0),
    resultText = Color(0xFF80CBC4),
    sliderTitle = Color(0xFFC7CEDD),
    swatchBorder = Color(0x33FFFFFF),
    swatchSelected = Color.White,
)

private val LightAppColors = AppColors(
    bg = Color(0xFFF3F6FA),
    card = Color.White,
    cardAlt = Color(0xFFF7F9FC),
    text = Color(0xFF12161D),
    sub = Color(0xFF687180),
    section = Color(0xFF3D4654),
    accent = Color(0xFF0077A6),
    onAccent = Color.White,
    chipBg = Color(0xFFE8EEF5),
    chipText = Color(0xFF26303D),
    outline = Color(0x1F101820),
    // 息屏预览始终是黑底，模拟真实 AOD 观感
    previewTop = Color(0xFF0A0D15),
    previewBottom = Color.Black,
    previewBorder = Color(0x33000000),
    green = Color(0xFF1B8A4B),
    amber = Color(0xFFB26A00),
    danger = Color(0xFFC62828),
    codeBg = Color(0xFFF1F4F8),
    codeText = Color(0xFF1E2530),
    resultText = Color(0xFF00695C),
    sliderTitle = Color(0xFF3D4654),
    swatchBorder = Color(0x33000000),
    swatchSelected = Color(0xFF12161D),
)

private val LocalAppColors = staticCompositionLocalOf { DarkAppColors }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LogCenter.purgeIfVersionChanged(this)
        setContent {
            val dark = isSystemInDarkTheme()
            val c = if (dark) DarkAppColors else LightAppColors
            val scheme = if (dark) {
                darkColorScheme(
                    background = c.bg,
                    surface = c.card,
                    surfaceVariant = c.chipBg,
                    primary = c.accent,
                    onPrimary = c.onAccent,
                    onBackground = c.text,
                    onSurface = c.text,
                    onSurfaceVariant = c.sub,
                    outline = c.outline,
                )
            } else {
                lightColorScheme(
                    background = c.bg,
                    surface = c.card,
                    surfaceVariant = c.chipBg,
                    primary = c.accent,
                    onPrimary = c.onAccent,
                    onBackground = c.text,
                    onSurface = c.text,
                    onSurfaceVariant = c.sub,
                    outline = c.outline,
                )
            }
            val view = LocalView.current
            SideEffect {
                val window = (view.context as? Activity)?.window ?: return@SideEffect
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
            CompositionLocalProvider(LocalAppColors provides c) {
                MaterialTheme(colorScheme = scheme) {
                    Surface(modifier = Modifier.fillMaxSize(), color = c.bg) {
                        DozeBeatApp(dark)
                    }
                }
            }
        }
    }
}

private val PAGES = listOf(
    LiquidNavPage("effect", "特效", Icons.Filled.Star),
    LiquidNavPage("aod", "息屏", Icons.Filled.Info),
    LiquidNavPage("settings", "设置", Icons.Filled.List),
)

private val EFFECT_COLORS = listOf(
    0xFF00E5FF.toInt() to "冰蓝",
    0xFF7C4DFF.toInt() to "星紫",
    0xFFFF4D8D.toInt() to "樱粉",
    0xFFFFB300.toInt() to "琥珀",
    0xFF00E676.toInt() to "极光绿",
    0xFFFFFFFF.toInt() to "月白",
)

@Composable
private fun DozeBeatApp(dark: Boolean) {
    val context = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val navState = rememberLiquidNavState(PAGES, initialIndex = 0)

    var effect by remember { mutableStateOf(EffectSettings.load(context)) }
    var previewBurst by remember { mutableIntStateOf(0) }
    var bridge by remember { mutableStateOf(ModuleServiceBridge.snapshot()) }
    var injected by remember { mutableStateOf(HostRegistry.labels()) }
    var reloadResult by remember { mutableStateOf<String?>(null) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var probeFile by remember { mutableStateOf<File?>(null) }
    var probeSummary by remember { mutableStateOf<String?>(null) }
    var probeRunning by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(350)
        ModuleServiceBridge.pingHosts(context)
        rootAvailable = withContext(Dispatchers.IO) { RootBridge.available() }
        while (isActive) {
            bridge = ModuleServiceBridge.snapshot()
            injected = HostRegistry.labels()
            reloadResult = bridge.lastResult
            delay(2000)
        }
    }

    // 所有修改自动保存并实时推送到已注入的宿主，无需再手动点“下发”
    LaunchedEffect(effect) {
        delay(280)
        EffectSettings.save(context, effect)
        ModuleServiceBridge.pushConfig(context, effect.toBundle())
    }

    LiquidNavHost(
        state = navState,
        skin = if (dark) LiquidNavSkins.doze() else LiquidNavSkins.dozeLight(),
        background = c.bg,
    ) { index ->
        when (index) {
            0 -> EffectPage(
                settings = effect,
                active = navState.controller.selectedIndex == 0,
                burstPulse = previewBurst,
                onChange = { effect = it },
                onReplay = {
                    previewBurst++
                    val b = effect.toBundle().apply { putBoolean("burst", true) }
                    ModuleServiceBridge.pushConfig(context, b)
                    Toast.makeText(context, "已重新播放聚合动画", Toast.LENGTH_SHORT).show()
                },
            )

            1 -> AodPage(
                settings = effect,
                bridge = bridge,
                injected = injected,
                onChange = { effect = it },
                onResetIntro = {
                    ModuleServiceBridge.resetIntro(context)
                    Toast.makeText(context, "已设置：下次息屏重新播放聚合动画", Toast.LENGTH_SHORT).show()
                },
            )

            else -> SettingsPage(
                bridge = bridge,
                injected = injected,
                reloadResult = reloadResult,
                rootAvailable = rootAvailable,
                probeRunning = probeRunning,
                probeSummary = probeSummary,
                probeFile = probeFile,
                onCopyLog = {
                    scope.launch {
                        ModuleServiceBridge.pingHosts(context)
                        delay(450)
                        val ok = LogCenter.copy(context, LogCenter.build(context))
                        Toast.makeText(
                            context,
                            if (ok) "日志已复制，可直接粘贴发送" else "复制失败，请检查剪贴板权限",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onRunProbe = {
                    probeRunning = true
                    probeSummary = null
                    scope.launch {
                        try {
                            val version = context.packageManager
                                .getPackageInfo(context.packageName, 0).versionName ?: "?"
                            val outcome = ProbeRunner.run(context, version)
                            probeFile = outcome.file
                            val r = outcome.report
                            probeSummary = buildString {
                                appendLine("ROM：${r.rom.displayName}")
                                appendLine("AOD 宿主：" + r.hostPackages.filter { it.installed }
                                    .joinToString { "${it.packageName}(${it.versionName})" }
                                    .ifEmpty { "未发现独立宿主" })
                                appendLine("root：${if (r.root.available) "可用" else "不可用"}")
                                appendLine("模块自检：${r.selfCheck.note}")
                                appendLine("hook 事件：${r.hookEvents.size} 条")
                                outcome.downloadCopy?.let { appendLine("副本：$it") }
                            }
                        } catch (t: Throwable) {
                            probeSummary = "探针失败：$t"
                        } finally {
                            probeRunning = false
                        }
                    }
                },
                onExportProbe = export@{
                    val file = probeFile ?: return@export
                    try {
                        val uri = FileProvider.getUriForFile(
                            context, "io.github.wumisc.dozebeat.files", file)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, "导出 probe.json"))
                    } catch (_: Throwable) {
                    }
                },
                onClearLayer = {
                    reloadResult = ModuleServiceBridge.hideAll(context)
                },
                onRestartSystemUi = {
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            ModuleServiceBridge.restartHost("com.android.systemui", "SystemUI")
                        }
                        reloadResult = msg
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onRestartAod = {
                    scope.launch {
                        val msg = withContext(Dispatchers.IO) {
                            ModuleServiceBridge.restartHost("com.miui.aod", "万象息屏")
                        }
                        reloadResult = msg
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
    }
}

@Composable
private fun EffectPage(
    settings: EffectSettings,
    active: Boolean,
    burstPulse: Int,
    onChange: (EffectSettings) -> Unit,
    onReplay: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalAppColors.current
    val scope = rememberCoroutineScope()
    var snapshotBusy by remember { mutableStateOf(false) }
    var imageBusy by remember { mutableStateOf(false) }
    var previewView by remember { mutableStateOf<AodEffectView?>(null) }
    var waitingCapture by remember { mutableStateOf(false) }
    var captureReady by remember { mutableStateOf(false) }

    // 等待息屏后的真实系统截屏回传：熄屏时 App 可能被冻结，解锁回到 App 后继续轮询文件
    LaunchedEffect(waitingCapture) {
        while (waitingCapture && isActive) {
            delay(700)
            if (AodAutoCapture.isReady(context)) {
                waitingCapture = false
                val bmp = withContext(Dispatchers.IO) { AodAutoCapture.readBitmap(context) }
                if (bmp != null) {
                    val saved = withContext(Dispatchers.IO) { AodAutoCapture.publish(context, bmp) }
                    bmp.recycle()
                    captureReady = saved.second != null
                    Toast.makeText(
                        context,
                        if (saved.first) "已截取完整息屏画面，保存到相册 Pictures/DozeBeat"
                        else "截屏已生成，可点击「分享上次截屏」",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    Toast.makeText(context, "息屏截屏解析失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(active) {
        previewView?.setAnimationPaused(!active)
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            imageBusy = true
            val base = settings
            scope.launch {
                val res = withContext(Dispatchers.IO) { ImageParticleSampler.sample(context, uri) }
                imageBusy = false
                if (res != null && res.count > 0) {
                    onChange(base.copy(preset = "", imageData = res.data, imageAspect = res.aspect))
                    Toast.makeText(context, "已生成 ${res.count} 个粒子", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "图片解析失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val textMode = settings.preset.isBlank() && settings.imageData.isBlank()

    PageColumn {
        Text("DozeBeat", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = c.text)
        Text("让息屏粒子随你而变", fontSize = 13.sp, color = c.sub)

        // 实时预览
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.verticalGradient(listOf(c.previewTop, c.previewBottom)))
                .border(1.dp, c.previewBorder, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    AodEffectView(ctx).also {
                        previewView = it
                        it.setAnimationPaused(!active)
                    }
                },
                update = { view -> view.apply(settings) },
            )
            LaunchedEffect(burstPulse) {
                if (burstPulse > 0) previewView?.burst()
            }
        }

        SectionTitle("选择效果")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShapePresets.keys.forEach { key ->
                ChoiceChip(
                    label = ShapePresets.label(key),
                    selected = settings.preset == key,
                    onClick = {
                        onChange(settings.copy(preset = if (settings.preset == key) "" else key))
                    },
                )
            }
            ChoiceChip(
                label = if (imageBusy) "解析中…" else "图片",
                selected = settings.preset.isBlank() && settings.imageData.isNotBlank(),
                onClick = { if (!imageBusy) imagePicker.launch("image/*") },
            )
            ChoiceChip(
                label = "文字 / 歌词",
                selected = textMode,
                onClick = { onChange(settings.copy(preset = "", imageData = "", imageAspect = 1f)) },
            )
        }
        Text(
            when {
                settings.preset == ShapePresets.FIREWORKS -> "粒子烟花秀 · 升空拖尾、爆裂、余烬下坠循环播放"
                settings.preset.isNotBlank() -> "${ShapePresets.label(settings.preset)} · 3D 旋转动效，首次散开聚合后一直保持"
                settings.imageData.isNotBlank() -> "图片轮廓粒子 · 首次散开聚合后一直保持"
                else -> "自定义文字粒子 · 播放音乐时自动逐句显示歌词"
            },
            fontSize = 12.sp,
            color = c.sub,
        )

        if (textMode) {
            OutlinedTextField(
                value = settings.text,
                onValueChange = { v -> onChange(settings.copy(text = v.take(12))) },
                label = { Text("息屏文字") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = settings.signature,
                onValueChange = { v -> onChange(settings.copy(signature = v.take(20))) },
                label = { Text("个性签名（可留空）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionTitle("颜色")
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            EFFECT_COLORS.forEach { (swatch, name) ->
                val picked = swatch == settings.color
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(swatch))
                            .border(
                                width = if (picked) 3.dp else 1.dp,
                                color = if (picked) c.swatchSelected else c.swatchBorder,
                                shape = CircleShape,
                            )
                            .clickable { onChange(settings.copy(color = swatch)) },
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(name, fontSize = 10.sp, color = if (picked) c.text else c.sub)
                }
            }
        }

        SectionTitle("粒子调节")
        AppSlider(
            title = "粒子数量",
            value = settings.density.toFloat(),
            range = 300f..900f,
            format = { it.toInt().toString() },
            onChange = { onChange(settings.copy(density = it.toInt())) },
        )
        AppSlider(
            title = "粒子大小",
            value = settings.particleSize,
            range = 0.7f..1.4f,
            format = { String.format(Locale.US, "%.1fx", it) },
            onChange = { onChange(settings.copy(particleSize = it)) },
        )
        AppSlider(
            title = "粒子亮度",
            value = settings.brightness,
            range = 0.6f..1.1f,
            format = { "${(it * 100).toInt()}%" },
            onChange = { onChange(settings.copy(brightness = it)) },
        )
        if (settings.preset.isNotBlank()) {
            AppSlider(
                title = if (settings.preset == ShapePresets.FIREWORKS) "烟花播放速度" else "3D 旋转速度",
                value = settings.spinSpeed,
                range = 0.3f..1.8f,
                format = { String.format(Locale.US, "%.1fx", it) },
                onChange = { onChange(settings.copy(spinSpeed = it)) },
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(modifier = Modifier.weight(1f), onClick = onReplay) {
                Text("重播聚合动画")
            }
            Button(
                modifier = Modifier.weight(1f),
                onClick = {
                    if (waitingCapture) {
                        waitingCapture = false
                        Toast.makeText(context, "已取消等待息屏截屏", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { AodAutoCapture.schedule(context) }
                        if (ok) {
                            waitingCapture = true
                            Toast.makeText(
                                context,
                                "现在请按电源键息屏；看到粒子后约 3 秒自动截屏，包含系统时钟和组件",
                                Toast.LENGTH_LONG,
                            ).show()
                        } else {
                            Toast.makeText(
                                context,
                                "需要 root 权限才能截取真实息屏画面，可先用下方合成预览图",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
            ) {
                Text(if (waitingCapture) "等待息屏截屏…" else "息屏截屏")
            }
        }
        Text(
            "「息屏截屏」= 系统真实截屏：按电源键息屏后自动截取整屏（系统时钟、日期、组件 + 粒子特效），保存到相册并可在返回应用后分享；点上面的按钮可取消等待。",
            fontSize = 12.sp,
            color = c.sub,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = !snapshotBusy,
                onClick = {
                    if (snapshotBusy) return@OutlinedButton
                    snapshotBusy = true
                    val snapshotSettings = settings
                    scope.launch {
                        var file: File? = null
                        var saved = false
                        try {
                            val bmp = EffectSnapshot.render(context, snapshotSettings)
                            withContext(Dispatchers.IO) {
                                saved = EffectSnapshot.saveToGallery(context, bmp) != null
                                file = EffectSnapshot.saveShareFile(context, bmp)
                            }
                            bmp.recycle()
                        } catch (_: Throwable) {
                        }
                        snapshotBusy = false
                        val out = file
                        if (out != null) {
                            Toast.makeText(
                                context,
                                if (saved) "已保存到相册 Pictures/DozeBeat" else "效果图已生成",
                                Toast.LENGTH_SHORT,
                            ).show()
                            try {
                                val uri = FileProvider.getUriForFile(
                                    context, "io.github.wumisc.dozebeat.files", out)
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/png"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(send, "分享息屏效果图"))
                            } catch (_: Throwable) {
                            }
                        } else {
                            Toast.makeText(context, "生成效果图失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            ) {
                Text(if (snapshotBusy) "生成中…" else "合成纯粒子预览图")
            }
        }
        if (captureReady) {
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val file = AodAutoCapture.shareFile(context)
                    if (!file.exists()) {
                        Toast.makeText(context, "没有可分享的截屏文件", Toast.LENGTH_SHORT).show()
                        return@OutlinedButton
                    }
                    try {
                        val uri = FileProvider.getUriForFile(
                            context, "io.github.wumisc.dozebeat.files", file)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, "分享息屏截屏"))
                    } catch (_: Throwable) {
                        Toast.makeText(context, "分享失败", Toast.LENGTH_SHORT).show()
                    }
                },
            ) {
                Text("分享上次息屏截屏")
            }
        }
        Text("修改会自动同步到息屏，无需手动下发；亮屏时不会显示，息屏后生效。", fontSize = 12.sp, color = c.sub)
    }
}

@Composable
private fun AodPage(
    settings: EffectSettings,
    bridge: ModuleServiceBridge.Snapshot,
    injected: List<String>,
    onChange: (EffectSettings) -> Unit,
    onResetIntro: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalAppColors.current
    var lyricAccessOn by remember { mutableStateOf(LyricAccessService.isEnabled(context)) }
    LaunchedEffect(Unit) {
        while (isActive) {
            lyricAccessOn = LyricAccessService.isEnabled(context)
            delay(1000)
        }
    }
    val active = bridge.connected && injected.isNotEmpty()
    val description = when {
        settings.preset.isNotBlank() -> ShapePresets.label(settings.preset)
        settings.imageData.isNotBlank() -> "图片粒子"
        else -> "文字 / 歌词粒子"
    }

    PageColumn {
        Text("息屏显示", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.text)

        Card(colors = CardDefaults.cardColors(containerColor = c.card)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(9.dp).clip(CircleShape)
                            .background(if (active) c.green else c.amber),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (active) "息屏特效服务运行中" else "等待模块启用或重启宿主",
                        fontSize = 15.sp,
                        color = c.text,
                    )
                }
                Text(
                    if (active) "框架已连接，息屏时会自动显示粒子效果"
                    else "请在 LSPosed 中启用 DozeBeat 并勾选 SystemUI 与息屏应用",
                    fontSize = 12.sp,
                    color = c.sub,
                )
                StatusRow(
                    "当前效果",
                    description,
                    true,
                )
                StatusRow(
                    "注入目标",
                    if (bridge.targets.isEmpty()) "无"
                    else bridge.targets.joinToString { "${it.process}(${it.state})" },
                    bridge.targets.isNotEmpty(),
                )
            }
        }

        SectionTitle("显示控制")
        SwitchRow(
            title = "息屏粒子特效",
            desc = "关闭后息屏不显示任何粒子效果",
            checked = settings.enabled,
            onChange = { onChange(settings.copy(enabled = it)) },
        )
        SwitchRow(
            title = "音乐歌词",
            desc = "播放音乐时自动逐句粒子变形显示歌词",
            checked = settings.lyricEnabled,
            onChange = { onChange(settings.copy(lyricEnabled = it)) },
        )
        if (settings.lyricEnabled) {
            AppSlider(
                title = "歌词同步偏移（正数提前 / 负数延后）",
                value = settings.lyricOffsetMs.toFloat(),
                range = -1000f..1000f,
                format = {
                    val v = it.toInt()
                    when {
                        v > 0 -> "提前 ${v} ms"
                        v < 0 -> "延后 ${-v} ms"
                        else -> "同步 0 ms"
                    }
                },
                onChange = { onChange(settings.copy(lyricOffsetMs = it.toInt())) },
            )
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = c.card),
            modifier = Modifier.clickable {
                runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            },
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("歌词读取权限", fontSize = 15.sp, color = c.text, modifier = Modifier.weight(1f))
                    Text(
                        if (lyricAccessOn) "已开启" else "去开启",
                        fontSize = 13.sp,
                        color = if (lyricAccessOn) c.green else c.accent,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "多数播放器不把歌词写进系统媒体信息；开启通知使用权后可读取播放器会话，缺歌词时自动按歌名匹配。",
                    fontSize = 12.sp,
                    color = c.sub,
                )
            }
        }

        SectionTitle("息屏行为")
        Card(colors = CardDefaults.cardColors(containerColor = c.card)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("安全显示规则", fontSize = 14.sp, color = c.text)
                Text(
                    "只在息屏 AOD 显示；亮屏、锁屏界面、通知到达时自动隐藏，不会遮挡状态栏。",
                    fontSize = 12.sp,
                    color = c.sub,
                )
                Text(
                    "聚合动画只保留第一次：每个效果首次散开聚形后一直保持该形态，之后息屏直接显示成品。",
                    fontSize = 12.sp,
                    color = c.sub,
                )
            }
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onResetIntro) {
            Text("清除入场记忆（下次息屏重新散开一次）")
        }
        Text(
            "如果希望当前就重新播放，请到「特效」页点「重播聚合动画」。",
            fontSize = 12.sp,
            color = c.sub,
        )
    }
}

@Composable
private fun SettingsPage(
    bridge: ModuleServiceBridge.Snapshot,
    injected: List<String>,
    reloadResult: String?,
    rootAvailable: Boolean?,
    probeRunning: Boolean,
    probeSummary: String?,
    probeFile: File?,
    onCopyLog: () -> Unit,
    onRunProbe: () -> Unit,
    onExportProbe: () -> Unit,
    onClearLayer: () -> Unit,
    onRestartSystemUi: () -> Unit,
    onRestartAod: () -> Unit,
) {
    val context = LocalContext.current
    val c = LocalAppColors.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
    }
    var devOpen by remember { mutableStateOf(false) }

    PageColumn {
        Text("设置", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c.text)

        SectionTitle("关于")
        Card(colors = CardDefaults.cardColors(containerColor = c.card)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("DozeBeat", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text("版本 $version", fontSize = 12.sp, color = c.sub)
                Text("基于 LSPosed 的息屏 AOD 粒子特效模块，支持经典 3D 特效、图片粒子和歌词粒子。", fontSize = 12.sp, color = c.sub)
            }
        }

        SectionTitle("反馈")
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onCopyLog) {
            Text("复制日志（反馈问题时发送）")
        }

        SectionTitle("重启作用域")
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onRestartSystemUi) {
            Text("重启 SystemUI（com.android.systemui）")
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onRestartAod) {
            Text("重启 万象息屏（com.miui.aod）")
        }
        Text("需要 root；SystemUI 会自动拉起，屏幕可能闪一下；万象息屏未运行时无需重启。", fontSize = 12.sp, color = c.sub)

        SectionTitle("高级")
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { devOpen = !devOpen }) {
            Text(if (devOpen) "收起开发者选项" else "展开开发者选项")
        }
        if (devOpen) {
            Card(colors = CardDefaults.cardColors(containerColor = c.card)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusRow("libxposed", if (bridge.connected) "${bridge.framework} · API ${bridge.apiVersion}" else "未连接", bridge.connected)
                    StatusRow("作用域", bridge.scope.joinToString(", ").ifEmpty { "未读取到" }, bridge.scope.isNotEmpty())
                    StatusRow("注入回执", injected.size.toString() + " 个宿主", injected.isNotEmpty())
                    StatusRow(
                        "root",
                        when (rootAvailable) { true -> "可用"; false -> "不可用"; else -> "检测中…" },
                        rootAvailable == true,
                    )
                }
            }
            Button(modifier = Modifier.fillMaxWidth(), enabled = !probeRunning, onClick = onRunProbe) {
                Text(if (probeRunning) "探针运行中…" else "运行诊断探针")
            }
            if (probeFile != null) {
                OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onExportProbe) {
                    Text("导出 probe.json")
                }
            }
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onClearLayer) {
                Text("立即清除息屏特效层")
            }
            reloadResult?.let {
                Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.resultText)
            }
            probeSummary?.let {
                Card(colors = CardDefaults.cardColors(containerColor = c.cardAlt)) {
                    Text(
                        it,
                        modifier = Modifier.padding(12.dp),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = c.codeText,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) c.accent else c.chipBg,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) Color.Transparent else c.outline,
        ),
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick),
    ) {
        Text(
            label,
            fontSize = 13.sp,
            color = if (selected) c.onAccent else c.chipText,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LocalAppColors.current.section)
}

@Composable
private fun SwitchRow(title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalAppColors.current
    Card(colors = CardDefaults.cardColors(containerColor = c.card)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, color = c.text)
                Spacer(Modifier.height(2.dp))
                Text(desc, fontSize = 12.sp, color = c.sub)
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun AppSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    val c = LocalAppColors.current
    val clamped = value.coerceIn(range.start, range.endInclusive)
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(clamped) }
    val shown = if (dragging) local else clamped
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 13.sp, color = c.sliderTitle, modifier = Modifier.weight(1f))
            Text(format(shown), fontSize = 12.sp, color = c.accent)
        }
        Slider(
            value = shown,
            onValueChange = {
                dragging = true
                local = it
            },
            onValueChangeFinished = {
                dragging = false
                onChange(local)
            },
            valueRange = range,
        )
    }
}

@Composable
private fun PageColumn(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun StatusRow(label: String, value: String, good: Boolean) {
    val c = LocalAppColors.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, color = c.sub)
        Text(
            value,
            fontSize = 13.sp,
            color = if (good) c.green else c.danger,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
