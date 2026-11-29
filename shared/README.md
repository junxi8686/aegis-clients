# `shared/` — Aegis 共用模块（Kotlin Multiplatform）

「一套代码」重构的落地模块：i18n 文案、纯加密线格式、纯数据/重连算术。
Android 与 Desktop 两个客户端各自是独立 Gradle 工程，都通过**复合构建**引用这里。

**当前状态：阶段 2（net 纯 DTO / `Message` / `ChatTimeline` 已切到 common）。**
Android 宿主已经 `implementation("com.aegis.chat:shared")`，并把同名旧副本全部删除；
desktop 仍编译自己那份（阶段 3 一起切）。细节见文末 §8 与 `/tmp/NOTES-shared-phase2.md`。

---

## 1. 目录结构

```
shared/
├── settings.gradle.kts           # rootProject.name = "aegis-shared"，仓库: google + mavenCentral
├── build.gradle.kts              # kotlin("multiplatform") + androidTarget() + jvm("desktop")
├── gradle.properties             # 独立构建时的内存/并发上限（被 includeBuild 时由宿主 daemon 决定）
├── .gitignore
└── src/
    ├── commonMain/kotlin/com/aegis/chat/
    │   ├── i18n/
    │   │   ├── Strings.kt            # 契约（2000 行，全部用户可见文案）
    │   │   ├── StringsZh.kt          # zh-CN（源真源）
    │   │   ├── StringsEn.kt          # en
    │   │   ├── StringsJa.kt          # ja
    │   │   ├── StringsEs.kt          # es
    │   │   ├── StringsRu.kt          # ru
    │   │   ├── Lang.kt               # 枚举 + tag 解析 + 系统语言回退
    │   │   ├── LocalStrings.kt       # CompositionLocal + stringsFor + ProvideStringsFor
    │   │   ├── StringsProvider.kt    # ★唯一桥接层：ProvideStrings / stringsNow / SelectedLangTag
    │   │   ├── DefaultStrings.kt     # defaultStrings()：纯默认值，按 OS 语言
    │   │   └── PlatformLocale.kt     # expect object（系统语言 tag）
    │   ├── crypto/
    │   │   ├── Base64Codec.kt        # 手写 base64（API 24 无 java.util.Base64）
    │   │   ├── CryptoCodec.kt        # {v,alg,epoch,ct} 线格式 + AEAD AD
    │   │   ├── CryptoException.kt    # 异常族
    │   │   └── CryptoWire.kt         # ★新：从 CryptoEngine 抽出的线格式常量
    │   └── data/
    │       ├── MessageStatus.kt      # Sent/Pending/Failed
    │       ├── SeqGap.kt             # seq 空洞算术（离线补洞）
    │       └── ReconnectBackoff.kt   # 1s→2s→…→60s 重连排程
    ├── androidMain/kotlin/com/aegis/chat/
    │   ├── i18n/PlatformLocale.android.kt
    │   ├── i18n/LangPlatform.android.kt     # Lang.locale（java.util.Locale）
    │   └── crypto/PENDING-MOVE.md           # 为什么这里暂时没有代码
    └── desktopMain/kotlin/com/aegis/chat/
        ├── i18n/PlatformLocale.desktop.kt
        ├── i18n/LangPlatform.desktop.kt
        └── crypto/PENDING-MOVE.md
```

包名全部保持 `com.aegis.chat.*`（与原 Android 代码一致），**目的就是零改动搬迁**：
阶段 2 换依赖时不需要动任何 `import`。

---

## 2. 已搬迁（15 个文件，约 12.7k 行）

