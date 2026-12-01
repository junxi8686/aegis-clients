<div align="center">

<img src="docs/icon.png" width="96" alt="Aegis" />

# Aegis

**自托管 · 零依赖 · 端到端可控的即时通讯**

服务端一条命令跑起来，客户端是原生的 Android App

[![License](https://img.shields.io/badge/license-AGPL--3.0-0b57d0)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%2024%2B-0f766e)](android)
[![Language](https://img.shields.io/badge/Kotlin-2.x-6d28d9)](android)
[![Server](https://img.shields.io/badge/server-Node.js%2024%20%C2%B7%20zero%20deps-c2410c)](https://github.com/junxi8686/aegis-server)

[服务端仓库](https://github.com/junxi8686/aegis-server) · [下载 1.0](https://github.com/junxi8686/aegis-clients/releases/latest) · [问题反馈](https://github.com/junxi8686/aegis-clients/issues)

</div>

---

## 这是什么

一台自己的服务器 + 一个手机 App，就是完整的聊天系统。

- **服务端零第三方依赖**：只有 Node 内置模块，`node src/server.mjs` 直接跑，占用不到 200MB；
- **客户端是原生 Android**：Kotlin + Jetpack Compose + Material 3，不是网页套壳；
- **数据在你自己机器上**：账号、消息、图片、文件都落在服务端目录，没有第三方云；
- **一个人也能维护**：单进程、JSON 落盘、自带 2800+ 条接口测试。

<div align="center">

| 会话列表 | 聊天 · 投票 |
|:---:|:---:|
| <img src="docs/screenshots/preview-home.png" width="230" /> | <img src="docs/screenshots/preview-chat.png" width="230" /> |
| **主题配色** | **服务器管理** |
| <img src="docs/screenshots/preview-themes.png" width="230" /> | <img src="docs/screenshots/preview-admin.png" width="230" /> |

<sub>以上为项目 Compose 界面跑截图测试渲染的真实画面（`android/app/screenshots/` 共 57 张）</sub>

</div>

## 功能一览

<table>
<tr><td width="33%" valign="top">

**💬 聊天**
- 私聊 / 群聊 / 频道 / 全服公告
- 文字、图片、文件、语音
- 联系人名片卡片
- 引用 · 转发 · 撤回 · 置顶
- @所有人 · 已读回执 · 草稿同步

</td><td width="33%" valign="top">

**👥 群管理**
- 群主 / 管理员 / 成员三级
- 禁言（单人 / 全员）、踢人、转让
- 群公告 · 群名片 · 群投票
- 群文件 / 相册 / 语音聚合
- 精华消息 · 入群审核

</td><td width="34%" valign="top">

**🛠 服务器**
- 状态面板：在线 / 成员 / 消息 / 存储 / 带宽
- 全服公告 · 停服公告 · 紧急公告
- 公告发布人 · 服务器管理员
- 转让服主 · 邀请入驻
- 低带宽模式

</td></tr>
</table>

**其他**：五种语言 · Material 3 动态取色 · 深色模式 · 平板双栏 · 跨设备迁移 · 本地加密备份 · 断线补洞 · 加载失败自动重试

## 快速开始

**1 · 起服务端**（需要 Node.js 24）

```bash
git clone https://github.com/junxi8686/aegis-server.git
cd aegis-server
node src/server.mjs --host 0.0.0.0 --port 8080 --data ./data
```

要 HTTPS 就加证书参数：

```bash
node src/server.mjs --host 0.0.0.0 --https-port 8444 \
  --tls-cert cert.pem --tls-key key.pem --data ./data
```

**2 · 装客户端**

到 [Releases](https://github.com/junxi8686/aegis-clients/releases/latest) 下载 `Aegis-1.0-release.apk`（约 23 MB）直接安装；或自己构建：

```bash
cd aegis-clients/android
./gradlew :app:assembleRelease
```

**3 · 注册**

打开 App → 添加服务器地址 → 注册。**服务器上第一个注册的账号就是所有者（uid 1）**，登录只认数字 ID。

## 项目结构

```
aegis-clients/
├── android/     Android 客户端（Kotlin · Compose · Material 3）
│   ├── app/         应用本体
│   ├── screenshots/ 界面渲染图（截图测试产物，57 张）
│   └── app/src/test 单元测试 + 界面截图测试
├── shared/      两端共用的 Kotlin Multiplatform 模块（协议 DTO / i18n / 加密编解码）
└── linux/       Linux 运行方案（Waydroid 跑同一个 APK，界面与功能一致）

aegis-server/
├── src/        服务端（server.mjs · store.mjs · ws.mjs）
├── test/       冒烟测试（2800+ 断言）
└── docs/       协议与设计文档
```

## 安全说明

- 普通聊天由服务器转发并在服务器侧保管密钥，全程 HTTPS；换设备天然无缝——这是与 Telegram 普通聊天一致的取舍。
- 私密聊天（端到端加密）入口在当前版本已隐藏，需要时把 `SECRET_CHAT_VISIBLE`、`E2EE_UI_VISIBLE` 改为 `true` 重新打包。
- 图片在客户端先压缩再上传；附件下载需要携带登录令牌。

## 版权

由 **Vxcore** 独立设计、开发与维护。

© 2026 Vxcore · 版权所有 ｜ 以 AGPL-3.0 授权 ｜ QQ 490711920
