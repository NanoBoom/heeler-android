# Heeler Android 国际化（i18n）架构与实施方案

> 版本：**v2（结合全仓架构复盘修订）**
> 状态：**已完成（Phase 0–5 全量验收通过）**
> 更新时间：2026-12-24
> 适用范围：`android/` 与 `Packages/HeelerKit/` 非 Apple 平台路径（`#if !canImport(Darwin)`）
> 关联文档：[BRIDGE.md](BRIDGE.md) · [NOTES.md](NOTES.md) · [README.md](README.md)

---

## 一、背景与核心决策

| 决策项 | 选定方案 |
| --- | --- |
| 总体路线 | **方案 B：全栈原生 i18n** —— Android Kotlin/Compose 标准资源体系 + Swift Core（`libheelerandroid.so`）原生 `String(localized:)` 查表 |
| 默认语言策略 | **跟随系统，英文兜底（Follow System → `en` fallback）** |
| 首期支持语言 | **English (`en`)**、**简体中文 (`zh-Hans`)** |
| Android 语言偏好单一事实源 | **API 33+ 直接使用系统 `android.app.LocaleManager`**（零 `androidx.appcompat` 依赖）；**API 28–32** 回退 `SharedPreferences` + `attachBaseContext()` |
| Swift 运行时区域同步 | 由 `HeelerLocalization.currentLocale` 统一维护（受锁保护），替代运行时 `setenv("LANG")` 绕道 |
| Swift 工具链部署策略 | **项目内隔离（`android/.work/`）** —— 零写入 `~/Library/`、不使用 Homebrew |
| 与重构协同 | **前置执行 Phase 0**：先将 `SettingsScreen.kt` 从 `OverlayNetworks.kt` 拆出，并改造 `AppState` 错误/告警为结构化错误码 |
| 平台隔离原则 | 所有 Swift 本地化兼容代码严格置于 `#if !canImport(Darwin)` 内，不改变 iOS/macOS 现有构建与运行行为 |
| 长期可扩展性 | [Localizable.xcstrings](../Sources/Heeler/Resources/Localizable.xcstrings) 已内置 `en`、`zh-Hans`、`zh-Hant`、`ja`，未来扩展语言只需新增资源目录与导出目标 |

---

## 二、代码现状与架构复盘要点

### 1. 双层文案分布

- **Layer 1：Kotlin / Jetpack Compose UI 层**（`android/app/app/src/main/java/dev/heeler/android/`）
  - 共 **53** 个 `.kt` 文件（约 **17,100** 行）；当前 [strings.xml](app/app/src/main/res/values/strings.xml) 仅含 `app_name`，[terminal-view/strings.xml](app/terminal-view/src/main/res/values/strings.xml) 含 3 条（`Paste` / `Copy` / `More…`）。
  - 剔除自动生成的图标文件（`Glyphs.kt`）后，硬编码 UI 可见文案约 **340–400** 条（约 **291** 条可直接精确命中 `Localizable.xcstrings` 原文）。
- **Layer 2：Swift Core（`libheelerandroid.so`）**
  - `Packages/HeelerKit/Sources/HeelerAndroid/` 含 **595** 处 `String(localized:)`，`Packages/HeelerKit/Sources/` 共 **3,562** 处。
  - `HostDetail.kt`、`NewHost.kt`、`EditHost.kt`、`ServerPage.kt`、`HostHelper.kt`、`HostUpdates.kt`、`SetupGuide.kt`、`UsageScreen.kt`、`UsageSheets.kt`、`OverlayNetworks.kt` 等核心页面文案几乎全部由 Swift JSON 快照下发。
  - 原缺口：[Localization.swift](../Packages/HeelerKit/Sources/HeelerPlatformCompat/Localization.swift) 在非 Apple 平台直接返回 `value.english`。

### 2. `Localizable.xcstrings` 与 Android Bridge 叠加词典统计