| 原路径（android/app/src/main/java/com/aegis/chat/…） | 新路径（shared/src/commonMain/…） | 改动 |
| --- | --- | --- |
| `i18n/Strings.kt` | `i18n/Strings.kt` | 无（仅加来源头注释） |
| `i18n/StringsZh.kt` | `i18n/StringsZh.kt` | 无 |
| `i18n/StringsEn.kt` | `i18n/StringsEn.kt` | 无 |
| `i18n/StringsJa.kt` | `i18n/StringsJa.kt` | 无 |
| `i18n/StringsEs.kt` | `i18n/StringsEs.kt` | 无 |
| `i18n/StringsRu.kt` | `i18n/StringsRu.kt` | 无 |
| `i18n/Lang.kt` | `i18n/Lang.kt` | 去 `java.util.Locale`；`Lang.locale` → 平台扩展；`systemTag()` → `PlatformLocale` |
| `i18n/LocalStrings.kt` | `i18n/LocalStrings.kt` | 仅改 KDoc（无代码改动） |
| `i18n/StringsProvider.kt` | `i18n/StringsProvider.kt` | 阶段 1 曾整份搬入（读 `AppLanguage`，commonMain 编不过）；阶段 2 删掉；**阶段 2.5 重写并成为唯一桥接层**（见 §9） |
| `crypto/Base64Codec.kt` | `crypto/Base64Codec.kt` | 无 |
| `crypto/CryptoException.kt` | `crypto/CryptoException.kt` | 仅 KDoc 去掉 JCE 链接 |
| `crypto/CryptoCodec.kt` | `crypto/CryptoCodec.kt` | `CryptoEngine.VERSION/ALG_*` → `CryptoWire.*` |
| `data/MessageStatus.kt` | `data/MessageStatus.kt` | 无 |
| `data/SeqGap.kt` | `data/SeqGap.kt` | 无 |
| `data/ReconnectBackoff.kt` | `data/ReconnectBackoff.kt` | 无 |

新增 1 个文件：`crypto/CryptoWire.kt`（线格式常量抽出，见下）。

**没有删除任何原文件。** 原因：`android/app/build.gradle.kts` 本阶段不允许改依赖，
若删掉旧副本，`android/` 立刻编译失败（找不到 `com.aegis.chat.i18n.Strings`）。
所以现在是「复制 + 标记」状态，阶段 2 换依赖的同一次提交里删旧副本。
需要删的清单见第 6 节，也可以用 `grep -rl "SHARED (phase 1)" shared/` 反查。

### 为什么 `CryptoEngine` 常量要单独抽成 `CryptoWire`

`CryptoCodec` 引用 `CryptoEngine.VERSION` / `ALG_AES256_GCM`，而 `CryptoEngine`
含 `AeadConfig.register()` / `HybridConfig.register()` —— Tink 只有 JVM 制品，
不能进 `commonMain`。把常量抽出来后：

- 线格式半（common）不依赖 Tink；
- 平台半（`CryptoEngine`）保持原样不动，阶段 3 用
  `const val VERSION = CryptoWire.VERSION` 别名保持调用点不变。

---

## 3. 两个宿主怎么接

两边 `settings.gradle.kts` 都加：

```kotlin
includeBuild("../shared") {
    dependencySubstitution {
        substitute(module("com.aegis.chat:shared")).using(project(":"))
    }
}
```

**为什么选 `includeBuild`（复合构建）而不是 `include(":shared")`：**

1. `shared/` 同时有 Android 与 JVM 目标，`include(":shared")` 会把整套 KMP +
   Compose Multiplatform + `com.android.library`（含 AGP、Android SDK 查找）
   带进**每个**宿主构建的配置阶段 —— 而 `desktop/` 的设计前提正是「no AGP,
   no Android SDK」；
2. `shared/` 需要能单独构建（独立 settings、独立内存上限、独立发布坐标）；
3. 两个宿主各自的 `pluginManagement` / 仓库策略不同（android 用
   `google()+mavenCentral()`，desktop 刻意不用 JetBrains Space），合并构建就得
   统一它们，而复合构建各管各的。

代价：配置 android/ 或 desktop/ 时会连带配置 `../shared`。因此 `shared/` 里的
插件版本与宿主**钉死一致**（AGP 8.13.2 / Kotlin 2.3.21 / Compose 1.12.2），
这些都是本地 Gradle 缓存里已经有的版本，不会触发下载。

**本阶段没有加 `implementation`。** 依赖替换只登记坐标，没人请求该坐标时它是
空操作，所以两个宿主的编译输入一行没变。阶段 2 只需删旧副本 + 在
`android/app/build.gradle.kts` / `desktop/build.gradle.kts` 里加一行
`implementation("com.aegis.chat:shared")`。

