# Heeler Android 重构与优化路线图

> 状态：规划文档（未改动源代码）
> 更新时间：2026-12-23
> 关联文档：[ARCHITECTURE.html](ARCHITECTURE.html) · [I18N_PLAN.md](I18N_PLAN.md) · [BRIDGE.md](BRIDGE.md) · [NOTES.md](NOTES.md)

---

## 一、文档定位与优先级总览

本文档承接 [ARCHITECTURE.html](ARCHITECTURE.html) 第 08 节的架构评估，面向 Android 端的长期可维护性、运行性能、平台完整度与发行合规，梳理出可分阶段独立执行的重构与优化清单。

| 优先级 | 主题 | 核心目标 | 涉及层级 | 重编 `.so` | 预期收益 |
| --- | --- | --- | --- | --- | --- |
| **P0** | 全栈 i18n（方案 B） | 落地跟随系统 + 英文兜底 + 简体中文原生本地化 | Kotlin + Swift | 是 | 消除英文硬编码，全 App 体验一致 |
| **P0** | 设置域与叠加网络解耦 | 将 `SettingsScreen` 从 `OverlayNetworks.kt` 独立拆出 | Kotlin UI | 否 | 消除命名与路由耦合，配合 i18n「设置 → 语言」 |
| **P1** | Kotlin 大文件按域拆分 | 拆分 `Model.kt`、`ChatTimeline.kt`、`UsageScreen.kt` 等 | Kotlin Core/UI | 否 | 降低维护与合并冲突成本，支持 `SKIP_JNI=1` 秒编 |
| **P1** | Swift `HeelerAndroid` 大文件拆分 | 拆分 `BridgeUsage.swift`、`BridgeHostDetail.swift` 等 | Swift Bridge | 是 | Wire / Snapshot / Command 职责清晰 |
| **P1** | 补齐非 Usage 区域格式化器 | 替换 3 处 `corelibs-foundation` 英文回退实现 | Swift Core | 是 | 消除残留的英文时间/周期/列表文案 |
| **P1** | 状态流与渲染性能优化 | 优化主线程 JSON 解析、Compose 重组与终端刷屏节流 | Kotlin Core/UI | 否 | 降低掉帧与 GC 压力，提升流畅度 |
| **P2** | 后台保活与状态摘要 | 可选 Foreground Service + 通知栏 Agent 状态计数 | Kotlin + 接缝 | 否/可选 | 解决切后台 15s 断连与国产 ROM 杀进程问题 |
| **P2** | 补齐缺失平台接缝 | 图片/视频附件、可选语音输入、离屏推送评估 | Kotlin + 接缝 | 可选 | 拉齐 iOS 核心日常功能体验 |
| **P3** | APK 包体积瘦身 | 剖析 95 MiB `libheelerandroid.so` 与压缩打包权衡 | 构建/原生层 | 是 | 减小安装包体积与下载成本 |
| **P3** | 终端引擎许可合规演进 | 评估 Termux（GPLv3）迁移至 `libghostty-vt`（MIT） | 终端层 | 是 | 解除公开发行许可冲突，对齐 iOS 渲染 |
| **P3** | 覆盖网络按需扩展 | 参照 Tailscale 接入 ZeroTier / EasyTier / tailcat | 原生层 + UI | 是 | 无需系统 VPN 支持多组网方案 |

---

## 二、P0 · 全栈国际化与设置域解耦（近期优先）

### P0-1 全栈国际化（方案 B）

完整设计与验收标准见 [I18N_PLAN.md](I18N_PLAN.md)（v2），按 **Phase 0 – Phase 5** 推进：

1. **Phase 0（先决解耦）**：先完成下方 P0-2（拆出 `SettingsScreen.kt`）并改造 `AppState` 为结构化错误/告警码，避免向 `OverlayNetworks.kt` 继续叠加功能。
2. 新增 `android/scripts/pack-i18n.py`，从 `Sources/Heeler/Resources/Localizable.xcstrings` 导出 `$WORK/assets/i18n/zh-Hans.json`（不入 Git）并提供 `--check` 校验。
3. 在 `android/.work/` **项目内隔离**安装 Swift 6.4.3 toolchain + Android SDK + NDK r30（零写入 `~/Library/`，复用现有 `libtailscale.so`）。
4. 改造 `Packages/HeelerKit/Sources/HeelerPlatformCompat/Localization.swift` 实现原生安全查表格式化器与 `currentLocale`（先跑本机 `swift test` 单测），并在 `HeelerBridge.swift` 新增 `Configuration.locale` 与 `app.locale`。
5. 新增 Android 端 `core/AppLocale.kt`（API 33+ 直接使用系统 `LocaleManager`，API 28–32 回退 `SharedPreferences`）、`res/xml/locales_config.xml`、`values-b+zh+Hans/strings.xml`（含 `terminal-view`），在独立 `SettingsScreen.kt` 提供「跟随系统 / English / 简体中文」热切换（不断开 SSH 连接）。