- 总键数：**4,873**；`zh-Hans` 可翻译键：**4,832**（**0 缺失**、**0 复杂复数/variation 变体**，其中 3,767 条静态文本、1,065 条带参数模板）。
- Android Bridge 独占词典 [bridge-zh-Hans.json](i18n/bridge-zh-Hans.json)：**19** 条（补齐仅存在于 `HeelerAndroid` 而不在 iOS `Localizable.xcstrings` 中的字符串，如 `Add Host with 1 Server` / `Turn On 1 Server` / `Route 1` 及部分 Bridge 错误文案），合并导出总计 **4,851** 条。
- 英文源占位符仅 **4 种**：`%@` (1,069)、`%lld` (280)、`%d` (9)、`%llu` (4)，无浮点宽度修饰符。
- 简体中文含 **307 处位置参数重排**（`%1$@`–`%5$@`、`%1$lld`–`%3$lld`），例如：
  - EN: `%@ %@ keeps working on %@.`
  - ZH: `%3$@ 上的 %1$@ %2$@ 仍可继续使用。`
- 术语沿用 iOS 官方 `zh-Hans` 译名：

| 英文源 | 简体中文译名 | 英文源 | 简体中文译名 |
| --- | --- | --- | --- |
| Agents | Agent | Add Host | 添加主机 |
| Terminals | 终端 | Host Helper | Host Helper |
| Usage | 用量 | New Agent | 新建 Agent |
| Hosts | 主机 | New Terminal | 新建终端 |
| Settings | 设置 | Usage Limits | 用量限额 |
| Overlay Networks | 叠加网络 | Can't Connect | 无法连接 |
| SSH Identity | SSH 身份 | Connected / Not Connected | 已连接 / 未连接 |
| Device Key | 设备密钥 | Blocked / Working / Done / Idle | 待处理 / 工作中 / 完成 / 空闲 |

### 3. v2 架构复盘修正的 7 个关键问题

1. **消除 Android 13+ 双源冲突**：不再同时维护 `locales_config.xml` 与 `SharedPreferences`；API 33+ 直接以系统 `LocaleManager` 为唯一事实源。
2. **消除运行时 `setenv("LANG")` 绕道**：在 `HeelerLocalization` 中直接维护线程安全的 `currentLocale: Locale`，`UsageDays.deviceLocale` 直接读取。
3. **防止 `Application` 单例缓存旧语言**：`AppState.kt` 的 `CoreState.Fatal` 与 `_warnings` 改为结构化错误码 + 参数，在 Compose 层通过 `stringResource()` 实时解析。
4. **控制 `HeelerPlatformCompat` 编译放大效应**：`HeelerPlatformCompat` 被全部 6 个核心 Target（617 文件 / 24.3 万行）隐式依赖，每次改动会触发全量 Android 重编；先在本机用 `swift test` 秒级跑通全量占位符单元测试再执行 `build-jni.sh`，且未 `configure()` 时保持英文以保证 Linux 测试零回归。
5. **明确 `Watch.resend()` 覆盖与 `BridgeError` 盲区**：`HeelerBridge.watches` 统一托管 `chats`、`terminals`、`newAgentWatches` 与全部主快照，一次 `resend()` 即全量重发；对用户可见的硬编码英文 `BridgeError` 补 `String(localized:)`，内部协议错误保持英文。
6. **修正与重构计划的顺序倒置**：先拆出独立的 `SettingsScreen.kt`，再挂载「通用 → 语言」设置项，避免继续膨胀 `OverlayNetworks.kt`。
7. **派生资产归属与工具链完全隔离**：`zh-Hans.json` 输出到 `android/.work/assets/i18n/`（不入 Git，由 `build-app.sh` 合并 `Localizable.xcstrings` 与 `android/i18n/bridge-zh-Hans.json` 生成）；Swift 工具链与 SDK 全部项目内隔离到 `android/.work/`。

---

## 三、总体架构设计

### 1. 数据与资源流