---

## 4. expect / actual 清单

| 声明 | common | android | desktop | 备注 |
| --- | --- | --- | --- | --- |
| `PlatformLocale.systemTag(): String` | `expect object` | `Locale.getDefault().toLanguageTag()` | 同左 | 唯一真正需要 expect 的 i18n 事实 |
| `Lang.locale: java.util.Locale` | — | 扩展属性 | 扩展属性 | `java.util.Locale` 不是 common 类型，**无法** expect/actual；用同包扩展属性保证 `lang.locale` 调用点不变（现有代码 0 处调用） |
| `CryptoEngine.ensureRegistered()` | 阶段 3 才加 `expect` | Tink `AeadConfig/HybridConfig` | Tink 同左 | 本阶段 `CryptoEngine` 原样留在各宿主 |
| `StringsProvider` 的语言来源 | `SelectedLangTag`（object + Compose state，**宿主写入**） | `ui/AppLanguage.attach/set` 写入 `AppLanguage.currentTag`（委托给 `SelectedLangTag.tag`） | 阶段 3：桌面设置页写入同一字段 | 桥接层（`ProvideStrings` / `stringsNow`）**只在 shared**；宿主只传 tag，shared 里零 Android API。历史与理由见 §9 |

关于最后一条：**方向是「宿主写 tag、shared 解析」**，不是让 shared 去读 `AppLanguage`
（app 模块的类，`app → shared` 方向不能反向依赖）。落地形态（阶段 2.5 已执行）：

```kotlin
// shared: 唯一的状态 + 唯一的解析
object SelectedLangTag { var tag: String /* Compose snapshot state */ }

// android/app: 只负责偏好与系统 per-app language，然后写同一个字段
object AppLanguage {
    var currentTag: String
        get() = SelectedLangTag.tag
        private set(v) { SelectedLangTag.tag = v }
    fun attach(context: Context) { /* 读 aegis_language/tag → currentTag */ }
    fun set(context: Context, tag: String) { /* 写偏好 + LocaleManager → currentTag */ }
}

// android/app 主题里包一次，27 处读 LocalStrings 的地方才跟着设置走
ProvideStrings { MaterialTheme(/* … */) }
```

---

## 5. 阶段 2 / 3 顺序（建议）

1. **2a 模型先行**：`net/ApiModels.kt` 里纯 DTO（`AttachmentEnc` 等）→
   `commonMain/.../net/`。这是 `Message` 唯一的非纯依赖。
2. **2b 搬 `Message`**：`data/DemoData.kt` 里的 `Message` → `commonMain/.../data/`
   （`senderColor: Color?` 可以保留：Compose Multiplatform 的
   `org.jetbrains.compose.ui:ui-graphics` 有 common `Color`）。
3. **2c 搬 `ChatTimeline.kt`**（依赖 2b）、`data/OutboxPolicy`（依赖 `ApiException`）。
4. **2d 切宿主**：删旧副本 → 加 `implementation("com.aegis.chat:shared")` →
   先编 `:app:compileDebugKotlin`、再编 desktop。
5. **3 加密统一**：`IdentityKeys/KeyExchange/RoomKey/EpochManager` 进 common，
   Tink 只留 `expect/actual`；desktop 的 `src/android-compat/` 副本随之下线，
   `e2eeInteropProof` 必须仍然通过。

## 6. 阶段 2 要删的旧副本（切依赖的同一次提交）

```
android/app/src/main/java/com/aegis/chat/i18n/{Strings,StringsZh,StringsEn,StringsJa,StringsEs,StringsRu,Lang,LocalStrings}.kt
android/app/src/main/java/com/aegis/chat/i18n/StringsProvider.kt   # 阶段 2.5 已删除（桥接层归 shared，见 §9）
android/app/src/main/java/com/aegis/chat/crypto/{Base64Codec,CryptoCodec,CryptoException}.kt
android/app/src/main/java/com/aegis/chat/data/{MessageStatus,SeqGap,ReconnectBackoff}.kt
desktop/src/android-compat/kotlin/com/aegis/chat/crypto/{Base64Codec,CryptoCodec,CryptoException}.kt
```

