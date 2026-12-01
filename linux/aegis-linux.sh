#!/usr/bin/env bash
# Aegis for Linux —— 用 Waydroid 跑同一个 Android 安装包。
#
# 为什么不是原生程序：Aegis 客户端是 Android 原生 App（Kotlin + Jetpack Compose +
# Android 私有 API：Activity / Context / SharedPreferences / SQLite / 系统 WebRTC）。
# 这些 API 在普通 Linux 进程里不存在，所以没法把同一份代码直接编译成 .so/ELF 程序。
# 用 Waydroid（Linux 上的 Android 容器）跑同一个 APK，得到的就是**界面和功能完全一致**
# 的客户端，而且和手机版共用同一个服务器、同一套数据。
set -euo pipefail

APK_NAME="Aegis-release.apk"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APK="$HERE/$APK_NAME"
PKG="com.aegis.chat"
ACTIVITY="$PKG/.MainActivity"

die() { echo "错误：$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null 2>&1 || die "缺少 $1，请先安装（见 README-linux.md）"; }

need waydroid
command -v adb >/dev/null 2>&1 || ADB="waydroid adb shell"
[ -f "$APK" ] || die "同目录下找不到 $APK_NAME"

# 1) 会话没起来就先起（首次初始化需要图形会话）
if ! waydroid status 2>/dev/null | grep -q "Session:.*RUNNING"; then
  echo "启动 Waydroid 会话…"
  waydroid session start >/dev/null 2>&1 &
  for _ in $(seq 1 60); do
    waydroid status 2>/dev/null | grep -q "Session:.*RUNNING" && break
    sleep 1
  done
fi
waydroid status 2>/dev/null | grep -q "Session:.*RUNNING" || die "Waydroid 会话没起来，先手动执行 waydroid session start 看看报错"

# 2) 没装过就装（版本不同也重装）
installed_ver="$(waydroid shell pm dump "$PKG" 2>/dev/null | grep -m1 versionName | awk -F= '{print $2}' | tr -d ' ' || true)"
apk_ver="$( (command -v aapt2 >/dev/null && aapt2 dump badging "$APK" 2>/dev/null) \
           || (command -v aapt >/dev/null && aapt dump badging "$APK" 2>/dev/null) \
           || true )"
apk_ver="$(echo "$apk_ver" | grep -m1 package: | sed -n "s/.*versionName='\([^']*\)'.*/\1/p")"

if [ "$installed_ver" != "$apk_ver" ] || [ -z "$installed_ver" ]; then
  echo "安装 $APK_NAME（$apk_ver）…"
  waydroid app install "$APK"
fi

# 3) 启动
echo "启动 Aegis…"
waydroid app launch "$PKG" >/dev/null 2>&1 || waydroid shell am start -n "$ACTIVITY" >/dev/null
