package io.github.wumisc.dozebeat.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import io.github.wumisc.dozebeat.core.ProbeReport
import io.github.wumisc.dozebeat.effect.AodEffectView
import io.github.wumisc.dozebeat.effect.EffectSnapshot
import io.github.wumisc.dozebeat.effect.ImageParticleSampler
import io.github.wumisc.dozebeat.effect.ShapePresets
import io.github.wumisc.dozebeat.effect.EffectSettings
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * M0 探针面板（API102）：框架状态 → 运行探针 → 热重载 → hook 证据 → 验证指引。
 *
 * API102 起模块不再注入自身进程，"模块是否生效"从 XposedService 查：
 * 框架连接、作用域、运行中的注入目标都在第一页展示。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        io.github.wumisc.dozebeat.service.LogCenter.purgeIfVersionChanged(this)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Color.Black,
                    surface = Color(0xFF0E0E12),
                    primary = Color(0xFF7FD8FF),
                ),
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    ProbeApp()
                }
            }
        }
    }
}

private val PAGES = listOf(
    LiquidNavPage("probe", "探针", Icons.Filled.PlayArrow),
    LiquidNavPage("effect", "特效", Icons.Filled.Star),
    LiquidNavPage("evidence", "证据", Icons.Filled.List),
    LiquidNavPage("guide", "指引", Icons.Filled.Info),
)

private val EFFECT_COLORS = listOf(
    0xFF00E5FF.toInt() to "冰蓝",
    0xFF7C4DFF.toInt() to "紫",
    0xFFFFB300.toInt() to "琥珀",
    0xFF00E676.toInt() to "青绿",
    0xFFFF5252.toInt() to "珊瑚",
)

private val TEST_COLORS = listOf(
    "红" to 0xFFFF3040.toInt(),
    "青" to 0xFF00E5FF.toInt(),
    "紫" to 0xFFB388FF.toInt(),
)