`android/app/src/test/java/com/aegis/chat/i18n/` 下的测试**不要删**：它们测的是
同一份文案，切完依赖后自然变成测 `shared/` 的实现。

## 7. 已知风险 / 如果构建失败先看这里

| 症状 | 处理 |
| --- | --- |
| `compose.material3` / `compose.foundation` 访问器解析不到 | 换成显式坐标：`org.jetbrains.compose.runtime:runtime:1.12.2`、`org.jetbrains.compose.foundation:foundation:1.12.2`、`org.jetbrains.compose.material3:material3:1.9.0`、`org.jetbrains.compose.material:material-icons-core:1.7.3` |
| `includeBuild` 后宿主报 `shared` 配置失败 | 先在 `shared/` 里单独跑一次配置（插件版本必须能从 google/mavenCentral 解析；本机缓存已有 8.13.2 / 2.3.21 / 1.12.2） |
| desktop 消费 KMP 时 `no matching variant` | 确认请求的是 `com.aegis.chat:shared`（走替换），而不是 `project(":shared")`；必要时对 `androidTarget` 关闭发布变体 |
| `Redeclaration: com.aegis.chat.i18n.Strings` | 旧副本没删干净（阶段 2 才会出现），按 §6 清理 |
| 内存吃紧 | `shared/` 被 `includeBuild` 时用宿主的 daemon 参数；单独构建时用 `shared/gradle.properties`（1200m / 2 workers） |

---

## 8. 阶段 2 完成情况（net DTO / Message / ChatTimeline）

新增到 `commonMain`：

| 文件 | 行数 | 内容 |
| --- | --- | --- |
| `net/ApiModels.kt` | 960 | 44 个纯数据 DTO（`ServerInfo`…`PollDto`）+ `RoomDto.memberCountOrSize()`，**无 `org.json`、无 `java.time`** |
| `net/WireTime.kt` | 38 | 三个 `expect`：`currentTimeMillis` / `parseIsoInstantMillis` / `formatLocalMinuteStamp`（`LifecycleDto` 的时间运算） |
| `data/Message.kt` | 181 | `Message` + `formatFileSize` / `formatVoiceDuration`（整数运算版，输出等价） |
| `data/ChatTimeline.kt` | 123 | 原样搬，默认 `strings` 改 `defaultStrings()` |
| `i18n/DefaultStrings.kt` | 62 | `defaultStrings()` + `LocalSelectedLangTag`（**取代** `i18n/StringsProvider.kt`，见下） |
| `androidMain/net/WireTime.android.kt` / `desktopMain/net/WireTime.desktop.kt` | 44 / 42 | 原 `ApiModels.kt` 里的 `java.time` 代码逐行搬运 |

平台侧对应物（**不进 common**）：

- `android/app/.../net/DtoJson.kt`（818 行，`object DtoJson`）：53 个 `parse*` / `encode*`，旧的
  `X.fromJson` / `x.toJson()` / `fromResponse` / `listFrom` 全部改成它，`org.json` 只出现在这里；
- `android/app/.../net/RoomExtrasJson.kt`（166 行）：`RoomFileJson` / `HighlightJson` /
  `HighlightListDto` / `RoomFilesWire` —— 产物是 UI 模型（`data/RoomExtrasModels.kt`），不跟着搬；
- `android/app/.../i18n/StringsProvider.kt`：阶段 2 时 **app 独占**；**阶段 2.5 已删除**（见 §9）。

### ⚠️ 与 §4 计划的偏差：i18n 桥接层曾归 app（阶段 2，已被阶段 2.5 反转）

§4 原计划「shared 留注入式 `ProvideStrings`，app 留 6 行适配器」在 dex 层面不成立：两个同名文件
（`com.aegis.chat.i18n.StringsProviderKt`）会同时来自 app 源码和 AAR，`implementation` 一加就是
duplicate class；同名函数（`ProvideStrings` / `resolveLangTag` / `currentLang` / `stringsNow`）
也会互相遮蔽。阶段 2 的取舍是 **app 独占桥接层**：

