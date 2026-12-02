# DozeBeat（息屏造物）

LSPosed 模块 + root 可选增强：把粒子文字 / 氛围粒子 / 高潮礼物搬进 **AOD 息屏层**。
不是锁屏壁纸，不用悬浮窗伪装息屏——主路径是注入 AOD 宿主自己的 View 树。

> 当前阶段：**M2 粒子文字（0.0.10-m2，libxposed API102 + 热加载）**。
> M0（0.0.1–0.0.5）已在 HyperOS 4 / REDMI K90 Ultra 跑通 AOD 注入，
> 现在做粒子文字与高潮特效；M1 设置页随后补齐。

## 模块结构

```text
app/                      Android 模块壳（Compose 探针面板 + API102 模块入口）
  ├─ DozeBeatModule.java  API102 入口：onPackageLoaded 注入 AOD 宿主 / onHotReloaded 重装 hook
  ├─ service/             XposedService 桥：框架状态、作用域、热重载触发
  ├─ xposed/              注入侧：DreamService 生命周期 + WindowManagerGlobal 捕获
  │                       + 候选类扫描 + 1px 测试层 + 熔断护栏
  ├─ probe/               App 侧探针：ROM / 设置键 / 宿主包 / root 视图 → probe.json
  ├─ rootbridge/          可选 root 桥（M0 只读：id / dumpsys）
  └─ ui/                  M0 探针面板（M1 替换为正式设置页）
uikit/                    通用液态导航栏：玻璃底座（与 liquid-glass-navbar 同源）
                          + RGBBeat Aurora 皮肤 + 宿主无关接口 LiquidNavHost
core/                     纯 JVM 逻辑层（可单测）：ROM 识别 / AOD 键位目录 /
                          候选类目录 / probe.json 模型与序列化
                          M2 的文字采样与粒子目标计算也落在这里
```

设置页骨架已换成 uikit 的液态导航栏（探针 / 证据 / 指引 三页），接口说明见
[`docs/液态导航栏接口.md`](docs/液态导航栏接口.md)。后续里程碑再拆 `render`（OpenGL 粒子），
原则是**抽 RGBBeat 核心，不整包复制**。

## M0 探针做什么

1. 在 AOD 宿主进程（`com.android.systemui` / `com.miui.aod` 等）注入一条 **1px 红色测试线**；
2. 测试层是宿主窗口的子 View：不可触摸、不可聚焦、不进无障碍树，亮屏立即隐藏；
3. 采集证据回传 App：ROM 指纹、AOD 设置键命中、候选类扫描、窗口 addView/removeView、
   attach/detach 事件，合并产出 `probe.json`；
4. 连续失败自动熔断，绝不把 SystemUI 拖进重启循环。

**通过标准**：息屏可见红线 → 亮屏消失无残影 → 触摸/指纹/相机/来电不受影响 →
证据中出现 `attach` 且无 `fuse_blown`。

## 构建

- JDK 21、Android SDK 37（build-tools 36.0.0）、Gradle 9.8.2（wrapper 自带）
- `local.properties` 写入 `sdk.dir`

```bash
./gradlew :core:test          # 纯逻辑单测
./gradlew :app:assembleDebug  # 探针 APK
```

## LSPosed 作用域

`com.android.systemui`、`com.miui.aod`、模块自身（激活自检）。
其他 ROM 的独立 AOD 宿主在 M4 适配时追加。三星 One UI 当前一律跳过注入（Knox 保护）。

## 权限

M0 不申请任何危险权限：无悬浮窗、无麦克风、无外部存储读写。
root 仅作为可选探针增强（只读 dumpsys），不是绘制前提。

## 路线图

M0 探针 → M1 AOD 底座 + 设置页（HyperOS）→ M2 粒子文字 → M3 高潮礼物（禁麦克风）
→ M4 多 ROM（ColorOS / MagicOS / OriginOS / One UI / AOSP）→ M5 稳定性与 Beta。

默认显示模式为"点击后 10 秒"，AOD 内 10–15fps，粒子约 600，静止降帧，烧屏偏移。

## 许可

源码开源；发布渠道：GitHub 只发源码，APK 走云盘分发。