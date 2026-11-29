# Aegis · 自托管匿名聊天（Android）

Kotlin + Jetpack Compose（Material 3）真实可用客户端 + 自托管 Node 后端：
服务器地址自己填，真实注册登录，真实收发消息，端到端加密（文字 + 图片/文件/语音），
HTTPS + 内置证书锁定，1:1 语音/视频通话，群/频道管理。冷启动没有任何演示数据。

## 安装

```
dist\Aegis-0.1.10.apk   （versionCode 2 / versionName 0.1.10）
```

| 项 | 值 |
| --- | --- |
| 应用名 / 包名 | Aegis / `com.aegis.chat`（独立 App，与旧版 ChatUI 包名不同） |
| 最低 / 目标 | Android 7.0 (API 24) / API 36 |
| 后端 | 官方实例 `https://8.163.40.39:8443`（Aegis Official） |
| 测试 | 307 tests / 0 failures（14 个需本地后端的 live 测试默认跳过） |

> **从旧版 ChatUI 升级**：包名改为 `com.aegis.chat` 后是新 App、独立数据目录，
> 旧版 `com.chatui.demo` 的本地聊天记录、账号与 E2EE 密钥**不会自动迁移**；
> 首次启动若检测到旧版已安装会提示一次。可继续用旧版查看/导出旧数据，或在 Aegis
> 中重新登录/注册（服务器上的账号、好友与消息不受影响）。两版可以共存。

## v1.3 新增（相对 1.1）

- **HTTPS + 证书锁定**：官方服务器卡片改 `https://8.163.40.39:8443`，App 内置证书只信任该证书（改证书必须发新版 App）；HTTP 8080 保留过渡
- **1:1 语音/视频通话**：WebRTC、来电全屏接听/拒绝、静音/免提/挂断、视频开关、前后摄像头切换、计时；忙线/拒绝/超时/离线提示；前台服务 + 锁屏来电
- **群/频道管理**：群主/管理员/成员角色、6 个权限位、邀请链接/二维码/加入审批、踢人/退群/删群、频道“仅管理员发言”
- **附件 E2EE**：图片/文件字节 AES-GCM 加密后上传，服务器只存密文；文件名/大小作为认证数据；未知密钥显示“无法解密附件”
- **文件上传**：系统文件选择器、真实上传进度条、失败重试；10MB 上限
- **好友详情 + 三点设置**：备注（真实 PATCH）、私密聊天、分享名片、自动删除、屏蔽/解除、删除好友；通讯录“新的朋友”+ 黑名单页
- 消息动画、打开聊天自动滚到底、自定义聊天背景、主题全角色联动（1.1 已有）

## 功能总览

- 服务器：空列表起步 / 官方卡片 / 手动地址；多服务器多账号、token 持久化
- 聊天：频道/群/私聊、历史分页、本地缓存 + 增量同步、WS 实时、断线补洞
- 消息：回复/编辑/删除（仅我/所有人）/转发/置顶、单双勾已读、未读角标、在线状态、免打扰
- 好友：验证申请/接受、备注、拉黑、删除、好友详情
- 媒体：系统 Photo Picker/相机/文件选择、图片与文件消息、全屏查看
- 动态：发布文字+图片、归档/恢复、删除
- 扫码：内嵌 CameraX 实时扫描（服务器/群/好友码），相册兜底
- 设备管理、服务器设置（服主）、E2EE 说明、隐私/许可
- 仅中文；深色/Monet/预测式返回

## 安全与限制

- 官方实例为自签证书 + pinning；换证书需发新版 App（2031-10-24 到期）
- E2EE：文字与附件字节加密；元数据（文件名/大小/MIME、发送者、时间、房间）服务器可见
- 无前向保密/安全码指纹；多设备密钥不同步（换设备旧 epoch 不可解）
- 无 FCM：进程被强行停止后收不到通知，来电丢失（前台服务可保活）
- 通话默认仅 STUN（无 TURN，严格 NAT 可能失败）
- 无真机环境：相机/扫码/通话媒体/通知权限未实机冒烟
- 后端单进程 JSON 存储 ≤200 人；10MB 附件上限，无分块断点续传

## 构建

```
.\build.ps1                        # debug
.\build.ps1 -Tasks ":app:assembleRelease"
.\build.ps1 -Tasks ":app:testDebugUnitTest"
```

### `java.time` 与 Android 7/8（core library desugaring）

`minSdk = 24`，但代码里大量用到 `java.time`（`Instant` / `LocalDate` / `LocalTime` /
`DateTimeFormatter` / `ZoneId` / `OffsetDateTime` / `Duration`）——这些类**从 API 26 才有**。
不处理的话编译完全通过，一到 Android 7/8 运行就 `NoClassDefFoundError`；在本 App 里那就是
**打开聊天窗口的第一条消息时间戳**，属于必崩而不是边角情况。

所以 `android/app/build.gradle.kts` 开了 core library desugaring：

```kotlin
compileOptions { isCoreLibraryDesugaringEnabled = true }
dependencies { coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5") }
```

- 作用：D8/L8 在打包时把 `java.time` 调用点改写成 `j$.time.*` 回溯实现，**API 24+ 全版本**都能用
  这套标准 API，无需把 **11 个文件 / 62 行 / 78 处**调用改写成 `java.util.Calendar`。
  分布：`android/app/src/main` 10 个文件（`ChatSession`、`FriendScreens`、`SearchScreen`、
  `ServerLifecycleScreen`、`RoomExtrasModels`、`MainActivity`、`AdminScreen`、`ReadTracker`、
  `MigrateClient`、`Appearance`）+ `shared/src/androidMain/.../net/WireTime.android.kt`。
- 覆盖面：改写发生在 app 打包的 dex 阶段，`shared` AAR 里那份 `java.time`
  （`shared/src/androidMain/.../net/WireTime.android.kt`）也会被一起改写；
  `shared/build.gradle.kts` 里同样的开关是模块侧的配合（编译类路径 + Lint `NewApi` 不再误报）。
- 版本要求：`compileSdk 36` 只接受 `desugar_jdk_libs` **2.x**（1.x 会被 AGP 拒绝）；
  2.1.5 在 **Google Maven**（`google()`）上，不在 Maven Central。
- 副作用：APK 会多出 `j$.time.*` 等回溯类（数 MB 级别，取决于实际用到多少 API）；release 走同一套 dex。