- app 保留 `StringsProvider.kt` 原样 —— `stringsNow()` 跟随 `AppLanguage`（152 处调用点不变）；
- shared 只留 `defaultStrings()`（OS 语言兜底）与 `LocalSelectedLangTag`；
  `SeqGap.describePending` / `ReconnectBackoff.describe` 的默认值改为 `defaultStrings()`
  （实际调用点本来就显式传 `strings`）。

代价（正是阶段 2.5 要还的债）：shared 里带默认 `strings` 参数的函数默认跟随 **OS 语言**；
`stringsNow()` 在 shared 里不存在，任何新宿主（desktop）想用 i18n 就得再抄一份桥接层 → 又是
duplicate class 的同一个坑。**结论：桥接层必须恰好有一个属主，见 §9。**

### 阶段 2 删除的 android 旧副本（§6 清单，已执行）

`i18n/{Strings,StringsZh,StringsEn,StringsJa,StringsEs,StringsRu,Lang,LocalStrings}.kt`、
`crypto/{Base64Codec,CryptoCodec,CryptoException}.kt`、
`data/{MessageStatus,SeqGap,ReconnectBackoff,ChatTimeline}.kt`、
`net/ApiModels.kt`（拆成两半）、`data/DemoData.kt` 的 `Message` 段。
备份：`/tmp/phase2-bak/`（目录结构与仓库一致）。

### 阶段 2 的验收命令（本阶段未跑，按顺序）

```bash
./gradlew -p shared compileKotlinDesktop        # expect/actual 齐不齐、Color 能不能用
cd android && ./gradlew :app:compileDebugKotlin  # DtoJson 重载 / stringsFor 默认值
./gradlew :app:assembleDebug                     # dex 重复类（最关键的一步）
./gradlew :app:testDebugUnitTest                 # ChatTimeline / *ProtocolTest / I18nCompleteness
```

`Redeclaration` / `defined multiple times` 时的时间顺序反查法：
`git status` 看 app 侧是否还有 shared 里的同名文件，再按 §6 清单补齐删除。

---

## 9. 阶段 2.5：i18n 所有权收口（task-52）

**问题**：`stringsNow()` / `ProvideStrings` 的位置决定成败，而「放 app」这条路只能撑一个宿主。
`compileDebugKotlin` 对重复类是绿的，只有 `assembleDebug` 的 dexing 会报
`defined multiple times` —— 所以必须在接 desktop 之前先把属主钉死。

**结论**：桥接层归 `shared`，方向反过来 —— **宿主写 tag，shared 解析**。

| 声明 | 属主 | 说明 |
| --- | --- | --- |
| `Strings` / `StringsZh/En/Ja/Es/Ru` | `shared/commonMain/i18n` | 文案契约与五份实现 |
| `Lang`（+ `Lang.locale` 扩展） | `shared/commonMain/i18n`（扩展在 androidMain/desktopMain） | tag 解析、系统语言回退 |
| `LocalStrings` / `stringsFor` / `ProvideStringsFor` | `shared/commonMain/i18n/LocalStrings.kt` | CompositionLocal |
| `SelectedLangTag`（`tag: String`） | `shared/.../i18n/StringsProvider.kt` | **唯一**可写的语言状态（Compose snapshot state） |
| `ProvideStrings(langTag = SelectedLangTag.tag, content)` | 同上 | **唯一** provider：提供 `LocalStrings` + `LocalSelectedLangTag` |
| `stringsNow(langTag = SelectedLangTag.tag)` | 同上 | **唯一**非 Composable 取值入口（152 处调用点） |
| `resolveLangTag` / `currentLang` | 同上 | 优先级：用户选择 > 调用方默认 > OS 语言 |
| `LocalSelectedLangTag` | `shared/.../i18n/StringsProvider.kt` | 只读：当前**生效** tag（0 调用点，留给阶段 3 的日期格式化） |
| `defaultStrings()` | `shared/.../i18n/DefaultStrings.kt` | 纯默认参数兜底，按 OS 语言，**不读** 偏好 |
| `AppLanguage`（偏好 + `LocaleManager` + `Configuration`） | `android/app/.../ui/Localization.kt` | 只写 `SelectedLangTag.tag`，零文案逻辑 |