```mermaid
flowchart LR
    XC["Sources/Heeler/Resources/<br/>Localizable.xcstrings"] --> PACK["android/scripts/<br/>pack-i18n.py"]
    OV["android/i18n/<br/>bridge-zh-Hans.json"] --> PACK
    PACK --> JSON[".work/assets/i18n/<br/>zh-Hans.json（不入 Git）"]
    JSON --> RES["AppResources.extractResources()<br/>noBackupFilesDir/resources/i18n/"]
    RES --> BRIDGE["HeelerBridge<br/>init(locale, resourcesDir) / app.locale"]
    BRIDGE --> LOC["HeelerPlatformCompat/<br/>Localization.swift<br/>查表 + currentLocale"]
    LOC --> WATCH["HeelerBridge.watches<br/>全量 resend()"]
    WATCH --> UI["Kotlin / Compose UI"]
    XML["values/strings.xml<br/>values-b+zh+Hans/strings.xml"] --> UI
```

### 2. 语言决策与回退规则

- 应用内 UI 选项枚举 `AppLanguage`：
  - `SYSTEM("system")` —— **默认**
  - `ENGLISH("en")`
  - `SIMPLIFIED_CHINESE("zh-Hans")`
- 有效语言解析规则：
  1. 若已明确选择 `en` 或 `zh-Hans`，直接使用。
  2. 若为 `system`，读取系统首选 Locale：
     - 当 `language == "zh"` 且（`script == "Hans"`，或未指定 `script` 且 `country` 为 `"CN"` / `"SG"`，并排除 `Hant` / `TW` / `HK` / `MO`）→ 解析为 `"zh-Hans"`。
     - 其他所有情况（包括 `en`、未知语言、首期未支持的 `zh-Hant` / `ja`）→ 一律回退 `"en"`。
- `Locale` 映射：`"zh-Hans"` ↔ `Locale(identifier: "zh_CN")`，`"en"` ↔ `Locale(identifier: "en_US")`。

---

## 四、Layer 1 详细设计：Android / Kotlin 侧

### 1. 资源目录与系统语言声明

- `android/app/app/src/main/res/values/strings.xml`：全量英文基准文案（默认兜底）。
- `android/app/app/src/main/res/values-b+zh+Hans/strings.xml`：全量简体中文文案（`minSdk = 28` 原生支持 BCP-47，不会误匹配 `zh-TW` / `zh-HK`）。
- `android/app/terminal-view/src/main/res/values-b+zh+Hans/strings.xml`：终端文本选择菜单 3 条文案（`粘贴` / `复制` / `更多…`）。
- `android/app/app/src/main/res/xml/locales_config.xml`：声明 `en`、`zh-Hans`，并在 [AndroidManifest.xml](app/app/src/main/AndroidManifest.xml) `<application>` 挂载 `android:localeConfig="@xml/locales_config"`。

### 2. 单一事实源语言管理（`core/AppLocale.kt`）

- **不引入 `androidx.appcompat`**，保持轻量 `ComponentActivity` 架构。
- **API 33+**：
  - 直接通过 `context.getSystemService(LocaleManager::class.java)` 读写 `applicationLocales`：
    - 「跟随系统」→ `LocaleList.getEmptyLocaleList()`
    - `English` → `LocaleList.forLanguageTags("en")`
    - `简体中文` → `LocaleList.forLanguageTags("zh-Hans")`
  - 系统设置「应用语言」与 App 内切换共享同一数据源，无脑裂冲突；`MainActivity` 通过 `configChanges` 原地处理语言切换，消除黑屏闪烁。
- **API 28–32**：
  - 使用 `SharedPreferences` 持久化偏好，在 `HeelerApplication` 与 `MainActivity.attachBaseContext()` 中包装对应 `Configuration` Context。
- **启动同步**：`AppState.start()` 读取 `AppLocale.effectiveLanguageTag(context)` 传入 Swift `Configuration.locale`（同时保留初始 `LANG` 环境变量设置以兼容旧 `.so`）。

### 3. `AppState` 结构化错误/告警码（避免旧语言残留）

- `CoreState.Fatal` 携带结构化原因（`SecretKeyRead` / `CoreLoad` / `CoreStart` / `BridgeMessage`）而非预拼装英文句子。
- `_warnings` 存储 `AppWarningCode` / 可选原始消息，由 `HeelerApp.kt` 中的 `Warnings()` Composable 通过 `stringResource()` 实时解析。

### 4. 设置页入口与无感热切换流程

