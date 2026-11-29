# Aegis · 自托管加密聊天

> 一套自己部署、自己掌控的即时通讯系统。服务端零第三方依赖，客户端用 Kotlin + Jetpack Compose 写成，安卓与 Linux 共用同一套协议与界面规范。

作者：**Vxcore** ｜ 联系：QQ **490711920**

仓库：

| 仓库 | 说明 |
|---|---|
| [`aegis-server`](https://github.com/junxi8686/aegis-server) | Node.js 服务端（单进程、JSON 落盘、REST + WebSocket） |
| [`aegis-clients`](https://github.com/junxi8686/aegis-clients) | 客户端（Android 已完成，桌面端在规划中） |

> 两个仓库目前是**私有**的，需要授权才能访问。

## 界面预览

> 图是**用项目自己的 Compose 界面跑截图测试渲染出来的**（`android/app/screenshots/` 里共 57 张），不是手绘示意图，也不含任何个人信息。

| 会话列表 | 聊天 |
|---|---|
| <img src="docs/screenshots/preview-home.png" width="240" /> | <img src="docs/screenshots/preview-chat.png" width="240" /> |

| 主题配色 | 服务器管理 |
|---|---|
| <img src="docs/screenshots/preview-themes.png" width="240" /> | <img src="docs/screenshots/preview-admin.png" width="240" /> |

## 功能

**账号与身份**
- 昵称 + 密码注册登录；**登录只认数字 ID**（昵称可以重复，ID 唯一）
- 注册后会强制提醒一次「记住你的 ID」，号码可一键复制
- 多设备登录、设备列表、单设备撤销 / 全部撤销
- 注销账号（密码二次确认，服主需先转让）

**聊天**
- 私聊 / 群聊 / 频道 / 全服公告频道
- 文字、图片、文件、语音、**联系人名片卡片**
- 引用回复、转发、撤回（占位持久化，重启仍在）、置顶、@所有人
- 已读回执、在线状态、草稿跨设备同步
- 消息分页：**新会话从最新一页往旧翻**，翻到顶可以继续向前加载（`beforeSeq`）
- 断线重连 + 断线期间的消息按 seq 补齐；**加载失败自动重试**，空会话不报错

**群管理（对标 QQ）**
- 群主 / 管理员 / 成员三级权限；设撤管理员、禁言（单人 + 全员）、踢人、转让群主
- 群公告、群名片、@所有人、群投票、群文件 / 群相册 / 语音聚合
- 精华消息
- 入群**审核制**：群里发邀请 → 对方在通讯录「群审核」里同意才进群（群主/管理员可直接拉人）

**服务器管理**
- **服务器状态**（只读）：名称、地址、版本、在线人数、成员数、消息数、存储、保留天数、带宽、运行时长、关停计划
- **服务器管理**（服主与服务器管理员可见）：全服公告、停服公告、紧急公告、公告发布人设置、设为服务器管理员、转让服主、邀请入驻、低带宽模式
- 服务器关停 / 迁移提示（红色弹窗 + 紧急公告全局弹出）
- 低带宽模式：会话列表精简、分页变小、推送合并

**其他**
- 中文 / English / 日本語 / Español / Русский 五语言
- Material 3 动态取色（跟随壁纸，取不到回落蓝色基线）
- 宽屏自适应：手机单栏 → 平板双栏（左导航常驻，二级页进右栏）
- 深色模式、丰富的动效
- 跨设备迁移（二维码 + 6 位口令 + 分块续传 + 校验报告）
- 本地备份与导出（`.aegisbak`，AES-256-GCM 加密）

## 技术栈

| 层 | 技术 |
|---|---|
| 服务端 | Node.js 24（**零第三方依赖**）、JSON 文件持久化、手写 WebSocket、HTTPS（自签证书） |
| 客户端 | Kotlin 2.x、Jetpack Compose、Material 3、OkHttp、kotlinx.serialization、Google Tink |
| 共享模块 | Kotlin Multiplatform（`shared/`）：协议 DTO、i18n 词条、纯加密编解码、时间线逻辑 |
| 部署 | 阿里云 ECS + systemd + 自签证书；也可用任意一台 Linux（内存占用 < 200MB） |

## 快速开始

**1. 跑服务端**

```bash
git clone https://github.com/junxi8686/aegis-server.git
cd aegis-server
node src/server.mjs --port 8080 --data ./data
# 需要 HTTPS：--https-port 8444 --tls-cert cert.pem --tls-key key.pem
```

默认监听 127.0.0.1；对外提供服务用 `--host 0.0.0.0`，前面套 Nginx/Caddy 或直接开 TLS。

**2. 构建安卓客户端**

```bash
cd aegis-clients/android
# 需要一个 keystore.properties 指向你的签名文件
./gradlew :app:assembleRelease
```

产物在 `app/build/outputs/apk/release/`。项目开启了 R8 代码裁剪 + 资源压缩 + 只保留真机架构，正式包约 23 MB。

**3. 首次使用**

打开 App → 选「官方服务器」（或自己添加服务器地址）→ 注册。**服务器上第一个注册的账号就是所有者（uid 1）**。

## 安全说明

- 普通聊天由服务器转发并保管密钥，走 HTTPS；服务器管理员在数据库层面可以看到消息内容——这是「换设备无缝」的代价，与 Telegram 的普通聊天一致。
- 私密聊天（端到端加密）在当前版本**已隐藏入口**，恢复需要把 `SECRET_CHAT_VISIBLE` 与 `E2EE_UI_VISIBLE` 改成 `true` 重新打包。
- 上传的图片在客户端先压缩再上传；附件下载需要携带登录令牌。

## 许可证

本项目以 **GNU Affero General Public License v3.0（AGPL-3.0）** 发布，完整文本见 [LICENSE](LICENSE)。

简单说：

- ✅ 可以自由使用、修改、自建服务器、二次分发；
- ✅ 商用也可以（只要遵守协议）；
- ⚠️ **改了代码并且对外提供服务（包括 SaaS / 自建服务器给他人用），必须公开你修改后的完整源码**；
- ⚠️ 分发时必须保留版权声明与许可文本，并注明修改；
- ❌ 不能把本项目（或其修改版）做成闭源服务对外提供。

这正符合本项目的定位：代码公开、可以自托管，但不允许别人拿去做闭源商业服务。

## 版权

本项目（服务端 + 客户端）由 **Vxcore** 独立设计、开发与维护。

© 2026 Vxcore · 版权所有 ｜ 以 AGPL-3.0 授权 ｜ QQ 490711920