解析链：

```
aegis_language/tag (SharedPreferences)
        │ attach() / set()
        ▼
AppLanguage.currentTag ──写入──► shared SelectedLangTag.tag (mutableStateOf)
                                        │
             ┌──────────────────────────┼────────────────────────────┐
             ▼                          ▼                            ▼
   stringsNow()（152 处，非 Composable）  ProvideStrings{}（ChatUiTheme 包一次）  defaultStrings()（不读它）
             │                          │  ├─ LocalStrings → 27 处 LocalStrings.current
             ▼                          │  └─ LocalSelectedLangTag → 阶段 3
     resolveLangTag(tag, tag) → Lang.fromTag → stringsFor(lang)
```

**app 侧现在只剩一段**：`ui/Localization.kt`（`AppLanguage`）。它不再含任何 `Strings` 解析，
只做三件事：读写偏好、调系统 per-app language（API 33+ `LocaleManager`）、给
`ChatUiTheme` 造 `Configuration` 包装的 Context。顺带修掉一个老 bug：`ChatUiTheme` 以前
**没有** 包 `ProvideStrings`，读 `LocalStrings` 的 27 处永远拿到 `StringsZh` 默认值，
设置里切语言对它们无效；现在包上了。

**验收（本阶段未跑，按顺序）**：

```bash
grep -rn "fun stringsNow\|fun ProvideStrings(\|object SelectedLangTag" --include=*.kt .   # 必须各 1 处，且都在 shared
grep -rn "^import android\." shared/src/commonMain shared/src/desktopMain                  # 必须 0 行
cd android && ./gradlew :app:assembleDebug        # dex 重复类：本阶段真正的判据
./gradlew :app:testDebugUnitTest                  # I18nCompletenessTest / 截图测试
./gradlew -p shared compileKotlinDesktop
```

细节、备份位置、桌面端接入待办：`/tmp/NOTES-i18n-ownership.md`。

## 10. 构建兼容：`java.time` desugaring 与 `material-icons-extended`（task-51）

阶段 3 要把 UI 搬进 `commonMain` 之前，先修掉两个**只在运行时/解析时**才暴露的问题。本节是结论，
细节与验证命令在 `/tmp/NOTES-build-compat.md`。

### 10.1 `java.time` 在 API 24 会崩（已修）

`minSdk = 24`，而 `java.time` 是 API 26 才有的类。全仓 Android 侧 **11 个文件 / 62 行 / 78 处**用它
（`shared` 里那份在 `src/androidMain/.../net/WireTime.android.kt`，8 处）。编译期完全看不出来，
运行时 Android 7/8 直接 `NoClassDefFoundError`。

- 开了 core library desugaring：`android/app/build.gradle.kts` 的
  `compileOptions { isCoreLibraryDesugaringEnabled = true }` +
  `coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")`；
  `shared/build.gradle.kts` 的 `android { compileOptions { … } }` 加同一个开关 + 同一个坐标
  （用 `add("coreLibraryDesugaring", …)` 字符串写法，KMP 脚本里不依赖 AGP 的 Kotlin-DSL 访问器生成）。
- 真正的改写发生在 **app 打包的 dex 阶段**：D8 会把所有 dex 输入（含 `shared` 的 AAR classes）
  里的 `java.time` 调用点重写成 `j$.time.*`。所以崩溃是 app 侧开关修掉的，`shared` 侧开关是模块
  自己的承诺（编译类路径 + 不再被 Lint `NewApi` 报 + 以后被别的宿主引用也不会踩坑）。
- 版本：`compileSdk 36` 只接受 **2.x**（1.x 会被 AGP 直接拒绝）；2.1.5 在 **Google Maven**，不在
  Maven Central，离线缓存里没有 → 冷缓存要联网拉 `desugar_jdk_libs` 与
  `desugar_jdk_libs_configuration`（各几百 KB）。
- 备选方案（不采用）：把 78 处改成 `java.util.Calendar` + 手动格式化。工作量与回归面都更大。

