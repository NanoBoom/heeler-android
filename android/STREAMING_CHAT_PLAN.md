# Heeler Android 流式对话引擎重构与技术栈升级方案

> 版本：**v2（经独立 Architecture Critic 审核修订，解决 6 项 P0 阻断与架构冲突）**
> 状态：**规划文档（未改动源代码）**
> 更新时间：2026-12-24
> 适用范围：`android/`、`Packages/HeelerKit/Sources/HeelerChatCore/Streaming/`、`Packages/HeelerKit/Sources/HeelerDomain/Chat/`、`Packages/HeelerKit/Sources/HeelerAndroid/`
> 关联文档：[BRIDGE.md](BRIDGE.md) · [REFACTORING_PLAN.md](REFACTORING_PLAN.md) · [I18N_PLAN.md](I18N_PLAN.md) · [ARCHITECTURE.html](ARCHITECTURE.html)

---

## 一、背景、核心决策与 v1 → v2 修订摘要

### 1. 已锁定的核心决策

| 决策项 | 选定方案 | 说明 |
| --- | --- | --- |
| 实施顺序 | **Phase 0（升级 + `herdr-core` 收口）→ Phase 1（M3 真流式 + Direct JNI）→ Phase 2（M2 流式渲染与打字机）→ Phase 3（M1 Haze 2.x 美化）** | 前置扫清构建与后端范围问题 |
| 后端范围 | **Android 端彻底仅保留 `herdr-core`（不保留 Tmux / Herdr TUI / Rex 基础连接）** | 在 `HeelerAndroid` Bridge 与 Android UI 边界收口裁剪；**共享 `HeelerDomain` / `HeelerTransport` 保持不动**，确保上游 iOS 构建与 CI 零回归 |
| 工具链升级 | **AGP `8.10–8.13`（兼容现有 Gradle `8.14.3`）+ Kotlin `2.2.x` + Compose BOM 最新兼容稳定版 + `compileSdk = 36`** | **保持 `targetSdk = 35`**，避免 AGP 9 破坏性升级及 Android 16/17 无关行为变更 |
| Markdown 引擎 | **`org.jetbrains:markdown`（纯 Kotlin CommonMark/GFM AST）+ `dev.snipme:highlights` + 复用现有 [ChatMarkdown.kt](app/app/src/main/java/dev/heeler/android/ui/ChatMarkdown.kt)** | 放弃 `mikepenz/multiplatform-markdown-renderer-m3`，避免四层冲突并 100% 保留 iOS 排版一致性 |
| 柔光渐入动效 | **全版本（API 28–37）统一使用尾部 6 字素递减 alpha `SpanStyle`** | 放弃 AGSL `RuntimeShader` + `CompositingStrategy.Offscreen` 离屏开销 |
| Bridge 通信策略 | **小事件主线程同步 + 仅 `"chat"` 走 `Dispatchers.Default` 解码 + Direct JNI `onChatDelta`** | `"chat"` 与 `onChatDelta` 汇入同一个有序 per-chat reducer，零跨通道竞态 |

### 2. v1 → v2 关键修订对照（独立审核意见闭环）

| 编号 | v1 问题（Critic 阻断项） | v2 修正方案 |
| --- | --- | --- |
| **P0-1** | `terminal.read(lines: 0)` **无 ANSI 样式且仅单屏**，导致 Chrome 裁剪误判、>1 屏回复截断、渲染态纯文本与原始 Markdown 失配 | 拆为 **Step 1a**（`.observe` 活动唤醒 `AgentChatStore` 立即 `poll()`）+ **Step 1b**（直接消费 `.observe` **带样式 PTY 字节流**，维护轻量带样式屏幕状态 + 滚动行重叠累加器，复用样式判定）；Handoff 改用**规范化纯文本字符偏移映射** |
| **P0-2** | 仅删 `BridgeTimeline.swift` 的 `BridgeBlock` 不会跳过 `ChatRowBuilder` 的 Markdown 解析，且漏掉 `ChatMarkdown.plainText` 在 **`@MainActor` 无缓存重解析** | `ChatTimelineModel` / `ChatRowBuilder` 新增 `parsesMarkdownBlocks: Bool = true`（Android 传 `false`）；移除 `BridgeTimeline.swift:136,147` 的 `ChatMarkdown.plainText(source)` 调用，直接下发原始 `markdown` |
| **P0-3** | 遗漏 `BridgeBlocked`、`ChatBlocked.kt`、`PlanRow` 及 `BridgeEndToEndTests` / `BridgeUnitTests` 对 `blocks` 的依赖 | `BridgeBlocked.swift` 的 `PieceSnapshot` 同步新增 `markdown: String?`，统一交给 Kotlin `ChatMarkdown` 渲染（涵盖 `PlanRow` 与 `ChatBlocked.kt`），并同步更新 Swift 契约测试 |
| **P0-4** | 全量 `onEvent` 切 `Channel(UNLIMITED)` 会引发 `Bonjour.kt` 数据竞争、跨通道 Handoff 抢跑、`AppStateStatusTest` 与 9 个 `*.onSnapshot` 崩溃 | 非 `"chat"` 事件保持主线程同步；**仅 `"chat"` 大快照**走 per-chat conflated `Dispatchers.Default` 解码器，并与 `onChatDelta` 汇入**同一个有序 per-chat reducer** |
| **P0-5** | `ChatState` 缺失 `isFromCache`；`ChatScreen.kt:149` 在 `rows` 为空时隐藏 `Timeline` 导致首条流式输出不可见 | `ChatSnapshot` / `ChatState` 补齐 `isFromCache: Bool`；`ChatScreen.kt` 挂载条件纳入 `activeStream != null` |
| **P0-6** | `terminal-emulator` / `terminal-view` 硬编码 `compileSdk = 35` / `buildToolsVersion = "35.0.0"`；多脚本引用 `common.sh`；AGP 9 与 Gradle 8.14.3 不兼容 | 锁定 **AGP `8.10–8.13` + Gradle `8.14.3` + `compileSdk = 36` + `targetSdk = 35`**；同步更新全部 3 个 Gradle 模块并审计全部引用 `common.sh` 的脚本 |
| **架构收敛** | Markdown 渲染“四层叠加冲突”；全量拆分历史消息 Item 破坏跨段 `SelectionContainer`；`StreamingDraftItem` 硬放 `index = 0` 会挡在用户 `PendingBubble` 下方 | 收敛为单一 AST → 现有 `Block`/`Run`/`MarkdownTable`；历史消息保留整条 Item；仅隔离 `StreamingDraftItem` 并正确置于历史行之后、排队 `PendingBubble` 之前；移除 AGSL `RuntimeShader` |

---

## 二、全链路根因与现状代差诊断

### 1. 五层叠加根因分析