- 在独立的 `ui/SettingsScreen.kt` 中提供 **`General / 通用`** 分组与 **`Language / 语言`** 行项（展示：`Follow System / 跟随系统`、`English`、`简体中文`）。
- **切换流程（不断开 SSH / 终端连接）**：
  1. 通知 Swift `AppState.setLocale(effectiveTag)`（发送 `app.locale` 切换词典与 `currentLocale` 并重推全量快照）；
  2. 写入偏好（API 33+ 调用 `LocaleManager.applicationLocales = ...`，API 28–32 写入 `SharedPreferences`）；
  3. API 28–32 显式调用 `activity.recreate()`（API 33+ 由 `MainActivity.onConfigurationChanged` 原地刷新，无 Window 重建）。
  4. 由于 `AppState` 与 `libheelerandroid.so` 存活于 `HeelerApplication` 进程单例，SSH 与终端会话不断线。

### 5. Kotlin UI 改造约束

- 枚举重构：`HomeTab`（`IosChrome.kt`）与 `HostGroup`（`Model.kt`）改用 `@StringRes val titleRes: Int`。
- 自动化保护：所有 `Modifier.testTag(...)` **保持英文常量不变**（确保 `smoke-app.sh` 稳定）；无障碍 `contentDescription` 同步本地化。
- 占位符规范：Android 带参文案统一使用位置参数（`%1$s`、`%1$d`）。
- 禁止静态缓存：不在 `object` 或非响应式常量中缓存已解析译文。

---

## 五、Layer 2 详细设计：Swift Core 与 JNI 协议改造

### 1. 派生词典脚本与打包（`android/scripts/pack-i18n.py`）

- 与 `pack-helper.py` 对齐，由 `android/scripts/build-app.sh` 自动调用，将 `Localizable.xcstrings` 与可选叠加词典 `android/i18n/bridge-<lang>.json` 合并输出到 **git-ignored 的 `$WORK/assets/i18n/zh-Hans.json`**（4,851 条，不提交进仓库）。
- `--check` 校验模式：
  - 校验 `values/strings.xml` 与 `values-b+zh+Hans/strings.xml` 的 key 完全一致；
  - 校验 Android `%1$s` / `%1$d` 占位符集合与类型一致；
  - 校验导出的 `zh-Hans.json` 及 `bridge-zh-Hans.json` 占位符与英文 key 一致（含位置参数重排合法性、空值及重复键检查）。
- **运行时解包**：`AppResources.extractResources(context)` 每次启动原子拷贝 `helper.zlib` 与 `assets/i18n/*.json` 到 `noBackupFilesDir/resources/` 并通过 `resourcesDir` 传给 Swift。

### 2. 原生查表引擎（`Packages/HeelerKit/Sources/HeelerPlatformCompat/Localization.swift`）

仅在 `#if !canImport(Darwin)` 下生效：

- **`StringInterpolation` 精确匹配占位符规则**：保留格式键 `key`、有序参数数组 `arguments: [String]` 与英文回退文本 `english`，覆盖 `Int32`/`Int16`/`Int8` → `%d`、`some UnsignedInteger` → `%llu`、`some SignedInteger` → `%lld`、`some BinaryFloatingPoint` → `%lf`、`some Any` → `%@`，字面量 `%` 转义为 `%%`。
- **线程安全全局状态 `HeelerLocalization`**：
  - `currentLocale: Locale` 默认 `en_US`，切换语言时同步更新（`"zh-Hans"` → `zh_CN`，`"en"` → `en_US`）。
  - `configure(resourcesDir:language:)` / `setLanguage(_:)` 支持运行时切换与安全语言标签校验（拒绝 `..` 与非法路径字符）。
  - `translate(key:arguments:fallback:)` 使用纯 Swift 安全格式化器替换 `%%`、顺序与位置占位符，越界或异常时安全回退 `fallback`。
  - 未调用 `configure()` 时默认英文直出，确保现有 Linux 单元测试零破坏。

### 3. JNI 协议扩展（`HeelerBridge.swift` & `android/BRIDGE.md`）

保持协议版本 `1` 向后兼容：