### 10.2 `material-icons-extended` 能否让 `import androidx.compose.material.icons.filled.X` 直接解析

**能，放在 `commonMain` 就是对的。** 依据（对 `org.jetbrains.compose.material:material-icons-extended:1.7.3`
的 `.module` 元数据与构件实测）：

| 变体 | 实际内容 | 结论 |
| --- | --- | --- |
| `metadataApiElements`（common） | 根模块自带 `material-icons-extended-1.7.3.jar`（464 KB klib），linkdata 在 `commonMain/default/linkdata/package_androidx.compose.material.icons.filled/`（33 个 `.knm`，含 `Search`/`Person`/`MicOff`/`PushPin`… 等名字） | 图标是 **common 声明**，不是 expect/actual 桩，`commonMain` 直接可 `import` |
| `debug/releaseApiElements-published`（androidJvm） | 不带 classes，依赖转发到 `androidx.compose.material:material-icons-extended:1.7.6` | Android 侧 FQN 与 androidx 完全同一套；app 里已有 1.7.8，Gradle 取高版本 → **不会重复类** |
| `desktopApiElements-published` → `material-icons-extended-desktop:1.7.3` | 37,768,805 字节 jar | 桌面端要多下一个 36 MB（本地 Gradle 缓存里**没有**） |

图标用量核对（拿 app 现有 import 逐个比对 core ∪ extended）：

- app 用到 **113 个不同的** `icons.filled.*` 名字；
- **12 个只在 core**（`Close`、`ArrowBack`、`MoreVert`、`Star`、`Refresh`、`Info`、`CheckCircle`、
  `KeyboardArrowDown/Right`、`PlayArrow`、`AccountCircle`、`ArrowDropDown`）；
- **85 个只在 extended**（`AdminPanelSettings`、`AutoDelete`、`BrokenImage`、`Campaign`、`PushPin`、
  `VideocamOff`、`BatteryChargingFull` …）；
- 16 个两边都有；**缺 0 个**。
- 所以 `material-icons-core` 必须保留（`Icons` / `Icons.Filled` 在那里），extended 只补那 85 个。

### 10.3 版本号

`android/app/build.gradle.kts`：`versionCode = 2`、`versionName = "0.1.10"`（与服务端 0.1.10 对齐）。
`VersionCompat.parseVersion` 按 `.` 切段且数字解析支持多位数，`"0.1.10"` 正确排在 `"0.1.9"` 之后。

---

## 11. 阶段 3 / S1：平台缝（10 个 expect/actual + 7 个宿主接口）

本阶段**只落缝，不搬 UI**：`shared/src/commonMain` 里 `android.*` import 仍为 **0**，
`android/` 下的 UI 文件一个都没动。缝的调用方是 S2/S3。

```
shared/src/
├── commonMain/kotlin/com/aegis/chat/platform/     # 11 文件 / 777 行
│   ├── AppEnv.kt            # data class AppEnv + LocalAppEnv + 7 个宿主接口
│   ├── CommonTime.kt        # expect object（9 个成员，吸收 net/WireTime）
│   ├── Uuid.kt  PlatformInfo.kt  AnimScale.kt  FilePicker.kt
│   ├── DynamicScheme.kt  LanguagePlatform.kt  ImageCodec.kt  Qr.kt  UriCodec.kt
├── androidMain/kotlin/com/aegis/chat/platform/    # 12 文件 / 1,190 行（10 个 actual + 上下文holder + 7 个 Android 实现）
└── desktopMain/kotlin/com/aegis/chat/platform/    # 12 文件 / 930 行（10 个 actual + XDG 工具 + 7 个桌面实现）
```

