#!/usr/bin/env bash
# 把 Aegis 装成 Linux 桌面应用（Waydroid 方案）。
#   sudo ./install.sh
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEST=/opt/aegis-linux

[ "$(id -u)" -eq 0 ] || { echo "请用 sudo 运行：sudo ./install.sh"; exit 1; }

command -v waydroid >/dev/null || {
  echo "还没装 Waydroid。Debian/Ubuntu 上："
  echo "  sudo apt install -y curl ca-certificates python3"
  echo "  curl -s https://repo.waydro.id | sudo bash"
  echo "  sudo apt install -y waydroid"
  echo "  sudo waydroid init          # 首次初始化（约 1GB 下载）"
  echo "  sudo systemctl enable --now waydroid-container"
  exit 1
}

echo "安装到 $DEST …"
install -d "$DEST"
install -m 0755 "$HERE/aegis-linux.sh" "$DEST/aegis-linux.sh"
install -m 0644 "$HERE/Aegis-release.apk" "$DEST/Aegis-release.apk"
[ -f "$HERE/aegis.png" ] && install -m 0644 "$HERE/aegis.png" "$DEST/aegis.png"

install -d /usr/share/applications
install -m 0644 "$HERE/aegis.desktop" /usr/share/applications/aegis.desktop

echo "完成。应用菜单里搜 Aegis 即可启动；命令行：$DEST/aegis-linux.sh"
