# Aegis on Linux

在 Linux 上运行 Aegis，**界面和功能与手机版完全一致**——因为跑的就是同一个 Android 安装包。

## 为什么不直接编译一个 Linux 原生程序

Aegis 客户端是 Android 原生应用：Kotlin + Jetpack Compose，并且大量依赖 Android 专有 API（`Activity`、`Context`、`SharedPreferences`、`SQLite`、系统 `WebRTC`、通知与取色）。这些 API 在普通 Linux 进程里不存在，**同一份代码没有“直接编译成 ELF”的路径**。

能保证“UI 一样、功能一样”的做法只有两种：

| 方案 | 工作量 | 一致性 |
|---|---|---|
| **A. 用 Waydroid 跑同一个 APK**（本目录） | 装好即可用 | **100%**，就是同一个 App |
| B. 把 UI 迁到 Compose Multiplatform 重写 | 数千行 Android API 需要替换，通话/通知/取色都要重做 | 需要长期对齐，容易落后 |

所以这里用 A：Linux 上的 Android 容器（Waydroid）跑 `Aegis-release.apk`，桌面图标点开就是 App 本体。

## 安装

### 1. 装 Waydroid（一次性）

Debian / Ubuntu：

```bash
sudo apt install -y curl ca-certificates python3
curl -s https://repo.waydro.id | sudo bash
sudo apt install -y waydroid

sudo waydroid init                      # 首次初始化，约 1GB 下载
sudo systemctl enable --now waydroid-container
```

> 需要 Wayland 会话（GNOME / KDE 默认就是）。X11 下 Waydroid 会退化成窗口模式，也能用。
> 国内网络如果 `waydroid init` 的镜像卡住，可以换成国内镜像后再执行一次。

### 2. 装 Aegis

```bash
cd linux
sudo ./install.sh
```

它会做三件事：把 APK 和启动脚本放到 `/opt/aegis-linux/`、注册 `/usr/share/applications/aegis.desktop`、然后你就能在应用菜单里搜到 **Aegis**。

不想装到系统里也可以直接跑：

```bash
./aegis-linux.sh
```

脚本会自动：拉起 Waydroid 会话 → 检查已装版本和 APK 版本是否一致（不一致就重装）→ 启动 App。

## 已装版本与升级

```bash
# 看当前容器里的版本
waydroid shell dumpsys package com.aegis.chat | grep versionName
```

升级只要把新的 `Aegis-release.apk` 覆盖到本目录，再跑一次 `./aegis-linux.sh`（或 `sudo ./install.sh`）。脚本比对版本号后会自动重装，**聊天数据在容器里保留**（除非卸载 App）。

## 卸载

```bash
sudo rm -rf /opt/aegis-linux /usr/share/applications/aegis.desktop
waydroid shell pm uninstall com.aegis.chat   # 想连 App 数据一起清掉再执行这句
```

## 常见问题

**启动没反应**：先 `waydroid status` 看会话是不是 `RUNNING`；没起来就手动 `waydroid session start` 看报错。

**提示找不到 adb**：脚本用 `waydroid app` 启动，不强制需要 adb；要装 APK 需要 `waydroid` 命令本身在 PATH 里。

**没有声音 / 麦克风**：Waydroid 的音频走 PulseAudio/PipeWire，检查 `pactl info` 是否能连上；通话功能需要容器把麦克风权限给到 App。

**多显示器 / 缩放**：Waydroid 默认跟随主显示器分辨率；高分屏可在 `waydroid.cfg` 里调 `width/height`。

---

© 2026 Vxcore · 以 AGPL-3.0 授权 · QQ 490711920