| expect | 成员 | android actual | desktop actual |
| --- | --- | --- | --- |
| `CommonTime` | `currentTimeMillis` `parseIsoInstantMillis` `formatLocalMinuteStamp` `formatHhMm` `formatMonthDay` `format` `isSameLocalDay` `isToday` `localHourNow` | `java.time`（desugaring 已在） | `java.time`（JDK） |
| `randomUuidString()` | — | `UUID.randomUUID()` | 同 |
| `PlatformInfo` | `platformName` `osVersion` `appVersion` `sdkInt` `isTestHarness` | `Build` + `PackageManager.versionName` | `os.name/version` + `Implementation-Version` |
| `AnimScale.animationsEnabled()` | — | `Settings.Global.ANIMATOR_DURATION_SCALE` | GTK `gtk-enable-animations`（读不到恒 true） |
| `rememberFilePicker()` | `pickImage` `pickFile` `saveFile`（suspend） | `PickVisualMedia` / `OpenDocument` / `CreateDocument` | `JFileChooser`（`Dispatchers.Swing`） |
| `dynamicColorSchemeOrNull(dark)` | — | `dynamic{Light,Dark}ColorScheme`（SDK ≥ 31，否则 null） | 恒 `null` |
| `LanguagePlatform` | `systemTag` `setAppLanguage` `storedAppLanguage` `supportsPerAppLocale` | `LocaleManager` + `aegis_language` | 只落盘 `~/.config/aegis/prefs/aegis_language.properties` |
| `ImageCodec` | `decodeSampled` `compressToJpeg` | `BitmapFactory` + `inSampleSize` | `ImageIO` + `Graphics2D` + `ImageWriteParam` |
| `QR.encode(content,size)` | — | zxing → `Bitmap` | zxing → `BufferedImage` |
| `UriCodec` | `toLocalPath` `fromLocalPath` | `android.net.Uri`（`content://` → null） | `java.net.URI` |

7 个宿主接口（`AppEnv.kt`，`data class AppEnv` + `LocalAppEnv = staticCompositionLocalOf<AppEnv?>{null}`）：

| 接口 | 方法 | Android | Desktop |
| --- | --- | --- | --- |
| `Prefs` | `get/put String·Boolean·Int·Long`、`remove`、`clear`（都带 `store`） | 每个 store 一个 `SharedPreferences` | 每个 store 一个 `.properties`（原子写） |
| `Notifier` | `postNotification` `cancelNotification` `toast` `toastLong` | `Notification` + `Toast` | `SharedFlow` → 宿主 `SnackbarHost` |
| `FileStore` | `appDir` `cacheDir` `readBytes` `writeBytes` `appendBytes` `exists` `sizeOf` `delete` `list` `exportToUserVisible` | `filesDir`/`cacheDir` | `$XDG_DATA_HOME`/`$XDG_CACHE_HOME` |
| `AudioPlayer` | `play(path,onFinished): Playback?`（`durationMillis` `positionMillis` `pause` `resume` `seekTo` `stop`） | `MediaPlayer` | `javax.sound.sampled.Clip`（WAV/AIFF/AU） |
| `SysSettings` | `openBatteryOptimizationSettings` `openAppDetails` `openNotificationSettings` `openUrl` `areNotificationsEnabled` | 原 `Intent` 全保留 | 仅 `openUrl` 有效 |
| `WindowController` | `setSecureContent():(Boolean)` `setWindowTitle` `setLightStatusBarIcons` | `FLAG_SECURE` / `insetsController` | `ComposeWindow.title`；`setSecureContent` 返回 **false** |
| `NetworkGate` | `isOnWifi` `isMetered` `shouldLoadMedia(size)` | `ConnectivityManager` + `aegis_data_saver/wifiOnlyMedia` | 恒「不限流」 |

宿主接线（S2 各一行）：

```kotlin
// android MainActivity.onCreate，setContent 之前
AndroidPlatform.install(this)
AndroidPlatform.setActivityProvider { this }
setContent { ProvideAppEnv(rememberAndroidAppEnv()) { ChatUiTheme { … } } }

// desktop main()
val env = rememberDesktopAppEnv()   // 或自己拼 AppEnv(...)
env.window.frame = window           // FLAG_SECURE 无桌面等价物，仅标题生效
```

新增依赖（`shared/build.gradle.kts`，两个都是缓存里已有的版本，不触发下载）：
`androidMain` → `androidx.activity:activity-compose:1.9.3`、`com.google.zxing:core:3.5.3`；
`desktopMain` → `com.google.zxing:core:3.5.3`。

细节、偏差与待编译验证点见 `/tmp/NOTES-shared-s1.md`。