1. **`Configuration` 新增可选字段 `locale: String?`**（缺省 `"en"`），在 `HeelerBridge.init` 中于 `makeCore(configuration)` 之前调用 `HeelerLocalization.configure(...)`。
2. **新增命令 `app.locale`**：调用 `HeelerLocalization.setLanguage(locale)` 并对 `watches` 执行全量 `watch.resend()`。
3. **`BridgeUsage.swift`**：`UsageDays.deviceLocale` 读取 `HeelerLocalization.currentLocale`（未配置时保留 `LANG` 兜底）。
4. **`BridgeError`**：对直接展示给用户的拒绝/失败文案补齐 `String(localized:)`；纯内部协议错误保持英文。
5. 同步更新 [BRIDGE.md](BRIDGE.md)。

### 4. 已知边界

`CheckoutChanges.swift:180`（`RelativeDateTimeFormatter`）、`DeviceKeyCertificate.swift:258`（`DateComponentsFormatter`）与 `UsageAccountFile.swift:61`（`ListFormatter`）的 `corelibs-foundation` 英文回退保持在后续平台兼容性改进中统一跟进。

---

## 六、Swift 工具链项目内隔离方案（`android/.work/`）

严格遵守**不污染全局用户环境、零写入 `~/Library/`、不使用 Homebrew**的约束，所有原生构建工具链全部隔离在 git-ignored 的 `android/.work/` 内：

| 组件 | 隔离路径 | 获取与安装方式 |
| --- | --- | --- |
| Swift `6.4.3` toolchain | `android/.work/swift-toolchain/` | `pkgutil --check-signature` 校验后执行 `pkgutil --expand-full` 解包 |
| `swift-6.4.3-RELEASE_android` SDK | `android/.work/swift-sdks/` | `swift sdk install --swift-sdks-path "$WORK/swift-sdks"` 安装并执行 `setup-android-sdk.sh` |
| Android NDK `r30` | `android/.work/ndk/android-ndk-r30/` | 官方 zip 解压 |
| `libssh2.a` | `android/.work/native/android-arm64/lib/libssh2.a` | `android/scripts/build-native.sh android` |
| `libtailscale.so` | `android/.work/overlay-native/android-arm64/libtailscale.so` | 复用既有构建产物 |

---

## 七、分阶段实施计划（Phase 0 – Phase 5）

- [x] **Phase 0：前置解耦（纯 Kotlin，快速验证）** —— PR #1
  - 从 `OverlayNetworks.kt` 拆出独立 `SettingsScreen.kt`；
  - 改造 `AppState.kt` 中 `CoreState.Fatal` 与 `_warnings` 为结构化错误/告警码。
- [x] **Phase 1：词典脚本与 `Localization.swift` 单测先行** —— PR #2
  - 编写 `android/scripts/pack-i18n.py`（导出到 `.work/assets/i18n/` + `--check`）并接入 `build-app.sh`；
  - 实现 `Packages/HeelerKit/Sources/HeelerPlatformCompat/Localization.swift` 并通过全量占位符单测。
- [x] **Phase 2：隔离部署 Swift 工具链并重编 `libheelerandroid.so`** —— PR #3
  - 改造 `common.sh` / `build-jni.sh` 支持 `HEELER_SWIFT_TC` 与 `HEELER_SWIFT_SDKS`；
  - 在 `android/.work/` 隔离部署 Swift 6.4.3、Android SDK、NDK r30，编译产出 `libheelerandroid.so`；
  - 改造 `HeelerBridge.swift`（`Configuration.locale` + `app.locale`）、`BridgeUsage.swift`（`currentLocale`）与用户可见 `BridgeError`，同步更新 `android/BRIDGE.md`。
- [x] **Phase 3：Android 语言框架与设置入口** —— PR #4
  - 新增 `core/AppLocale.kt`（API 33+ `LocaleManager` / API 28–32 `SharedPreferences`）与 `res/xml/locales_config.xml`；
  - 改造 `AndroidManifest.xml`、`HeelerApplication.kt`、`MainActivity.kt`、`AppState.kt`、`AppResources.kt`；
  - 在独立 `SettingsScreen.kt` 中挂载「通用 → 语言」选择入口，并处理 `configChanges` 原地切换消除黑屏。