### P0-2 `SettingsScreen` 从 `OverlayNetworks.kt` 独立拆出

- **现状**：[OverlayNetworks.kt](app/app/src/main/java/dev/heeler/android/ui/OverlayNetworks.kt) 达 **1,008 行**，内部混杂 6 个 `// MARK:` 分区：
  - `Shared pieces`
  - `Settings`（导致应用主设置页挂在 `OverlayRoutes.SETTINGS` 命名空间下）
  - `List`
  - `Add and Edit`
  - `Detail`
  - `Host route`
- **建议拆分方案**（纯 Kotlin，可与 P0-1 的「设置 → 语言」协同完成）：
  - `ui/SettingsScreen.kt`：独立 `SettingsRoutes.ROOT`，承载「通用 / 语言」「连接」「关于」等全部主设置项。
  - `ui/OverlayComponents.kt`：`GroupedScreen`、`Section`、`CardRow`、`NetworkTile`、`ActivityCapsule` 等可复用组件。
  - `ui/OverlayNetworksScreen.kt`：叠加网络列表页与轮询逻辑（`PollOverlays`）。
  - `ui/OverlayNetworkForm.kt`：新增与编辑表单。
  - `ui/OverlayNetworkDetail.kt`：节点详情、登录状态与操作按钮。
- **验收要点**：所有导航路径、`testTag`（`settings-overlays`、`overlay-row`、`overlay-signin`、`overlay-switch`）保持不变。

---

## 三、P1 · 大文件模块化拆分与区域格式化补齐（短中期）

### P1-1 Kotlin 侧大文件拆分清单（纯 Kotlin，可用 `SKIP_JNI=1` 独立回归）

基于当前行数的 Top 文件审计（排除自动生成的 `ui/Glyphs.kt` 1,400 行）：

| 文件 | 当前行数 | 已有分区 / 特点 | 建议拆分目标 |
| --- | --- | --- | --- |
| `core/Model.kt` | **877 L** | 混合所有域的数据类与 `Parse` 解析器 | 拆为 `core/model/` 子包：`HostModels.kt`、`ConsoleModels.kt`、`AgentListModels.kt`、`TerminalModels.kt`、`ChatModels.kt` 及对应 `Parse` 文件 |
| `ui/ChatTimeline.kt` | **863 L** | 4 个 `// MARK:` 分区 | `ChatUserMessages.kt`、`ChatTurnHeaders.kt`、`ChatAgentSteps.kt`、`ChatCardsAndNotices.kt` |
| `ui/UsageScreen.kt` | **631 L** | 5 个 `// MARK:` 分区 | 拆出 `UsageHero.kt`、`UsageLimitsSection.kt`、`UsageBreakdowns.kt`（保留 `UsageScreen.kt` 作为页面骨架） |
| `ui/IosForm.kt` | **594 L** | 通用表单与弹窗混杂 | 将通用列表/表单行与弹窗/提示组件分离 |
| `ui/ChatBlocked.kt` | **560 L** | 含 `// MARK: Question forms` | 将问答表单独立拆为 `ui/ChatQuestionForm.kt` |

> **约束**：`ui/Glyphs.kt`（1,400 L）与 `ui/AgentMarks.kt` 由 `android/scripts/glyphs.py` / `agent-marks.py` 自动生成，严禁手工拆分或修改。

### P1-2 Swift `HeelerAndroid` 大文件拆分清单（需重编 `libheelerandroid.so`）

