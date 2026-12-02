package io.github.wumisc.dozebeat.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.wumisc.dozebeat.ModuleStatus
import io.github.wumisc.dozebeat.core.ProbeReport
import io.github.wumisc.dozebeat.probe.ProbeRunner
import io.github.wumisc.dozebeat.rootbridge.RootBridge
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
 * M0 探针面板：模块状态 → 运行探针 → hook 证据 → 真机验证指引。
 *
 * 页面骨架用 uikit 的通用液态导航栏（Aurora 冰蓝皮肤），与 RGBBeat 同一套视觉语言。
 * M1 才把这里替换为正式的息屏设置页。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    LiquidNavPage("evidence", "证据", Icons.Filled.List),
    LiquidNavPage("guide", "指引", Icons.Filled.Info),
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

    // hook 事件轮询：息屏验证时回到 App 即可看到最新证据
    LaunchedEffect(Unit) {
        rootAvailable = withContext(Dispatchers.IO) { RootBridge.available() }
        while (isActive) {
            events = withContext(Dispatchers.IO) { ProbeRunner.readHookEvents(context, cap = 60) }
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
                                r.settingsHits.forEach { appendLine("  ${it.namespace}/${it.key} = ${it.value}") }
                                appendLine("AOD 宿主：" + r.hostPackages.filter { it.installed }
                                    .joinToString { "${it.packageName}(${it.versionName})" }
                                    .ifEmpty { "未发现独立宿主" })
                                appendLine("root：${if (r.root.available) "可用" else "不可用（不影响注入主路径）"}")
                                appendLine("模块自检：${if (r.selfCheck.lsposedActive) "已激活" else "未激活（hook 为 0 属正常）"}")
                                appendLine("AOD 键扫描：${r.root.settingsScanLines.size} 行（root 可用时）")
                                r.root.settingsScanLines.take(12).forEach { appendLine("  $it") }
                                appendLine("hook 事件：${r.hookEvents.size} 条")
                                appendLine("已写入：${outcome.file.absolutePath}")
                                outcome.downloadCopy?.let { appendLine("副本：$it") }
                            }
                        } catch (t: Throwable) {
                            summary = "探针失败：$t"
                        } finally {
                            running = false
                        }
                    }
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

            1 -> EvidencePage(events = events, timeFmt = timeFmt)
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
    onRun: () -> Unit,
    onExport: () -> Unit,
) {
    PageColumn {
        Text("DozeBeat · M0 探针", fontSize = 22.sp, color = Color.White)
        Text("息屏特效可行性验证 · 0.0.1-m0", fontSize = 13.sp, color = Color(0xFF9E9E9E))

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121218))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusRow(
                    "LSPosed 模块",
                    if (ModuleStatus.active) "已激活" else "未激活（去 LSPosed 启用并勾选作用域）",
                    ModuleStatus.active,
                )
                StatusRow(
                    "root（可选增强）",
                    when (rootAvailable) {
                        null -> "检测中…"
                        true -> "可用"
                        false -> "不可用（不影响注入主路径）"
                    },
                    rootAvailable == true,
                )
                StatusRow("注入方式", "AOD 宿主 View 树（非悬浮窗）", true)
            }
        }

        Button(enabled = !running, modifier = Modifier.fillMaxWidth(), onClick = onRun) {
            Text(if (running) "探针运行中…" else "运行探针（生成 probe.json）")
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
private fun EvidencePage(events: List<ProbeReport.HookEvent>, timeFmt: SimpleDateFormat) {
    PageColumn {
        Text("hook 证据（${events.size} 条，2 秒自动刷新）", fontSize = 18.sp, color = Color.White)
        if (events.isEmpty()) {
            Text(
                if (!ModuleStatus.active) {
                    "暂无事件，且模块未激活。先在 LSPosed 启用 DozeBeat、勾选自身与 " +
                        "SystemUI / 万象息屏，重启后再息屏测试。"
                } else {
                    "模块已激活但没有事件：确认作用域是否包含 SystemUI / com.miui.aod，" +
                        "并重启手机让 SystemUI 重新加载模块。"
                },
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
                "1. 开启系统息屏显示，息屏后 AOD 顶部出现 1px 红线\n" +
                    "2. 亮屏 / 解锁后红线立即消失，无残影\n" +
                    "3. 触摸、指纹、相机、来电全部不受影响\n" +
                    "4. hook 证据出现 attach 且无 fuse_blown\n" +
                    "5. 运行探针，把 probe.json 导出发回",
                modifier = Modifier.padding(12.dp),
                fontSize = 13.sp,
                color = Color(0xFFE0E0E0),
                lineHeight = 20.sp,
            )
        }

        Text("操作顺序", fontSize = 18.sp, color = Color.White)
        Text(
            "安装 APK → LSPosed 启用 DozeBeat 并勾选 SystemUI / 万象息屏 → 重启 → " +
                "息屏看红线 → 亮屏确认消失 → 回到本页运行探针并导出。",
            fontSize = 13.sp,
            color = Color(0xFFBDBDBD),
            lineHeight = 20.sp,
        )

        Text("失败时", fontSize = 18.sp, color = Color.White)
        Text(
            "红线不出现：把 probe.json 发回，重点看 class_scan 命中与 window_added 的窗口标题；\n" +
                "红线出现在锁屏/桌面：先在 LSPosed 停用模块并重启，这是必须修的残影问题；\n" +
                "SystemUI 反复重启：LSPosed 会进安全模式，停用后恢复并发回日志。",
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