- [x] **Phase 4：Kotlin UI 全量资源抽离与翻译** —— PR #5
  - 填充 `app/src/main/res/values/strings.xml`（311 total / 308 translatable）与 `values-b+zh+Hans/strings.xml`（308 条）；
  - 新增 `terminal-view/src/main/res/values-b+zh+Hans/strings.xml`（3 条）；
  - 按模块替换硬编码文案，保持全部 `testTag` 英文不变。
- [x] **Phase 5：自动化校验与真机端到端验收** —— 当前分支 `feat/android-i18n-phase5`
  - 全量静态检查、Python / Swift / Android Gradle 单元测试通过；
  - 修复真机验收发现的 19 条 Android Bridge 独占文案缺失（`android/i18n/bridge-zh-Hans.json`）；
  - 完成本地 `tmux` 测试主机与真实 `herdr-core` 主机双环境真机验收及 `~/Library/` 环境核查。

---

## 八、测试与验收结果记录（2026-12-24）

### 1. 静态与单元测试

| 检查项 | 命令 | 结果 |
| --- | --- | --- |
| 词典与资源静态校验 | `python3 android/scripts/pack-i18n.py --check` | **PASS**（0 缺失 key、0 占位符不匹配）：`xcstrings zh-Hans` 4,832 条、`bridge zh-Hans` 19 条、`app/.../values-b+zh+Hans/strings.xml` 308 条、`terminal-view/.../values-b+zh+Hans/strings.xml` 3 条 |
| 脚本单元测试 | `python3 -m unittest discover -s android/scripts -p 'test_*.py' -v` | **PASS**（15/15 OK，含 `bridge-zh-Hans.json` 合并与重复键/空值/占位符异常校验） |
| Swift 本地化与 Bridge 单测 | `swift test --package-path Packages/HeelerKit --filter 'LocalizationTests\|BridgeLocalizationTests'` | **PASS**（37/37：`LocalizationTests` 8、`BridgeLocalizationTests` 5、`Settings/Console/Hosts` 19、`Chat parser` 5） |
| Android Gradle 单测 | `(cd android/app && ./gradlew --no-daemon :app:testDebugUnitTest --rerun-tasks)` | **PASS**（25/25：`AppLocaleTest` 6、`AppResourcesTest` 4、`AppStateStatusTest` 13、`OverlaySettingsRoutesTest` 2） |
| `testTag` 静态审计 | 正则检查 `testTag(` / `tag =` | **PASS**（0 处非 ASCII 或 `stringResource` 污染） |
| `.so` 源码一致性 | `diff -rq Packages/HeelerKit/Sources "$HEELER_ANDROID_WORK/pkgs-android/HeelerKit/Sources"` | **PASS**（完全一致，含 `HeelerLocalization` 符号；本次缺陷修复为纯词典叠加层，`SKIP_JNI=1` 重打 APK，内含 `assets/i18n/zh-Hans.json` 共 4,851 条） |

### 2. Phase 5 发现并修复的缺陷

- **Add Host Step 3 按钮残留英文 `Add Host with 1 Server`**：审计 `Packages/HeelerKit/Sources/HeelerAndroid/` 后确认共有 19 条 Android Bridge 独占 `String(localized:)` key 未收录于 iOS `Localizable.xcstrings`（含 `Add Host with 1 Server`、`Turn On 1 Server`、`Route 1`、`Enter a name.` 等）。
- **修复方式**：新增 `android/i18n/bridge-zh-Hans.json`（不改动上游 iOS `Localizable.xcstrings`，无需重编 `libheelerandroid.so`），扩展 `android/scripts/pack-i18n.py` 在打包时合并校验叠加词典，并在 `test_pack_i18n.py` 新增 2 项单元测试覆盖。真机复验真实 `herdr-core` 主机添加流程已正确显示 **`添加主机及 1 个服务器`**。
- **脚本兼容性改进**：`android/scripts/smoke-app.sh` 新增可选 `HEELER_SMOKE_LOCALE` 参数（指定时通过 `cmd locale set-app-locales` 设置测试语言），并将 `dump()` 改为经 `/data/local/tmp/ui.xml` 读取以避免设备 stderr 污染 XML、`hide_keyboard()` 兼容 OriginOS `mIsInputViewShown=true`。