@Composable
private fun ProbeApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val navState = rememberLiquidNavState(PAGES, initialIndex = 0)

    var running by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    var probeFile by remember { mutableStateOf<File?>(null) }
    var events by remember { mutableStateOf<List<ProbeReport.HookEvent>>(emptyList()) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var bridge by remember { mutableStateOf(ModuleServiceBridge.snapshot()) }
    var injected by remember { mutableStateOf(HostRegistry.labels()) }
    var chosenColor by remember { mutableIntStateOf(TEST_COLORS[0].second) }
    var layerVisible by remember { mutableStateOf(true) }
    var reloadResult by remember { mutableStateOf<String?>(null) }
    var effect by remember { mutableStateOf(EffectSettings.load(context)) }
    var previewBurst by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        rootAvailable = withContext(Dispatchers.IO) { RootBridge.available() }
        while (isActive) {
            bridge = ModuleServiceBridge.snapshot()
            injected = HostRegistry.labels()
            events = withContext(Dispatchers.IO) { ProbeRunner.readHookEvents(context, cap = 60) }
            reloadResult = bridge.lastResult
            delay(2000)
        }
    }

    LiquidNavHost(
        state = navState,
        skin = LiquidNavSkins.doze(),
        background = Color.Black,
    ) { index ->
        when (index) {
            0 -> ProbePage(
                running = running,
                summary = summary,
                probeFile = probeFile,
                rootAvailable = rootAvailable,
                bridge = bridge,
                injected = injected,
                chosenColor = chosenColor,
                layerVisible = layerVisible,
                reloadResult = reloadResult,
                onColor = { chosenColor = it },
                onToggleLayer = { layerVisible = !layerVisible },
                onRun = {
                    running = true
                    summary = null
                    scope.launch {
                        try {
                            val version = context.packageManager
                                .getPackageInfo(context.packageName, 0).versionName ?: "?"
                            val outcome = ProbeRunner.run(context, version)
                            probeFile = outcome.file
                            val r = outcome.report
                            summary = buildString {
                                appendLine("ROM：${r.rom.displayName}")
                                appendLine("设置键命中：${r.settingsHits.size} 个")
                                r.settingsHits.take(10).forEach { appendLine("  ${it.namespace}/${it.key} = ${it.value}") }
                                appendLine("AOD 宿主：" + r.hostPackages.filter { it.installed }
                                    .joinToString { "${it.packageName}(${it.versionName})" }
                                    .ifEmpty { "未发现独立宿主" })
                                appendLine("root：${if (r.root.available) "可用" else "不可用"}")
                                appendLine("模块自检：${r.selfCheck.note}")
                                appendLine("AOD 键扫描：${r.root.settingsScanLines.size} 行")
                                r.root.settingsScanLines.take(12).forEach { appendLine("  $it") }
                                appendLine("hook 事件：${r.hookEvents.size} 条")
                                outcome.downloadCopy?.let { appendLine("副本：$it") }
                            }
                        } catch (t: Throwable) {
                            summary = "探针失败：$t"
                        } finally {
                            running = false
                        }
                    }
                },
                onHideAll = {
                    reloadResult = ModuleServiceBridge.hideAll(context)
                },
                onRestartHosts = {
                    reloadResult = ModuleServiceBridge.restartHosts()
                },
                onHotReload = {
                    val extras = Bundle().apply {
                        putInt("color", chosenColor)
                        putBoolean("enabled", layerVisible)
                        putInt("thickness", 1)
                    }
                    ModuleServiceBridge.hotReload(context, extras)
                    reloadResult = "已发起热重载…"
                },
                onExport = export@{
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
            )

            1 -> EffectPage(
                settings = effect,
                burstPulse = previewBurst,
                onChange = {
                    effect = it
                    EffectSettings.save(context, it)
                },
                onApply = {
                    EffectSettings.save(context, effect)
                    ModuleServiceBridge.hotReload(context, effect.toBundle())
                    reloadResult = "已下发特效配置：" + effect.text
                },
                onBurst = {
                    previewBurst++
                    val b = effect.toBundle().apply { putBoolean("burst", true) }
                    ModuleServiceBridge.hotReload(context, b)
                    reloadResult = "高潮已下发；若当前亮屏，进入息屏时补爆"
                },
            )

            2 -> EvidencePage(
                events = events,
                timeFmt = timeFmt,
                onCopyLog = {
                    val text = LogCenter.build(context)
                    val ok = LogCenter.copy(context, text)
                    Toast.makeText(
                        context,
                        if (ok) "日志已复制，可直接粘贴发回" else "复制失败，检查剪贴板权限",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
            else -> GuidePage()
        }
    }
}

@Composable
private fun ProbePage(
    running: Boolean,
    summary: String?,
    probeFile: File?,
    rootAvailable: Boolean?,
    bridge: ModuleServiceBridge.Snapshot,
    injected: List<String>,
    chosenColor: Int,
    layerVisible: Boolean,
    reloadResult: String?,
    onColor: (Int) -> Unit,
    onToggleLayer: () -> Unit,
    onRun: () -> Unit,
    onHideAll: () -> Unit,
    onRestartHosts: () -> Unit,
    onHotReload: () -> Unit,
    onExport: () -> Unit,
) {
    PageColumn {
        Text("DozeBeat · M0 探针", fontSize = 22.sp, color = Color.White)
        Text("API 102 · 息屏特效可行性验证 · 0.0.4-m0", fontSize = 13.sp, color = Color(0xFF9E9E9E))

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121218))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusRow(
                    "libxposed 框架",
                    if (bridge.connected) "${bridge.framework} · API ${bridge.apiVersion}"
                    else "未连接（检查 LSPosed 是否在运行）",
                    bridge.connected && bridge.apiVersion >= 102,
                )
                StatusRow(
                    "作用域",
                    if (bridge.scope.isEmpty()) "未读取到（先启用模块）"
                    else bridge.scope.joinToString(", "),
                    bridge.scope.containsAll(listOf("com.android.systemui", "com.miui.aod")),
                )
                StatusRow(
                    "注入目标",
                    if (bridge.targets.isEmpty()) "当前没有运行中的宿主"
                    else bridge.targets.joinToString { "${it.process}(${it.state})" },
                    bridge.targets.isNotEmpty(),
                )
                StatusRow(
                    "注入回执",
                    if (injected.isEmpty()) "还没有宿主回报（代码没进宿主进程）"
                    else injected.joinToString(" · ") { it.substringBefore(" uid=") },
                    injected.isNotEmpty(),
                )
                StatusRow("注入方式", "AOD 宿主 View 树（非悬浮窗）", true)
                StatusRow(
                    "root（可选）",
                    when (rootAvailable) {
                        null -> "检测中…"
                        true -> "可用"
                        false -> "不可用（不影响注入主路径）"
                    },
                    rootAvailable == true,
                )
            }
        }

        val appCtx = LocalContext.current
        Button(enabled = !running, modifier = Modifier.fillMaxWidth(), onClick = onRun) {
            Text(if (running) "探针运行中…" else "运行探针（生成 probe.json）")
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val r = io.github.wumisc.dozebeat.rootbridge.RootBridge.scheduleOffSnapshot(8)
                Toast.makeText(
                    appCtx,
                    if (r.ok) "8 秒后抓取，请立刻息屏并停 10 秒" else "root 不可用：${r.output.take(40)}",
                    Toast.LENGTH_LONG,
                ).show()
            },
        ) {
            Text("息屏采样（8 秒后抓 SurfaceFlinger 图层）")
        }

        if (bridge.connected && injected.isEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1200))) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "框架已连上，但宿主里没有回执 —— 说明模块没被加载进 SystemUI。\n" +
                            "常见原因：启用后没重启过宿主进程；框架 API 低于 102；模块作用域被改。\n" +
                            "先重启宿主（root）再看一次，仍为空就把新 probe.json 发回。",
                        fontSize = 12.sp,
                        color = Color(0xFFFFCC80),
                        lineHeight = 18.sp,
                    )
                    OutlinedButton(onClick = onRestartHosts) {
                        Text("重启宿主进程（root，SystemUI 会自动恢复）")
                    }
                }
            }
        }

        Text("热加载", fontSize = 18.sp, color = Color.White)
        Text(
            "改测试层颜色 / 显隐，直接下发给运行中的 SystemUI / 万象息屏，" +
                "不重启进程；代码级重载走 API102 hot reload。",
            fontSize = 12.sp,
            color = Color(0xFF9E9E9E),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            TEST_COLORS.forEach { (name, color) ->
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(color))
                        .border(
                            width = if (color == chosenColor) 3.dp else 1.dp,
                            color = if (color == chosenColor) Color.White else Color(0x33FFFFFF),
                            shape = CircleShape,
                        )
                        .clickable { onColor(color) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name, fontSize = 10.sp, color = Color.Black.copy(alpha = 0.75f))
                }
            }
            OutlinedButton(onClick = onToggleLayer) {
                Text(if (layerVisible) "隐藏测试层" else "显示测试层")
            }
        }

        Button(modifier = Modifier.fillMaxWidth(), onClick = onHotReload) {
            Text("热重载注入（无需重启 SystemUI）")
        }
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onHideAll) {
            Text("立即清除特效层（状态栏/桌面出现异常色块时点这个）")
        }

        reloadResult?.let {
            Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF80CBC4))
        }

        summary?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121218))) {
                Text(
                    it,
                    modifier = Modifier.padding(12.dp),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFE0E0E0),
                )
            }
        }

        if (probeFile != null) {
            OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = onExport) {
                Text("导出 probe.json")
            }
        }
    }
}

