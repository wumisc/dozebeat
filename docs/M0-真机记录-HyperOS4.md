# M0 真机记录 · HyperOS 4 / Android 17（REDMI K90 Ultra）

来源：用户导出 `probe.json`（0.0.2-m0，2026-12-02）。

## 设备事实

| 项 | 值 |
| --- | --- |
| 机型 | REDMI K90 Ultra（M332BF / warsaw） |
| 系统 | HyperOS 4.0（`OS4.0.11.0.XHPCNXM`，Android 17 / API 37） |
| SystemUI | `17.03.260226.r` |
| 万象息屏 | `com.miui.aod` 已安装，版本 `DEV-2455.2.0.1-10230949` |
| root | 可用（`/system/bin/su`） |

## 结论

1. **注入链路尚未建立**：`hookEvents = 0`，模块未产生任何 attach 证据。先解决 LSPosed 启用 / 作用域 / 重启，
   否则红线是否出现无从判断。
2. **AOD 键位未命中**：只读到 `secure/screensaver_enabled=1`。HyperOS 4 的 AOD 键不在旧目录里，
   需要按真实键名重扫（0.0.3 起探针会用 root 执行 `settings list secure/system/global` 自动发现）。
3. **dumpsys 输出为空**：`root.available=true`，但 `windowDumpLines` / `powerDumpLines` 都是 0 行，
   说明 `dumpsys window windows` 在该系统上被限制或输出为空；0.0.3 起会附带每条命令的 ok/长度诊断，
   并追加 `dumpsys window displays`、`dumpsys deviceidle` 兜底。
4. **1px 测试层未验证**：没有 attach 事件前，不能判断 AOD 窗口是否可注入。

## 下一步（按顺序）

1. LSPosed → 启用 DozeBeat → 勾选 `com.android.systemui`、`com.miui.aod`、`DozeBeat` → 重启；
2. App 首页确认"LSPosed 模块：已激活"；
3. 息屏看 AOD 顶部红线；亮屏确认消失；
4. 重新运行探针，重点看 `settingsScanLines`（真实 AOD 键）与 `diagnostics`（哪条命令被限制）；
5. 若红线不出现但出现 `attach`：说明挂载成功但层不可见（层级/透明度/宿主窗口问题），继续发证据；
6. 若无 `attach`：把 `class_scan` 的 hit/miss 与 `window_added` 发回，换注入点。