### 3. 真机验收矩阵（`V2318A` · Android 13 / API 33 · OriginOS 3 · 系统语言 `zh-CN`）

| 场景 | 验证方式与实测证据 | 结果 |
| --- | --- | --- |
| 首次安装（中文系统，默认「跟随系统」） | 卸载重装后 `cmd locale get-app-locales` 为 `[]`；4 Tab（`Agent` / `终端` / `用量` / `主机`）、`设置 → 通用 → 语言`（`跟随系统` / `English` / `简体中文`）、Swift 快照驱动的「新主机」向导全部为简体中文，Windows 路径反斜杠与英文 `testTag` 保持完好 | **PASS** |
| 非支持语言回退（英文兜底） | `cmd locale set-app-locales` 分别设为 `ja`、`zh-Hant-TW`，App 与 Swift 快照均自动回退英文（未误匹配简体中文）；清空后自动恢复简体中文。系统级 `SYSTEM` + `[en, ja, zh-Hant, fr]` 同时由 `AppLocaleTest` 6 项单测覆盖 | **PASS** |
| App 内热切换 `简体中文` ↔ `English`（不断连） | 连接本地 `tmux` 测试主机并打开 shell（`ALIVE_PID=42`），热切至 `English` 后 4 Tab、Settings、Host Detail、Usage、Add Host 即时更新；切回终端执行 `echo STILL_PID=$$` 仍为 **`42`**；热切回 `简体中文` 后 `BACK_ZH_PID=42`。在真实 `herdr-core` 主机上同样验证 `主机` / `主机详情` / `用量` / `Agent` / `终端` 中英文热切无断连 | **PASS** |
| 系统设置「应用语言」↔ App 内设置双向同步 | App 内切 `English` / `简体中文` / `跟随系统`，`cmd locale get-app-locales` 同步返回 `[en]` / `[zh-Hans]` / `[]`；`cmd locale set-app-locales` 切 `en` / `zh-Hans`，App 内即刻同步。实测 `am start -a android.settings.APP_LOCALE_SETTINGS -d package:dev.heeler.android` 在 OriginOS 3 上正常打开系统「应用语言」选择器（`com.android.settings/.localepicker.AppLocalePickerActivity`） | **PASS** |
| 切换 `简体中文` 后冷重启持久化 | `am force-stop dev.heeler.android` 后冷启动，`get-app-locales` 保持 `[zh-Hans]`，4 Tab、已连接主机（`herdr-core`）、`用量`、`设置` 全量保持简体中文，无旧英文残留 | **PASS** |
| 终端长按文本选择菜单中英文切换 | 简体中文长按弹出菜单截图核验显示 **`复制` / `更多…`**；热切 `English` 后再次长按截图核验显示 **`Copy` / `More…`**（`values-b+zh+Hans/strings.xml` 3 条含 `粘贴` 均已通过 XML 校验） | **PASS** |
| `adb logcat` 与 `smoke-app.sh` | App 进程零崩溃、零 `UnsatisfiedLinkError`、零 `HeelerLocalization` 错误（logcat 中的 `android.os.Trace.nativeGetEnabledTags` 仅为 `uiautomator` shell CLI 自身日志）。`smoke-app.sh`（`HEELER_SMOKE_LOCALE=en`）在 `V2318A` 上通过安装、添加主机、信任指纹、保存启用服务器、Agent 列表与 By Host / By Workspace 分组，随后因 OriginOS 3 `uiautomator` 未导出 `TerminalView` 无障碍描述而停在 `Claude Code v` 断言（与 i18n 无关，已在 `dumpsys activity top` 与 `tmux capture-pane` 验证终端真实渲染且状态栏 `Idle / main / +3 −1 / 101 ms` 正常） | **PASS**（附设备说明） |
| 用户全局环境核查 | `~/Library/Developer/Toolchains/` 不存在，`~/Library/org.swift.swiftpm/swift-sdks/` 为空目录，无全局污染 | **PASS** |