@Composable
private fun EffectPage(
    settings: EffectSettings,
    burstPulse: Int,
    onChange: (EffectSettings) -> Unit,
    onApply: () -> Unit,
    onBurst: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var snapshotBusy by remember { mutableStateOf(false) }
    var imageBusy by remember { mutableStateOf(false) }
    var lyricAccessOn by remember { mutableStateOf(LyricAccessService.isEnabled(context)) }
    LaunchedEffect(Unit) {
        while (isActive) {
            lyricAccessOn = LyricAccessService.isEnabled(context)
            delay(1000)
        }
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
    PageColumn {
        Text("息屏粒子文字", fontSize = 22.sp, color = Color.White)

        // 标题下方直接放"选图片/选文字"入口
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = !imageBusy,
                onClick = { imagePicker.launch("image/*") },
            ) {
                Text(if (imageBusy) "正在解析图片…" else if (settings.imageData.isNotBlank()) "更换图片粒子" else "选择图片生成粒子")
            }
            if (settings.preset.isNotBlank() || settings.imageData.isNotBlank()) {
                OutlinedButton(onClick = { onChange(settings.copy(preset = "", imageData = "", imageAspect = 1f)) }) {
                    Text("用文字")
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShapePresets.keys.forEach { key ->
                OutlinedButton(
                    onClick = { onChange(settings.copy(preset = if (settings.preset == key) "" else key)) },
                ) {
                    Text(
                        (if (settings.preset == key) "• " else "") + ShapePresets.label(key),
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Text(
            when {
                settings.preset.isNotBlank() -> "当前：经典粒子特效「${ShapePresets.label(settings.preset)}」（3D 旋转/脉动，优先于图片/文字/歌词）"
                settings.imageData.isNotBlank() -> "当前：图片粒子模式（按图片轮廓逐点采样，优先于文字与歌词）"
                else -> "输一行字 → 离屏采样 → 粒子聚合成字 → 呼吸保持；播放音乐时自动逐句粒子变形显示歌词"
            },
            fontSize = 13.sp,
            color = Color(0xFF9E9E9E),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(190.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
                .background(Color.Black)
                .border(1.dp, Color(0x22FFFFFF), androidx.compose.foundation.shape.RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            var previewView by remember { mutableStateOf<AodEffectView?>(null) }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> AodEffectView(ctx).also { previewView = it } },
                update = { view -> view.apply(settings) },
            )
            androidx.compose.runtime.LaunchedEffect(burstPulse) {
                if (burstPulse > 0) previewView?.burst()
            }
        }

        OutlinedTextField(
            value = settings.text,
            onValueChange = { v -> onChange(settings.copy(text = v.take(12))) },
            label = { Text("息屏文字（最多 12 字）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = settings.signature,
            onValueChange = { v -> onChange(settings.copy(signature = v.take(20))) },
            label = { Text("个性签名（小字，可留空）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text("颜色", fontSize = 13.sp, color = Color(0xFF9E9E9E))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EFFECT_COLORS.forEach { (c, name) ->
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(c))
                        .border(
                            width = if (c == settings.color) 3.dp else 1.dp,
                            color = if (c == settings.color) Color.White else Color(0x33FFFFFF),
                            shape = CircleShape,
                        )
                        .clickable { onChange(settings.copy(color = c)) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(name, fontSize = 9.sp, color = Color.Black.copy(alpha = 0.7f))
                }
            }
        }

        Text("粒子密度：${settings.density}", fontSize = 13.sp, color = Color(0xFF9E9E9E))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(300, 600, 900).forEach { d ->
                OutlinedButton(onClick = { onChange(settings.copy(density = d)) }) {
                    Text(if (settings.density == d) "• $d" else "$d", fontSize = 12.sp)
                }
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { onChange(settings.copy(enabled = !settings.enabled)) },
        ) {
            Text(if (settings.enabled) "息屏特效：已启用" else "息屏特效：已关闭")
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { onChange(settings.copy(aodBurst = !settings.aodBurst)) },
        ) {
            Text(if (settings.aodBurst) "每次息屏自动高潮：开" else "每次息屏自动高潮：关")
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = { onChange(settings.copy(lyricEnabled = !settings.lyricEnabled)) },
        ) {
            Text(if (settings.lyricEnabled) "息屏歌词：开" else "息屏歌词：关")
        }
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            },
        ) {
            Text(if (lyricAccessOn) "歌词读取权限：已开启（通知使用权）" else "点此开启歌词读取权限（通知使用权）")
        }
        Text(
            "多数播放器不会把歌词写进系统媒体信息；开启通知使用权后由 DozeBeat 读取播放器会话，缺歌词时自动按歌名联网匹配。",
            fontSize = 12.sp,
            color = Color(0xFF9E9E9E),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(modifier = Modifier.weight(1f), onClick = onApply) {
                Text("下发到息屏")
            }
            OutlinedButton(onClick = onBurst) {
                Text("高潮")
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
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
                            if (saved) "已保存到相册 Pictures/DozeBeat，可继续分享" else "效果图已生成，可分享",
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
            Text(if (snapshotBusy) "正在生成效果图…" else "生成息屏效果图 / 分享")
        }

        Text(
            "下发只是把配置广播给已经注入的宿主，不重启 SystemUI；" +
                "息屏后才会看到效果（亮屏时粒子层自动隐藏）。",
            fontSize = 12.sp,
            color = Color(0xFF9E9E9E),
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun EvidencePage(
    events: List<ProbeReport.HookEvent>,
    timeFmt: SimpleDateFormat,
    onCopyLog: () -> Unit,
) {
    PageColumn {
        Text("hook 证据（${events.size} 条，2 秒自动刷新）", fontSize = 18.sp, color = Color.White)

        Button(modifier = Modifier.fillMaxWidth(), onClick = onCopyLog) {
            Text("复制日志到剪贴板")
        }
        Text(
            "日志含框架状态、注入回执、宿主进程与最近事件，直接粘贴发回即可定位。",
            fontSize = 12.sp,
            color = Color(0xFF9E9E9E),
        )
        if (events.isEmpty()) {
            Text(
                "暂无事件。确认 LSPosed 里 DozeBeat 已启用、作用域包含 SystemUI 与万象息屏，" +
                    "然后重启手机让宿主重新加载模块。",
                fontSize = 13.sp,
                color = Color(0xFF9E9E9E),
            )
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121218))) {
                Column(Modifier.padding(12.dp)) {
                    events.asReversed().forEach { e ->
                        Text(
                            "${timeFmt.format(Date(e.ts))} [${e.process}] ${e.event}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Color(0xFF80CBC4),
                        )
                        if (e.detail.isNotBlank()) {
                            Text(
                                e.detail.take(320),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = Color(0xFF757575),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
        }
        Text(
            "只看三件事：出现 attach、没有 fuse_blown、亮屏后出现 detach 或测试层隐藏。",
            fontSize = 12.sp,
            color = Color(0xFF9E9E9E),
        )
    }
}

@Composable
private fun GuidePage() {
    PageColumn {
        Text("M0 通过标准", fontSize = 18.sp, color = Color(0xFFFFB74D))
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1500))) {
            Text(
                "1. 开启系统息屏显示，息屏后 AOD 顶部出现测试线\n" +
                    "2. 亮屏 / 解锁后测试线立即消失，无残影\n" +
                    "3. 触摸、指纹、相机、来电全部不受影响\n" +
                    "4. hook 证据出现 attach 且无 fuse_blown\n" +
                    "5. 运行探针，把 probe.json 导出发回",
                modifier = Modifier.padding(12.dp),
                fontSize = 13.sp,
                color = Color(0xFFE0E0E0),
                lineHeight = 20.sp,
            )
        }

        Text("热加载怎么用", fontSize = 18.sp, color = Color.White)
        Text(
            "改颜色 / 显隐后点「热重载注入」，SystemUI 里的测试层会立即变色，不重启。" +
                "模块 APK 升级时框架还会自动热重载（module.prop 里 autoHotReload=true）。",
            fontSize = 13.sp,
            color = Color(0xFFBDBDBD),
            lineHeight = 20.sp,
        )

        Text("失败时", fontSize = 18.sp, color = Color.White)
        Text(
            "框架未连接：确认 LSPosed 在运行、模块已启用；\n" +
                "有框架但无目标：先打开一次息屏，或手动在作用域里补 com.miui.aod；\n" +
                "有 attach 但看不到线：换颜色/加粗，再把 probe.json 发回；\n" +
                "SystemUI 异常重启：LSPosed 会进安全模式，停用后把日志发回。",
            fontSize = 13.sp,
            color = Color(0xFFBDBDBD),
            lineHeight = 20.sp,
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
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, color = Color(0xFF9E9E9E))
        Text(
            value,
            fontSize = 13.sp,
            color = if (good) Color(0xFF81C784) else Color(0xFFE57373),
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}