对照上游 iOS 实现（[ChatRowView.swift](../Sources/Heeler/Chat/Timeline/ChatRowView.swift#L72-L82)、[ChatMarkdownView.swift](../Sources/Heeler/Chat/Timeline/ChatMarkdownView.swift#L26-L36) 同样无流式/打字机机制），当前 Android 对话链路存在以下五层限制：

| 层级 | 当前实现与代码位置 | 核心问题 | 体感/性能影响 |
| --- | --- | --- | --- |
| **数据源（物理瓶颈）** | 文件类 SFTP 轮询 JSONL：[TranscriptFollower.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Source/TranscriptFollower.swift#L1-L16)、[ChatLineFramer.swift](../Packages/HeelerKit/Sources/HeelerCore/Chat/ChatLineFramer.swift#L34-L38)；数据库/插件类：[OpenCodeRecordSource.swift](../Packages/HeelerKit/Sources/HeelerChatCore/OpenCode/OpenCodeRecordSource.swift#L118-L145)、[AmpRecordSource.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Amp/AmpRecordSource.swift#L36-L46)、[DevinRecordSource.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Devin/DevinRecordSource.swift#L78-L88) | 不消费 PTY 实时字节流；且 `JSONLLineFramer` 强制等到换行符 `0x0A` 才交付完整行 | Claude Code / `agy` / Codex 整块写盘，静默数秒后突然整段弹出 |
| **采集节奏** | [AgentChatStore.swift](../Packages/HeelerKit/Sources/HeelerDomain/Chat/Conversation/AgentChatStore.swift#L237-L244)、[L2530-L2650](../Packages/HeelerKit/Sources/HeelerDomain/Chat/Conversation/AgentChatStore.swift#L2530-L2650) | 活跃态固定轮询 `activeInterval = 1s`（JSONL）、`queryActiveInterval = 2s`（SQLite/RPC），空闲态 `4s`；`step()` 串行门控串联 `save()` 与后台扫描；未使用输出变更事件唤醒 | 即使增量写入型 Agent 也被卡成秒级大块跳变 |
| **Swift 解析与 Bridge 协议** | [ChatRowBuilder.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatRowBuilder.swift#L235-L240)、[ChatMarkdown.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatMarkdown.swift#L204-L207)、[L1035-L1036](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatMarkdown.swift#L1035-L1036)、[BridgeChats.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeChats.swift#L18)、[BridgeTimeline.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeTimeline.swift#L136-L173)、[SnapshotFeed.swift](../Packages/HeelerKit/Sources/HeelerAndroid/SnapshotFeed.swift#L11-L55)、[AppState.kt](app/app/src/main/java/dev/heeler/android/core/AppState.kt#L271-L298) | 1) `ChatRowBuilder` 在 `AgentChatStore.timeline` 内已全量跑 `ChatMarkdown.blocks(from:)`（48 KB 在 M 系列 Mac 需 ~100ms）；2) **隐蔽 `@MainActor` 热点**：`BridgeTimeline.swift:136,147` 每次构建快照都调用 `ChatMarkdown.plainText(source)`，其内部在 **`@MainActor` 无缓存重跑 `ChatMarkdown.blocks(from: source)`**；3) 每次变化全量序列化 200+ 条 `rows`/`messages`/`blocks` 大 JSON；4) `chat.blocks[source]` 以完整文本为 Key 永不淘汰，构成 **O(N²) 内存泄漏**；5) Android 主线程 `org.json.JSONObject` 全量反序列化 | 高频推流（15–60Hz）必然导致主线程 GC 暴涨、掉帧与内存膨胀 |
| **Compose UI 与列表** | [ChatTimeline.kt](app/app/src/main/java/dev/heeler/android/ui/ChatTimeline.kt#L127-L154)、[L224-L227](app/app/src/main/java/dev/heeler/android/ui/ChatTimeline.kt#L224-L227)、[L344-L360](app/app/src/main/java/dev/heeler/android/ui/ChatTimeline.kt#L344-L360)、[ChatScreen.kt](app/app/src/main/java/dev/heeler/android/ui/ChatScreen.kt#L149)、[ChatMarkdown.kt](app/app/src/main/java/dev/heeler/android/ui/ChatMarkdown.kt#L56-L63) | 无 `withFrameNanos` 打字机推进器、无光标与首字等待动效；`LaunchedEffect(newest?.id)` 不感知同行增高；`rows` 为空时直接隐藏 `Timeline`；高频变化下 `SelectionContainer` 反复重建选择树 | 生硬“整坨闪现”、新对话首条流式不可见、跟底体验割裂 |
| **视觉与基础栈代差** | [app/build.gradle.kts](app/build.gradle.kts)、[app/app/build.gradle.kts](app/app/build.gradle.kts)、[Theme.kt](app/app/src/main/java/dev/heeler/android/ui/Theme.kt#L100-L102) | Kotlin `2.1.0` + Compose BOM `2024.12.01`（Compose 1.7），缺少 Pausable Composition 与 `LazyLayoutCacheWindow`；代码块无语法高亮/复制按钮；毛玻璃为半透明纯色模拟 | 与 2026 旗舰 AI 客户端及 iOS Liquid Glass 质感差距显著 |

### 2. 各 CLI Agent 落盘行为差异（`herdr-core` 支持范围内）

| Agent 类型 | 宿主机落盘行为 | 代码依据 | 现状体感 |
| --- | --- | --- | --- |
| **Claude Code** | **整块落盘**：每个 content block 生成完才追加一行 JSONL | [ClaudeTranscriptRecord.swift](../Packages/HeelerKit/Sources/HeelerCore/Chat/Claude/ClaudeTranscriptRecord.swift#L76-L78)、[ClaudeTranscriptProjection.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Claude/ClaudeTranscriptProjection.swift#L1035-L1039) | “Working for Xs” 静默数秒 → 整段弹出 |
| **Antigravity CLI (`agy`)** | **整步落盘**：整个 step 结束后写一行且永不改写 | [AgyTranscriptReducer.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Agy/AgyTranscriptReducer.swift#L5-L9) | 整步结束后一次性弹出 |
| **Codex / Pi / OMP / Droid** | **整条记录落盘**：按完整 message / item 行追加 | [CodexRolloutRecord.swift](../Packages/HeelerKit/Sources/HeelerCore/Chat/Codex/CodexRolloutRecord.swift#L54-L62)、[PiTranscriptReducer.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Pi/PiTranscriptReducer.swift#L350) | 块状跳出 |
| **Grok / OpenCode / Amp** | **增量写入**：Grok 按 `chunkID` 拼接；OpenCode 原地更新 `openRows`；Amp 重读尾部 3 条 | [GrokTranscriptReducer.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Grok/GrokTranscriptReducer.swift#L480-L508)、[OpenCodeTranscriptReducer.swift](../Packages/HeelerKit/Sources/HeelerChatCore/OpenCode/OpenCodeTranscriptReducer.swift#L5-L7)、[AmpTranscriptReducer.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Amp/AmpTranscriptReducer.swift#L117-L119) | 数据源有增量，但被 1–2s 轮询和全量快照卡顿 |

---

## 三、目标端到端架构蓝图（v2 收敛版）

```text
┌─────────────────────────────────────────────────────────────────────────┐
│ Host (仅 herdr-core；Tmux / Herdr TUI / Rex 在 Android 边界完全移除)      │
│  ├─ 1. 带样式实时流: openChatViewer(at: address, as: .observe)           │
│  │     • 前置校验 corePin 与 record.columns > 0 && record.rows > 0       │
│  │     • 不抢焦点 / 不改尺寸；持续归还 outputConsumed credit              │
│  └─ 2. 权威落盘记录: TranscriptFollower (SFTP JSONL)                     │
└──────────────────────────┬──────────────────────────────────────────────┘
                           │ 单条复用 framed socket（零额外 SSH 连接）
┌──────────────────────────▼──────────────────────────────────────────────┐
│ Swift Core (Packages/HeelerKit)                                         │
│  ├─ [Step 1a] PTY 活动唤醒器：有输出字节 → 防抖 150ms 唤醒 poll()         │
│  ├─ [Step 1b] HerdrCoreLiveDraftController (PTY 带样式流 -> 草稿)        │
│  │   • MiniStyledScreen (处理首帧重绘 + 增量光标/擦除 + SGR 样式)        │
│  │   • RollingScrollAccumulator (保留滚出视口的正文，防 >1 屏截断)       │
│  │   • LiveDraftExtractor (复用 ANSI 样式规则裁剪 Claude/Codex/Agy Chrome│
│  │     + 检测工具调用边界分段重置 + 低置信度 .uncertain 退避)            │
│  ├─ ChatTimelineModel(parsesMarkdownBlocks: false) [Android 专属开关]    │
│  └─ HeelerBridge (仅接纳 serverKind == .herdrCore)                       │
│      ├── 低频快照: onEvent(json)                                         │
│      │   • assistant / plan / blocked 仅发原始 markdown，删 blocks 缓存  │
│      │   • 移除 @MainActor ChatMarkdown.plainText 无缓存调用             │
│      │   • ChatSnapshot 新增 isFromCache: Bool                           │
│      └── 高频快通道: onChatDelta(chatId, bytes) [Direct JNI ByteArray]   │
└───────────┬────────────────────────────────────────────┬────────────────┘
            │                                            │
┌───────────▼──────────────────────────┐  ┌──────────────▼────────────────┐
│ Android onEvent 分流                  │  │ Android onChatDelta 快通道    │
│ • 非 "chat" 事件：主线程同步处理      │  │ • 解析轻量 ChatDelta JSON     │
│   (reply/bonjour/hosts/warnings/单测  │  └──────────────┬───────────────┘
│    零竞态、零破坏)                    │                 │
│ • 仅 "chat" 快照：per-chat conflated  │                 │
│   Dispatchers.Default kotlinx.ser.   │                 │
└───────────┬──────────────────────────┘                 │
            └──────────────────┬─────────────────────────┘
                               ▼
              ┌─────────────────────────────────┐
              │ 有序 Per-Chat Reducer            │
              │ • 统一串行合并快照与 Delta       │
              │ • pendingHandoff 等 realRowId    │
              │   到达后按规范化纯文本偏移交接    │
              └────────────────┬────────────────┘
                               ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ Android Markdown & Compose UI (AGP 8.10–8.13 / Kotlin 2.2 / BOM 最新)   │
│  ├─ org.jetbrains:markdown + dev.snipme:highlights (Dispatchers.Default)│
│  │   → 输出既有 Block / Run / MarkdownTable 模型 (统一 ChatMarkdown.kt)  │
│  │   → 增强 CodeBlockCard (语言头 + 语法高亮 + 一键复制 + 横向滚动)       │
│  ├─ LazyColumn (LazyLayoutCacheWindow + Immutable 集合)                 │
│  │   • 历史消息：保持整条 Item (完整保留跨段 SelectionContainer 与菜单)  │
│  │   • 活跃流式 StreamingDraftItem：独立 Item 订阅 chatStreams[chatId]   │
│  │     (历史 200 条消息 0 重组；置于历史行之后、PendingBubble 之前)      │
│  ├─ TypewriterEngine (60/120Hz withFrameNanos + BreakIterator 字素安全) │
│  │   • 尾部 6 字素递减 alpha SpanStyle 柔光渐入 (全 API 28–37，零离屏)   │
│  │   • 呼吸流式光标 + Working 扫光 Shimmer + SmartFollowLatch            │
│  └─ [Phase 3 / M1] Haze 2.x Liquid Glass 悬浮毛玻璃 + 弹簧折叠 + 触感    │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## 四、Phase 0：工具链安全升级 + Android 仅保留 `herdr-core` 收口

### 1. 本机实测环境

- **Swift 工具链**：Apple Swift 6.4；Android 构建脚本使用 **Swift 6.4.3** Android SDK + **NDK r30**（无需大改）。
- **Android SDK 与 JDK**：本机 `~/Library/Android/sdk` 已安装 `platforms/android-37.0`、`platforms/android-37.2` 与 `build-tools/36.0.0`、`build-tools/37.0.0`；[scripts/common.sh](scripts/common.sh#L23-L25) 当前指向 `$WORK/android-sdk`（`android-35` / `build-tools/android-15`）与 `JDK 17`（系统 `PATH` 无默认 Java Runtime，依赖 `HEELER_JDK`）。

### 2. 工具链与依赖升级清单（修复 P0-6）

1. **版本基线（严格避免 AGP 9 破坏性断层）**
   - `Gradle`：保持现有 **`8.14.3`**（[gradle-wrapper.properties](app/gradle/wrapper/gradle-wrapper.properties)）
   - `AGP`：`8.7.3` → **`8.10.x–8.13.x`**（与 Gradle `8.14.3`、JDK 17/21、`org.jetbrains.kotlin.android` 插件完全兼容；避免 AGP 9 强制升级 Gradle 9 与移除旧插件 DSL）
   - `Kotlin`：`2.1.0` → **`2.2.x`**（最新稳定版）+ 新增 `org.jetbrains.kotlin.plugin.serialization`
   - `compileSdk`：`35` → **`36`**（满足新 Compose BOM 要求），**保持 `targetSdk = 35`、`minSdk = 28`**，避免激活无关的 Android 16/17 行为变更
2. **必须同步修改的全部 Gradle 模块**
   - [app/app/build.gradle.kts](app/app/build.gradle.kts)
   - [app/terminal-emulator/build.gradle.kts](app/terminal-emulator/build.gradle.kts#L9-L10)（当前硬编码 `compileSdk = 35`、`buildToolsVersion = "35.0.0"`）
   - [app/terminal-view/build.gradle.kts](app/terminal-view/build.gradle.kts#L12-L13)（当前硬编码 `compileSdk = 35`、`buildToolsVersion = "35.0.0"`）
   - 统一移除旧 `buildToolsVersion = "35.0.0"` 硬编码，交由 AGP 自动选取对应版本或随 `compileSdk = 36` 对齐。
3. **脚本一致性审计（全部引用 `common.sh` 的脚本）**
   - [scripts/common.sh](scripts/common.sh)：支持 `HEELER_ANDROID_SDK`（默认 `$WORK/android-sdk`）与 `HEELER_JDK`（兼容 JDK 17/21）；
   - [scripts/build-app.sh](scripts/build-app.sh)：移除硬编码 `35.0.0 -> android-15` 软链逻辑；
   - 一并校验 [scripts/build-apk.sh](scripts/build-apk.sh)、[scripts/smoke-bridge.sh](scripts/smoke-bridge.sh)、[scripts/setup.sh](scripts/setup.sh)、[scripts/emulator.sh](scripts/emulator.sh) 的 `BUILD_TOOLS`、`ANDROID_JAR`、`JDK` 引用，避免改一处崩四处。
4. **引入 `android/app/gradle/libs.versions.toml` 与核心依赖**
   - `androidx.compose:compose-bom`：升级至与 AGP 8.10–8.13 / `compileSdk = 36` 兼容的最新稳定 BOM（启用 Pausable Composition + `LazyLayoutCacheWindow`）
   - `org.jetbrains.kotlinx:kotlinx-serialization-json`（仅用于 `"chat"` 快照与 `onChatDelta`）
   - `org.jetbrains.kotlinx:kotlinx-collections-immutable`
   - `org.jetbrains:markdown`（纯 Kotlin CommonMark/GFM AST 解析器；开工前通过 `./gradlew dependencies` 校验 Maven 坐标与阿里云镜像可达性）
   - `dev.snipme:highlights`（多语言代码语法高亮，无重量级依赖）
   - `[Phase 3 / M1 接入]` `dev.chrisbanes.haze:haze` + `haze-glass` / `haze-blur`（`2.x`）
   - `androidx.activity:activity-compose` / `androidx.lifecycle:*` / `androidx.navigation:navigation-compose` 同步升至兼容最新稳定版。

### 3. Android 端彻底仅保留 `herdr-core` 收口设计

依据用户决策（**不保留 Tmux / Herdr TUI / Rex 基础连接**），采用**边界收口裁剪**策略——共享的 `HeelerDomain` / `HeelerTransport` 保持原样，保证上游 iOS App 与 CI 零回归：

1. **Swift `HeelerAndroid` Bridge 层收口**：
   - [HeelerBridge.swift](../Packages/HeelerKit/Sources/HeelerAndroid/HeelerBridge.swift)：
     - 传递给 `console.setHosts(...)` 前过滤掉非 `herdrCore` 记录（仅允许 `serverKind == .herdrCore`），移除 `onTmuxPathsResolved` 回调；
     - 若磁盘存在历史遗留的非 `herdrCore` 主机记录，在 `hosts` 快照中标记不可用/待移除提示（或拒绝建连，不静默崩溃）。
   - 清理非 `herdrCore` 分支与发现/引导/建连逻辑：
     - [BridgeNewHost.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeNewHost.swift)、[BridgeHostForm.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeHostForm.swift)、[BridgeHosts.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeHosts.swift)、[BridgeHostRows.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeHostRows.swift)、[BridgeHostDetail.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeHostDetail.swift)、[BridgeServerPage.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeServerPage.swift)、[BridgeSetupGuide.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeSetupGuide.swift)
     - [BridgeConsole.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeConsole.swift)、[BridgeAgentList.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeAgentList.swift)、[BridgeTerminalList.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeTerminalList.swift)、[BridgeNewAgent.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeNewAgent.swift)、[BridgeNewTerminal.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeNewTerminal.swift)、[BridgeTerminals.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeTerminals.swift)、[BridgeHostHelper.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeHostHelper.swift)、[BridgeUsage.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeUsage.swift)
     - 在 `BridgeNewHost` / `BridgeNewTerminal` / `BridgeNewAgent` / `BridgeServerPage` 中拒绝创建或操作 tmux / herdr-TUI / rex 服务器，直接返回 `refused` 与清晰本地化说明。
2. **Android Kotlin UI 层收口**：
   - [ServerPage.kt](app/app/src/main/java/dev/heeler/android/ui/ServerPage.kt)、[ServerPageModel.kt](app/app/src/main/java/dev/heeler/android/core/ServerPageModel.kt)、[ConsoleScreen.kt](app/app/src/main/java/dev/heeler/android/ui/ConsoleScreen.kt)：移除非 `herdr-core` 服务器类型文案、图标分支与引导入口。
3. **测试同步**：更新 `HeelerAndroidTests` 中依赖 tmux/herdr-TUI/rex 的测试夹具（或改为 `herdr-core` 夹具 + 非 `herdr-core` 拒绝断言）。

---

## 五、Phase 1（M3）：`herdr-core` 两步式真流式 + Swift 瘦身 + Direct JNI

### 1. 数据采集拆分：Step 1a（即时唤醒）→ Step 1b（带样式 PTY 草稿流）

鉴于 Critic 证实 [HerdrCoreChatTyping.swift](../Packages/HeelerKit/Sources/HeelerDomain/Console/HerdrCoreChatTyping.swift#L175-L177) 指出 `terminal.read(lines: 0)` **无 ANSI 样式且仅返回单屏视口**，放弃基于无样式纯文本的裁剪方案，改为两步递进：

#### Step 1a（零脆弱性、立即见效）：`.observe` 活动信号即时唤醒 `AgentChatStore`
- 在 `HerdrCoreConsoleProjection` 注入 `liveStreamIO` 时：
  - **严格前置守卫**：校验 `corePin`（防止 core 重启后读错同地址终端）与 `record.columns > 0 && record.rows > 0`（防止 `openChatViewer(as: .observe)` 抛异常）；
  - 当 `Chat 可见 && agent.status == .working && blocked.content == nil` 时开启 `.observe` 流，持续归还 `outputConsumed(count)` credit；
  - 收到任意 PTY 字节输出 → 防抖 `150–200ms` 立即唤醒 `AgentChatStore.poll()`（打破原有 `1s/2s` 固定盲等），静止期 0 额外 RPC。
- **直接收益**：Grok / OpenCode / Amp 立即实现亚秒级真流式；Claude Code / Codex / Agy 的块级落盘延迟大幅缩短，零屏幕解析误判风险。

#### Step 1b（真正逐字草稿流，先抓样本验证再全量上线）：带样式 PTY 虚拟屏幕 + 滚动累加器
- **直接复用 Step 1a 已打开的 `.observe` 字节流**（零额外 `terminal.read` RPC）：
  1. **`MiniStyledScreen`**（`Sources/HeelerChatCore/Streaming/MiniStyledScreen.swift`）：
     - 消化 `HerdrCoreFirstPaint` 首次完整重绘 + 后续增量字节流（处理基础 CSI 光标移动、擦除行/屏、换行滚动与 SGR 颜色/粗体/反显/背景色）；
     - 持续产出带完整 `ScreenStyle` 的 `ANSIScreen` 快照，并在发生向上滚屏时将**被顶出顶部的行**写入 `RollingScrollAccumulator`（去重行重叠，上限如 1000 行）。
  2. **`LiveDraftExtractor`**（纯函数，可 100% 脱离真机写 Swift 单测）：
     - **复用既有 ANSI 样式规则裁剪底部 Chrome**（零猜测纯文本）：
       - **Claude Code**：复用 [ClaudeDialogParser.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Blocked/ClaudeDialogParser.swift#L31-L65) 的 `background == nil` 实时输入框判定 + 底部横线与 Spinner 行裁剪；
       - **Codex**：复用 `CodexDialogParser` 的 `isBold && !isDim && !isReverse` 特征区分实时输入框与历史提示；
       - **Agy (`antigravity-cli`)**：复用 `AgyScreen` 的横线调色板与 `!style.isBold` 特征。
     - **长回复防截断**：在 `RollingScrollAccumulator + 当前可见正文` 合并缓冲中自底向上定位上边界锚点（最新用户 prompt / 上一条落盘 assistant 文本 / 工具调用结束行），保证 >1 屏（2000+ 字）回复完整不丢前半段。
     - **单 Turn 多块切换保护**：检测 Claude Code 等程序在同一个 `.working` Turn 内的“叙述文字 → 工具调用卡片 → 最终回复”切换（`⏺ Bash(...)`、`⎿`），在工具边界自动结束/重置草稿，避免把叙述与最终回复混拼为一条。
     - **安全阀**：若未命中预期带样式 Chrome（如进入 vim/pager/全屏弹窗），返回 `.uncertain` 隐藏草稿，杜绝脏数据污染。
- **准入门槛**：Step 1b 全面落地前，先通过真实 `herdr-core` 会话录制 Claude Code / Codex / Agy 在“长回复滚屏 + 穿插工具调用 + 代码块/Markdown 混合”下的 `.observe` 原始字节夹具，纳入 `LiveDraftExtractorTests`。

### 2. Seamless Handoff（规范化纯文本偏移映射）

针对“终端渲染态纯文本 ≠ JSONL 原始 Markdown 源码”的问题：
1. 每轮活跃生成分配单调 `streamGeneration: Int`，草稿虚拟 ID 为 `streaming:<turnId>:<gen>`。
2. 交接匹配与进度继承统一基于 **`normalizeForHandoff(text)`**（去除 Markdown 语法标记如 `**`、`` ` ``、`# `、围栏标记，并折叠连续空白）：
   - Swift 侧比较新落盘 `realRowId` 正式文本与活跃草稿的归一化前缀重叠度（命中阈值即发出 `op: "handoff"`，携带 `rowId`、`handoffTo: realRowId`、`seq`）；
   - Android 端 `TypewriterEngine` 将草稿已上屏的**归一化纯文本字素数**通过 `markdownToVisibleMap` 映射回 `realRowId` 对应 Markdown 结构的可见字素预算，做到**已显示文字纹丝不动、剩余字符平滑打完**。
3. 若重叠度不足（如用户长时间后台切回导致跳过大量输出），平滑淡出草稿并由正式行接管。

### 3. Swift Bridge 彻底瘦身（修复 P0-2 / P0-3 / P0-5a）

1. **真正跳过 Swift 端 `ChatMarkdown.blocks(from:)`**：
   - [ChatTimelineModel.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatTimelineModel.swift) 与 [ChatRowBuilder.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatRowBuilder.swift#L235-L240) 新增配置 `parsesMarkdownBlocks: Bool = true`（iOS 保持默认 `true`，零影响）；
   - Android `BridgeChats.swift` 传入 `parsesMarkdownBlocks: false`，从源头消除 Swift 侧对流式/长回复的重复 Markdown 解析。
2. **消除 `@MainActor` 未缓存热点与内存泄漏**：
   - [BridgeTimeline.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeTimeline.swift#L136-L147) **移除 `ChatMarkdown.plainText(source)` 调用**（该方法内部无缓存调用 `ChatMarkdown.blocks(from:)`），改为在 `MessageSnapshot` 下发原始 `markdown: String?`（`text` 字段在无 `markdown` 场景保留原值，或由 Kotlin 从 AST 派生供复制/搜索使用）；
   - 彻底删除 [BridgeChats.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeChats.swift#L18) 的 `chat.blocks: [String: [BridgeBlock]]` 无界字典。
3. **统一处理 `BridgeBlocked` 与契约测试（P0-3）**：
   - [BridgeBlocked.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeBlocked.swift) 的 `PieceSnapshot` 新增 `markdown: String?`，移除对 `BridgeBlock` 的依赖（让 [ChatBlocked.kt](app/app/src/main/java/dev/heeler/android/ui/ChatBlocked.kt) 与 `PlanRow` 共用同一套 Kotlin `ChatMarkdown` 渲染器）；
   - 同步更新 `BridgeEndToEndTests.swift`（约 L898、L999、L1014–1017）与 `BridgeUnitTests.swift`（约 L220–273）对 `blocks` / `runs` / `table` 的断言为新 `markdown` 契约。
4. **补齐缓存标记（P0-5a）**：
   - `ChatSnapshot`（[BridgeChats.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeChats.swift)）与 `ChatState`（[Model.kt](app/app/src/main/java/dev/heeler/android/core/Model.kt)）新增 **`isFromCache: Bool`**（取自 `conversation.isFromCache`）。
5. **新增 Direct JNI 快通道 `onChatDelta`**：
   - [HeelerBridge.swift](../Packages/HeelerKit/Sources/HeelerAndroid/HeelerBridge.swift#L16-L21)：`Output` 新增 `case chatDelta(Int, Data)`；
   - [JNIBridge.swift](../Packages/HeelerKit/Sources/HeelerAndroid/JNIBridge.swift#L14-L42)：查找并调用 `onChatDelta(I[B)V`（UTF-8 紧凑 JSON 字节数组）；
   - [HeelerCore.kt](app/app/src/main/java/dev/heeler/android/core/HeelerCore.kt#L7-L12)：`HeelerListener` 新增 `fun onChatDelta(chat: Int, bytes: ByteArray)`；
   - 同步更新 [BRIDGE.md](BRIDGE.md) 与 [proguard-rules.pro](app/app/proguard-rules.pro)。
   - 紧凑 Delta 协议格式：
     ```json
     {
       "op": "replace|append|handoff|clear",
       "rowId": "streaming:12",
       "handoffTo": "text:uuid-...",
       "seq": 42,
       "text": "当前增量或规范化草稿文本",
       "phase": "thinking|streaming|settling"
     }
     ```

### 4. Android 线程安全与有序 Per-Chat Reducer（修复 P0-4）

- **非 `"chat"` 事件保持主线程同步处理**：`reply`、`ready`、`fatal`、`hosts`、`console`、`bonjour`、`bonjourResolve`、`warnings` 及全部 9 个 `*.onSnapshot(JSONObject)` 单例**保持原有同步分发**——彻底规避 `Bonjour.kt` `LinkedHashMap` 并发崩溃，且 `AppStateStatusTest.kt` 零破坏。
- **仅 `"chat"` 快照走后台解码**：每个 `chatId` 配备独立的 conflated `Dispatchers.Default` 解码管线（`kotlinx.serialization`），大 JSON 解码与 Markdown AST 预计算全部离主线程执行。
- **同一个有序 Per-Chat Reducer 合并 `"chat"` 快照与 `onChatDelta`**：
  - 所有快照完成事件与 `onChatDelta`（按单调 `seq` 去重丢过期）进入同一单线程/互斥状态机；
  - 若 `op: "handoff"` 先于包含 `handoffTo` (`realRowId`) 的快照到达，Reducer 将其记入 `pendingHandoff` 并保留草稿显示，待对应快照合入后**原子完成进度继承并移除草稿**——绝不抢跑闪空！

---

## 六、Phase 2（M2）：Android 统一流式渲染引擎与打字机重构

### 1. 统一 Markdown 引擎（解决四层架构冲突）

- 新增 `android/app/app/src/main/java/dev/heeler/android/chat/StreamingMarkdownParser.kt`（运行于 `Dispatchers.Default`）：
  - 使用 **`org.jetbrains:markdown`（CommonMark/GFM AST）** 直接解析原始 `markdown` 字符串为**既有** `Block` / `Run` / `MarkdownTable` 数据模型（可按需扩展 `codeTokens` 字段承载高亮着色）；
  - 使用 **`dev.snipme:highlights`** 为代码块异步生成明暗双主题词法 Token，按 `(codeHash, language, isDark)` 缓存；
  - 对活跃流式文本执行**前缀稳定分块缓存**（按双换行 `\n\n` 与闭合代码围栏 ```` ``` ```` 切分，已封口前缀命中缓存不重解析；仅对尾部未封口块容错补全 ```` ``` ```` / `**` / `` ` ``，防止流式语法符号闪烁）。
- 完整复用并增强 [ChatMarkdown.kt](app/app/src/main/java/dev/heeler/android/ui/ChatMarkdown.kt)：
  - 100% 保留现有 iOS 一致排版（`4/12/16/24dp` 间距、引用竖条、任务复选框、等宽表格、`ChatLinkPolicy`）；
  - `PlanRow`（[ChatTimeline.kt](app/app/src/main/java/dev/heeler/android/ui/ChatTimeline.kt)）与 [ChatBlocked.kt](app/app/src/main/java/dev/heeler/android/ui/ChatBlocked.kt) 无缝共用同一套解析与渲染组件；
  - 新增 IDE 级 **`CodeBlockCard`**：顶部紧凑语言标签栏 + 一键复制按钮（点击切换勾号 1.5s + 触感反馈）+ JetBrains Mono + `Highlights` 语法高亮 + 横向丝滑滚动。

### 2. 合理的列表隔离与排版边界（修复 UI 回归与 P0-5b）

- **历史已落盘消息保持整条 Item**：不强制拆散段落，完整保留跨段落 `SelectionContainer` 长按划词、现有 `RowTextMenus`（复制整条消息）、`row.nested` 连续竖线、`prompts` 跳转索引及行间距 `spacing()`。
  - *仅在后续实机剖析证实某条超长回复（如 >4 KB）存在明显测量瓶颈时，再按需为超大消息做内部子块缓存。*
- **独立隔离 `StreamingDraftItem`**：在 `LazyColumn` 中单独作为独立 Item 订阅 `chatStreams[chatId]`，流式推进期间上面 200 条历史消息 **0 重组、0 测量**。
- **修复 `reverseLayout = true` 中的顺序**：`StreamingDraftItem` 固定插入在**已落盘历史行之后、未确认的用户排队 `PendingBubble` 之前**（避免挡在用户刚发送的排队消息下方）。
- **修复 [ChatScreen.kt](app/app/src/main/java/dev/heeler/android/ui/ChatScreen.kt#L149) 首消息不可见 Bug**：将挂载 `Timeline` 的条件改为：
  ```kotlin
  val hasContent = chat.rows.isNotEmpty() || chat.sending.isNotEmpty() || activeStream != null
  ```
  确保新对话第一条回复流式到达时立即挂载时间线。

### 3. 60/120Hz `TypewriterEngine` + 轻量柔光渐入

新增 `android/app/app/src/main/java/dev/heeler/android/chat/TypewriterEngine.kt` 与 `StreamingTextEffects.kt`：

1. **严格播放判定**：
   - `chat.isFromCache == true`、初次打开页面已存在的消息、`loadOlder` 拉取的旧消息 → **`revealed = Int.MAX_VALUE`（瞬间全量显示）**；
   - 仅页面打开后实时到达的 `StreamingDraftItem` 或新落盘 `Role.ASSISTANT` 行启用打字机；
   - 命中 `pendingHandoff` / `handoffTo` 时通过规范化纯文本偏移映射直接继承已揭示进度，**零重播**。
2. **Unicode 字素安全切分与帧同步自适应追赶**：
   - 使用 `java.text.BreakIterator.getCharacterInstance()` 计算字素边界，保护中英文混排、合字与 Emoji；
   - 基于 `withFrameNanos` 计算真实帧间隔 `dt`（自适应 60Hz / 90Hz / 120Hz），追赶公式：
     ```kotlin
     val rate = baseRate + backlog * 3.5f // baseRate ≈ 70 grapheme/sec，上限封顶，确保大块突发文本 0.5–1.2s 内追平
     ```
3. **Markdown-Safe 预算截断 + 全版本轻量柔光渐入**：
   - 基于已解析 `List<Block>` 按 `revealedGraphemeCount` 截断渲染（完整前置块复用；边界块截断 `runs`/代码行保留样式；表格按整行揭示防列宽抖动）；
   - **尾部柔光渐入（全 API 28–37 统一方案，无 AGSL 离屏开销）**：对边界块末尾 6 个字素施加递减 `alpha` `SpanStyle`（约 15 行代码，原生兼容多行折行、CJK 与明暗主题）；
   - **呼吸光标 & Thinking 扫光**：流式尾部渲染细光条/圆点呼吸光标；`agent.status == WORKING` 且草稿为空时，`TurnHeaderRow` 使用渐变扫光 Shimmer 展示 `"Thinking… / Working for 0:04"`；
   - **智能跟底锁（`SmartFollowLatch`）**：监听 `listState.interactionSource` 拖拽意图，跟底态下平稳随高度增长锚定底部；用户主动上滑超阈值立刻松开，绝不抢手势；
   - **选择树隔离**：活跃流式推进的单个节点暂不包 `SelectionContainer`，追平落盘稳定后自动恢复可选中。

---

## 七、Phase 3（M1，后置美化）：Liquid Glass (`Haze 2.x`)、微交互与 Baseline Profiles

在 M2 + M3 验证稳定达标后推进：

1. **真·实时毛玻璃（`dev.chrisbanes.haze` `2.x`）**
   - 在 [AgentScreen.kt](app/app/src/main/java/dev/heeler/android/ui/AgentScreen.kt) 与 [ChatScreen.kt](app/app/src/main/java/dev/heeler/android/ui/ChatScreen.kt) 根容器挂载 `rememberHazeState()`；
   - `LazyColumn` 标记 `.hazeSource(hazeState)` 并延伸绘制至顶部 Header 与底部 Composer Card 下方（利用 `contentPadding` 留出安全区）；
   - 将 [IosChrome.kt](app/app/src/main/java/dev/heeler/android/ui/IosChrome.kt) 的 `GlassCircle` / `GlassCapsule`、`ComposerCard`、`BlockedCard`、悬浮 `JumpControl` 统一切换为 `hazeGlass` / `hazeEffect`（`HazePerformanceMode.Balanced` + `glassRim` 描边），API 31+ 硬件加速，API 28–30 自动优雅降级为半透明底色。
2. **输入与微交互**
   - 升级输入框为 Compose 新一代 `BasicTextField(TextFieldState)`，改善中文 IME 组合输入与多行伸缩；
   - 折叠/展开 `TurnHeaderRow`、`GroupRow`、`ReasoningRow` 使用 `spring(dampingRatio = 0.85f, stiffness = 420f)` 与平滑旋转 Chevron；
   - 发送消息、复制代码、Blocked 审批、跳底按钮接入系统 `HapticFeedback`。
3. **Baseline Profiles**
   - 生成并打包 `baseline-prof.txt`，将 Markdown 解析、词法高亮、Compose 文本布局与 Haze 热路径做 AOT 预编译。

---

## 八、受影响文件清单

### 1. Swift / Bridge 层（`Packages/HeelerKit/`）

| 文件 | 变更类型 | 修改内容 |
| --- | --- | --- |
| `Sources/HeelerChatCore/Streaming/MiniStyledScreen.swift` | **新增 (1b)** | 轻量带样式虚拟屏幕缓冲器 + `RollingScrollAccumulator`（复用 `.observe` PTY 字节流） |
| `Sources/HeelerChatCore/Streaming/LiveDraftExtractor.swift` | **新增 (1b)** | 纯函数带样式屏幕裁剪与正文提取器（Claude / Codex / Agy，含工具调用分段与 `.uncertain` 退避） |
| `Sources/HeelerDomain/Chat/Streaming/HerdrCoreLiveDraftController.swift` | **新增 (1a/1b)** | 仅针对 `HerdrCoreConsoleProjection` 的 `.observe` 唤醒、带样式草稿流与规范化纯文本 Handoff |
| [ChatTimelineModel.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatTimelineModel.swift)、[ChatRowBuilder.swift](../Packages/HeelerKit/Sources/HeelerChatCore/Timeline/ChatRowBuilder.swift) | 修改 | 新增 `parsesMarkdownBlocks: Bool = true`（iOS 默认 `true`，Android 传 `false`） |
| [AgentChatStore.swift](../Packages/HeelerKit/Sources/HeelerDomain/Chat/Conversation/AgentChatStore.swift) | 修改 | 暴露流式草稿回调与活动唤醒入口，校验 `corePin` 与 `columns/rows > 0`，驱动 Handoff |
| [ConsoleStore.swift](../Packages/HeelerKit/Sources/HeelerDomain/Console/ConsoleStore.swift) | 修改 | 仅当 `hostProjection is HerdrCoreConsoleProjection` 时注入 `liveStreamIO` |
| [HeelerBridge.swift](../Packages/HeelerKit/Sources/HeelerAndroid/HeelerBridge.swift) | 修改 | 新增 `.chatDelta(Int, Data)`；仅放行 `serverKind == .herdrCore`；移除 `onTmuxPathsResolved` |
| [JNIBridge.swift](../Packages/HeelerKit/Sources/HeelerAndroid/JNIBridge.swift) | 修改 | 新增 `onChatDelta(I[B)V` 方法查找与回调分发 |
| [BridgeChats.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeChats.swift) | 修改 | 删除 `chat.blocks` 无界字典；`ChatSnapshot` 新增 `isFromCache`；传 `parsesMarkdownBlocks: false`；转发 `.chatDelta` |
| [BridgeTimeline.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeTimeline.swift) | 修改 | 移除 `@MainActor` 未缓存 `ChatMarkdown.plainText` 调用；`MessageSnapshot` 下发原始 `markdown` |
| [BridgeBlocked.swift](../Packages/HeelerKit/Sources/HeelerAndroid/BridgeBlocked.swift) | 修改 | `PieceSnapshot` 新增 `markdown: String?`，移除对 `BridgeBlock` 预解析的依赖 |
| `BridgeHosts.swift` / `BridgeHostRows.swift` / `BridgeHostDetail.swift` / `BridgeHostForm.swift` / `BridgeHostHelper.swift` / `BridgeNewHost.swift` / `BridgeServerPage.swift` / `BridgeSetupGuide.swift` / `BridgeConsole.swift` / `BridgeAgentList.swift` / `BridgeTerminalList.swift` / `BridgeNewAgent.swift` / `BridgeNewTerminal.swift` / `BridgeTerminals.swift` / `BridgeUsage.swift` | 裁剪 | 仅保留 `herdr-core`，移除/拒绝 tmux、herdr-TUI、rex 分支与创建/引导路径 |
| `Tests/HeelerChatCoreTests/LiveDraftExtractorTests.swift` | **新增** | 真实 `herdr-core` `.observe` 字节流夹具测试（Claude/Codex/Agy 多屏滚动、工具切换、退避） |
| `Tests/HeelerAndroidTests/BridgeChatDeltaTests.swift`、`BridgeEndToEndTests.swift`、`BridgeUnitTests.swift` | 新增/修改 | 验证 `onChatDelta`、`isFromCache`、`herdr-core` 唯一后端限制，更新 `blocks` → `markdown` 契约断言 |

### 2. Android / Kotlin 层（`android/`）

| 文件 | 变更类型 | 修改内容 |
| --- | --- | --- |
| [scripts/common.sh](scripts/common.sh)、[scripts/build-app.sh](scripts/build-app.sh)、[scripts/build-apk.sh](scripts/build-apk.sh)、[scripts/smoke-bridge.sh](scripts/smoke-bridge.sh)、[scripts/setup.sh](scripts/setup.sh)、[scripts/emulator.sh](scripts/emulator.sh) | 修改 | 统一 JDK/SDK 路径与工具版本，移除 `35.0.0 -> android-15` 硬编码软链 |
| [app/build.gradle.kts](app/build.gradle.kts)、[app/app/build.gradle.kts](app/app/build.gradle.kts)、[app/terminal-emulator/build.gradle.kts](app/terminal-emulator/build.gradle.kts)、[app/terminal-view/build.gradle.kts](app/terminal-view/build.gradle.kts)、`app/gradle/libs.versions.toml` | 修改/新增 | 统一升级 AGP `8.10–8.13`、Kotlin `2.2.x`、Compose BOM 最新稳定版、`compileSdk = 36`（保持 `targetSdk = 35`）；接入 `kotlinx-serialization`、`kotlinx-collections-immutable`、`org.jetbrains:markdown`、`dev.snipme:highlights`、`haze` (M1) |
| [HeelerCore.kt](app/app/src/main/java/dev/heeler/android/core/HeelerCore.kt)、[proguard-rules.pro](app/app/proguard-rules.pro) | 修改 | 新增 `onChatDelta(chat: Int, bytes: ByteArray)` 并配置 R8 保留规则 |
| [AppState.kt](app/app/src/main/java/dev/heeler/android/core/AppState.kt)、[Model.kt](app/app/src/main/java/dev/heeler/android/core/Model.kt) | 修改 | 非 `"chat"` 事件保持主线程同步；仅 `"chat"` 快照走 per-chat `Dispatchers.Default` 解码并与 `onChatDelta` 汇入同一有序 reducer；`ChatState` 补齐 `isFromCache` 与 `markdown` |
| `app/app/src/main/java/dev/heeler/android/chat/StreamingMarkdownParser.kt` | **新增** | `Dispatchers.Default` 基于 `org.jetbrains:markdown` + `dev.snipme:highlights` 解析至现有 `Block`/`Run`/`MarkdownTable`，带前缀稳定缓存与未闭合语法容错 |
| `app/app/src/main/java/dev/heeler/android/chat/TypewriterEngine.kt` | **新增** | 60/120Hz `withFrameNanos` 自适应追赶 + `BreakIterator` 字素安全 + 规范化纯文本 Handoff 映射 |
| `app/app/src/main/java/dev/heeler/android/chat/StreamingTextEffects.kt` | **新增** | 全版本尾部 6 字素递减 alpha `SpanStyle`、呼吸光标、Working 扫光 Shimmer |
| [ChatMarkdown.kt](app/app/src/main/java/dev/heeler/android/ui/ChatMarkdown.kt) | 重构 | 增加 `CodeBlockCard`（语言头 + 语法高亮 + 一键复制）与 `revealBudget` 预算截断，保留全部 iOS 排版细节 |
| [ChatBlocked.kt](app/app/src/main/java/dev/heeler/android/ui/ChatBlocked.kt) | 修改 | 消费 `PieceSnapshot.markdown` 复用 Kotlin `ChatMarkdown` |
| [ChatTimeline.kt](app/app/src/main/java/dev/heeler/android/ui/ChatTimeline.kt) | 重构 | 历史消息保持整条 Item；隔离 `StreamingDraftItem`（位于历史行后、`PendingBubble` 前）；`SmartFollowLatch`；流式期间禁用选择树 |
| [ChatScreen.kt](app/app/src/main/java/dev/heeler/android/ui/ChatScreen.kt) | 修改 | 修复 `rows` 为空时 `activeStream != null` 仍挂载 `Timeline`；M1 升级 `TextFieldState` |
| [ServerPage.kt](app/app/src/main/java/dev/heeler/android/ui/ServerPage.kt)、[ServerPageModel.kt](app/app/src/main/java/dev/heeler/android/core/ServerPageModel.kt)、[ConsoleScreen.kt](app/app/src/main/java/dev/heeler/android/ui/ConsoleScreen.kt) | 裁剪 | 移除非 `herdr-core` UI 分支与引导 |
| [AgentScreen.kt](app/app/src/main/java/dev/heeler/android/ui/AgentScreen.kt)、[IosChrome.kt](app/app/src/main/java/dev/heeler/android/ui/IosChrome.kt) | 修改 (M1) | Haze 2.x Liquid Glass 悬浮毛玻璃、弹簧折叠动效与触感反馈 |
| [BRIDGE.md](BRIDGE.md) | 修改 | 更新 `onChatDelta`、`isFromCache`、`markdown` 字段及仅支持 `herdr-core` 契约说明 |
| `app/app/src/test/java/dev/heeler/android/chat/TypewriterEngineTest.kt`、`StreamingMarkdownParserTest.kt`、`PerChatStreamReducerTest.kt` | **新增** | 覆盖字素切分、追赶收敛、Handoff 偏移映射与乱序/抢跑合并、缓存历史不重播、未闭合围栏容错 |

---

## 九、风险控制与防踩坑矩阵

| 风险点 | 防御措施 |
| --- | --- |
| **阿里云镜像与 Maven 构件可达性** | Phase 0 立即执行 `./gradlew dependencies` 实测 `AGP 8.10–8.13` / `Kotlin 2.2.x` / `Compose BOM` / `org.jetbrains:markdown` / `dev.snipme:highlights` / `haze` 坐标；镜像缺失自动 fallback `google()` / `mavenCentral()` |
| **iOS 上游 CI 与行为回归** | `herdr-core` 裁剪仅发生在 `HeelerAndroid` Bridge 与 Android UI，不删 `HeelerDomain`/`HeelerTransport`；`parsesMarkdownBlocks` 默认 `true`；全跑 `make check-invariants` 与 macOS `swift test` |
| **`.observe` 核心重启或零尺寸异常** | 强制绑定 `corePin`，打开前校验 `record.columns > 0 && record.rows > 0`，并持续归还 `outputConsumed` credit |
| **多块 Turn / 长滚屏 / 工具输出混淆** | `MiniStyledScreen` 保留 ANSI 样式，`RollingScrollAccumulator` 保存滚出视口行，遇到工具调用边界重置草稿，不置信即返回 `.uncertain` |
| **跨通道 Handoff 抢跑闪空** | `"chat"` 解码与 `onChatDelta` 统一经由 per-chat reducer 串行合并，`pendingHandoff` 必须等到 `realRowId` 入列才原子切换 |
| **历史遗留非 `herdr-core` 主机记录** | 启动加载后在 Bridge 边界安全屏蔽并提示不支持/需移除，禁止空指针或静默卡死 |
| **R8 混淆与 `Bonjour` 线程安全** | [proguard-rules.pro](app/app/proguard-rules.pro) 保留 `HeelerListener.onChatDelta` 与 `@Serializable` DTO；非 `"chat"` 事件留主线程同步 |

---

## 十、分阶段测试与可执行验收标准

1. **Phase 0 可执行门槛**：
   - `./gradlew dependencies` 全部解析成功；
   - `android/app/terminal-emulator`、`terminal-view`、`app` 在 `compileSdk = 36` / `targetSdk = 35` 下编译通过；
   - `HeelerAndroidTests` 确认非 `herdr-core` 创建/连接被拒绝、`herdr-core` 正常。
2. **Swift 自动化测试**：
   - `swift test --filter 'LiveDraftExtractorTests|BridgeChatDeltaTests|BridgeEndToEndTests|BridgeUnitTests'` 全绿；
   - `make check-invariants`、`make check-test-membership`、`python3 scripts/check-localizations.py`、`python3 scripts/generate-wire-types.py --check --schema scripts/herdr-schema.json` 全绿。
3. **Android 自动化测试与构建**：
   - `./gradlew :app:testDebugUnitTest`（含既有 `AppStateStatusTest` 与新增 `TypewriterEngineTest` / `StreamingMarkdownParserTest` / `PerChatStreamReducerTest`）全绿；
   - `android/scripts/build-app.sh debug` 与 `release`（含 R8）成功产出包含 `libheelerandroid.so`、`assets/helper.zlib`、`assets/i18n/zh-Hans.json` 的 APK。
4. **真机 / 模拟器体验验收红线（`herdr-core` 实测）**：
   - **首字延迟（TTFT）**：Claude Code / Codex / Agy 桌面终端吐字后，手机 Chat 页 **< 250ms** 开始流式显示；
   - **长回复多屏不截断 & 工具边界清晰**：连续输出 2000+ 字（>1 终端屏）含多段代码块与穿插工具调用，无前半段丢失、无工具日志混入；
   - **无缝交接**：落盘瞬间已显示段落零闪烁、零跳动、零重头打字；新对话首条回复在 `rows` 为空时正常显示；
   - **帧率与内存**：流式期间历史 200 条消息 0 重组，GPU 帧时间稳定低于 **16.6ms (60Hz) / 8.3ms (120Hz)**，无 `chat.blocks` 式内存增长；上滑查看历史顺滑不抢手势；
   - **视觉质感（M1）**：悬浮 Header/Composer/跳底按钮实时模糊折射，代码块具备清晰语法高亮与一键复制，Working 态呈现柔和扫光。

---

## 十一、准备状态与启动指令

所有关键决策与审核阻断项已全部闭环落档：
1. **后端范围已锁定**：Android 端彻底仅保留 `herdr-core`（不保留 Tmux / Herdr TUI / Rex 基础连接，在 `HeelerAndroid` 与 Android UI 边界收口，零影响上游 iOS）。
2. **技术路线已收敛**：AGP `8.10–8.13` + Kotlin `2.2.x` + `compileSdk = 36`（`targetSdk = 35`）+ `.observe` 带样式流（Step 1a → 1b）+ `org.jetbrains:markdown` / `dev.snipme:highlights` + 轻量 alpha 柔光渐入 + 有序 per-chat reducer + `Haze 2.x`（M1 后置）。

> 回复 **“开始实施”** 后，我将严格按项目规范通过 `rodeo worktree` 创建独立分支，从 **Phase 0（工具链升级 + `herdr-core` 收口）** 开始逐阶段实施并验证。