| 文件 | 当前行数 | 已有分区 / 特点 | 建议拆分目标 |
| --- | --- | --- | --- |
| `BridgeUsage.swift` | **1,508 L** | 6 个 `// MARK:`（Snapshot / Wire types / Server page / Page / Scope menu / Messages） | `BridgeUsageCommands.swift`、`BridgeUsageSnapshot.swift`、`BridgeUsageWire.swift`、`UsageDays.swift` |
| `BridgeHostDetail.swift` | **899 L** | `Snapshot` + `Wire types` | 将 `Wire types` 与快照构造独立拆出 |
| `Overlay/TailscaleNode.swift` | **754 L** | 含 `// MARK: - Native` | 拆分节点生命周期状态机与 `CHeelerTailscale` C 互操作胶水 |
| `BridgeServerPage.swift` | **751 L** | `Snapshot` + `Wire types` | 将 `Wire types` 与快照构造独立拆出 |
| `BridgeNewHost.swift` | **606 L** | `Snapshot` + `Wire types` | 将 `Wire types` 与快照构造独立拆出 |

### P1-3 补齐非 Usage 区域格式化器（消除残留英文）

当前 Swift 核心在 Android `corelibs-foundation` 下有 **3 处**明确的英文回退实现：

1. `Packages/HeelerKit/Sources/HeelerCore/Changes/CheckoutChanges.swift:180` —— `RelativeDateTimeFormatter` 缺失回退。
2. `Packages/HeelerKit/Sources/HeelerCore/Transport/DeviceKeyCertificate.swift:258` —— `DateComponentsFormatter` 缺失回退。
3. `Packages/HeelerKit/Sources/HeelerCore/Usage/UsageAccountFile.swift:61` —— `ListFormatter` 缺失回退。

**优化方向**：
- 将上述非 Apple 回退分支统一改写为经 `String(localized:)` 与 `LocalizedPhrasing.swift`（如 `joinedAsPhrases()`）输出，直接复用 P0-1 的 `HeelerLocalization` 查表与 `deviceLocale`。
- 逐步把 `BridgeUsage.swift` 中的 `UsageDays.deviceLocale` 抽取到 `HeelerPlatformCompat` 供其他模块共享。

### P1-4 运行时性能与状态流优化

- **主线程 JSON 解析卸载**：当前 `AppState.onEvent` 在主线程同步执行 `JSONObject(json)` 与 `Parse.*`；当会话历史（`chat`）或用量（`usage`）快照较大时，评估将反序列化移至单线程串行 `Dispatchers.Default` 协程/队列（严格保持事件投递顺序）后再更新 `StateFlow`。
- **Compose 重组热点治理**：检查 `AgentsList.kt`、`TerminalsList.kt`、`ChatTimeline.kt` 中 `LazyColumn` 的稳定 `key`、避免在 Composable 内高频构造 `JSONObject` 或未记忆化的回调。
- **终端高频刷屏批处理**：观察大量stdout输出（如编译日志、`cat` 大文件）时 `onTerminalOutput` 的 JNI 回调频率与 `TerminalView` 重绘开销，必要时增加轻量帧合并缓冲。

---

## 四、P2 · 后台保活与缺失平台接缝补齐（中期）

### P2-1 后台保活与状态摘要（Foreground Service）

- **现状**：App 退到后台 15 秒后由 `GraceGranter` 主动关闭 SSH 连接；在 OriginOS / HyperOS / ColorOS 等国产 ROM 上，纯后台进程极易被系统回收。
- **方案**：
  - 提供用户可开关的 **Foreground Service**（按目标 API 规范声明服务类型），在后台维持 SSH 连接与 Agent 状态监听。
  - 常驻通知栏实时展示 `Blocked / Working / Done` 计数，可通过注入 `LiveActivityControlling` 实现复用现有 `HostLiveActivityCoordinator`。

### P2-2 Android 平台接缝逐步补齐

对照 [README.md](README.md) 与 [NOTES.md](NOTES.md) 中的接缝清单，按使用频率分批接入：

| 接缝 | Android 实现方案 | 解锁能力 |
| --- | --- | --- |
| `HeelerPlatformImageFactory.decoder` | `BitmapFactory`（支持 `inSampleSize` 降采样） | Chat 图片缩略图显示 |
| `ImagePreparer.encoder` | `BitmapFactory` / `Bitmap.compress`（解码、纠偏、缩放、重编码） | Composer 发送图片附件 |
| `ComposerImageAttachment.videoReader` | `MediaMetadataRetriever` | 视频附件缩略图与时长/体积展示 |
| `SystemVoiceRecorder.backend` | `AudioRecord`（16 kHz 单声道 16-bit PCM） | 语音输入（可选） |
| `DeviceVoiceTranscriber.backend` | 端侧 `SpeechRecognizer` | 本地语音转写（可选） |
| 离屏推送通知（远期可选） | UnifiedPush（如自托管 ntfy）+ FCM 双轨，`relay/` 扩展平台字段 | App 关闭时接收 Blocked / Done 提醒 |

