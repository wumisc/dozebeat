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
 * M1 才替换为正式设置页（息屏开关 / 显示模式 / 我的息屏 / 个性签名 / 表盘时钟）。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color.Black)) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    ProbePanel()
                }
            }
        }
    }
}

@Composable
private fun ProbePanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    var running by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    var probeFile by remember { mutableStateOf<File?>(null) }
    var events by remember { mutableStateOf<List<ProbeReport.HookEvent>>(emptyList()) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }

    // hook 事件轮询：息屏验证时回到 App 即可看到最新证据
    LaunchedEffect(Unit) {
        rootAvailable = withContext(Dispatchers.IO) { RootBridge.available() }
        while (isActive) {
            events = withContext(Dispatchers.IO) { ProbeRunner.readHookEvents(context, cap = 40) }
            delay(2000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("DozeBeat · M0 探针", fontSize = 22.sp, color = Color.White)
        Text("息屏特效可行性验证 · 0.0.1-m0", fontSize = 13.sp, color = Color(0xFF9E9E9E))

        StatusCard(rootAvailable)

        Button(
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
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
        ) { Text(if (running) "探针运行中…" else "运行探针（生成 probe.json）") }

        summary?.let {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121212))) {
                Text(
                    it,
                    modifier = Modifier.padding(12.dp),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFFE0E0E0),
                )
            }
        }

        probeFile?.let { file ->
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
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
            ) { Text("导出 probe.json") }
        }

        Text("hook 证据（${events.size} 条，2 秒自动刷新）", fontSize = 15.sp, color = Color.White)
        if (events.isEmpty()) {
            Text(
                "暂无事件。请在 LSPosed 中启用模块并勾选作用域" +
                    "（SystemUI / com.miui.aod），重启手机后息屏测试。",
                fontSize = 12.sp,
                color = Color(0xFF9E9E9E),
            )
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121212))) {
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
                                e.detail.take(300),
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

        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1200))) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("M0 通过标准", fontSize = 15.sp, color = Color(0xFFFFB74D))
                Text(
                    "1. 开启系统息屏显示，息屏后 AOD 顶部出现 1px 红线\n" +
                        "2. 亮屏 / 解锁后红线立即消失，无残影\n" +
                        "3. 触摸、指纹、相机、来电全部不受影响\n" +
                        "4. hook 证据里出现 attach 事件且无 fuse_blown\n" +
                        "5. 运行探针，把 probe.json 导出发回",
                    fontSize = 12.sp,
                    color = Color(0xFFE0E0E0),
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun StatusCard(rootAvailable: Boolean?) {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF121212))) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            StatusRow("LSPosed 模块", if (ModuleStatus.active) "已激活" else "未激活（去 LSPosed 启用并勾选作用域）", ModuleStatus.active)
            StatusRow("root（可选增强）", when (rootAvailable) {
                null -> "检测中…"; true -> "可用"; false -> "不可用（不影响注入主路径）"
            }, rootAvailable == true)
            StatusRow("注入方式", "AOD 宿主 View 树（非悬浮窗）", true)
        }
    }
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