---

## 五、P3 · 包体积瘦身与发行合规演进（长期）

### P3-1 APK 包体积剖析与优化

当前实测 Debug 基线：

| 产物 / 载荷 | 体积（MiB） | 字节数 |
| --- | --- | --- |
| `app-debug.apk` | **149.09 MB** | 156,328,134 B |
| `libheelerandroid.so` | **95.03 MB** | 99,642,184 B |
| `libtailscale.so` | **16.83 MB** | 17,645,168 B |
| `libc++_shared.so` | **9.05 MB** | 9,485,032 B |
| `helper.zlib` | **0.14 MB** | 150,065 B |

**优化评估项**：
1. **剖析 `libheelerandroid.so` 构成**：使用 `nm` / `llvm-size` / `bloaty` 量化静态 Swift 标准库、Foundation ICU 数据与业务符号占比，评估 `-Os`、LTO 与 dead-code stripping 收益。
2. **权衡 `jniLibs.useLegacyPackaging`**：当前设为 `false`（未压缩页对齐，换取更低启动耗时与内存占用，同时满足 Android 16 KB page-size 要求）；若未来侧重分发包大小，可对比压缩后的下载体积收益。
3. **清理冗余原生库**：`android/.work/jniLibs/arm64-v8a/libandroidx.graphics.path.so` 来自旧 APK 提取，如后续依赖升级引发重复冲突可及时移除。
4. **`libtailscale.so` 裁剪**：确认 Go 编译参数含 `-ldflags="-s -w"` 并评估 `tsnet` 最小化依赖。

### P3-2 终端引擎许可合规与渲染一致性

- **风险**：当前 vendored Termux `terminal-emulator` / `terminal-view` 采用 **GPLv3** 许可，仅适用于个人自用；若后续计划公开发行，与 Heeler 主仓 Apache-2.0 存在许可冲突。
- **远期演进路径**：按 [PLAN.md](PLAN.md) 评估迁移至 **`libghostty-vt`（MIT）+ Compose `Canvas` 渲染器**，在合规的同时实现与 iOS `libghostty-spm` 完全一致的 VT 解析与渲染行为。

### P3-3 其他覆盖网络按需扩展

若后续有 ZeroTier、EasyTier 或 tailcat 的内置免 VPN 需求，可沿用 `TailscaleRuntime` + `OverlayRouteResolver` 架构按需接入对应 native 库（当前阶段可直接使用各家系统 VPN App）。

---

## 六、工程约束与防回归验证清单

### 1. 重构硬性约束

- **行为与结构分离**：拆分文件、调整包结构时禁止混入业务逻辑修改，便于 Code Review 与二分回退。
- **保护稳定契约**：
  - 不修改 `HeelerCore.kt` / `JNIBridge.swift` 导出签名与 R8 `-keep` 规则；
  - 不修改任何 `Modifier.testTag(...)` 标识符，保证 `android/scripts/smoke-app.sh` 自动化脚本持续可用；
  - 所有 Swift 侧调整严格置于 `#if !canImport(Darwin)` 隔离边界内，不破坏 iOS/macOS 构建与测试。
- **生成文件只读**：`Glyphs.kt`、`AgentMarks.kt` 与未来的 `assets/i18n/*.json` 一律通过脚本生成与校验。

### 2. 标准验证命令

```bash
# 1. 纯 Kotlin 重构后编译安装（无需 Swift 工具链）
source android/.work/env.sh
SKIP_JNI=1 bash android/scripts/build-app.sh debug && \
  adb install -r android/app/app/build/outputs/apk/debug/app-debug.apk

# 2. 涉及 Swift 重构时（需具备 Swift 6.4.3 Android SDK + NDK r30）
bash android/scripts/test-bridge.sh
bash android/scripts/build-jni.sh
bash android/scripts/build-app.sh debug

# 3. 涉及 i18n 资源时（P0-1 落地后启用）
python3 android/scripts/pack-i18n.py --check
```

- 真机回归重点检查：4 个主 Tab、设置页与叠加网络、Add Host、Host Detail、Chat、终端输入/缩放/选择菜单，并通过 `adb logcat` 确认零 `FATAL EXCEPTION` 与 `UnsatisfiedLinkError`。
