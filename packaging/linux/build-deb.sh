#!/usr/bin/env bash
set -euo pipefail

# Build a standard Ubuntu/Debian package for Smartchat Term.
#
# The package installs:
#   /opt/scterm/scterm.jar
#   /usr/bin/scterm
#   /usr/share/applications/scterm.desktop
#   /usr/share/icons/hicolor/256x256/apps/scterm.png
#
# It depends on a desktop-capable OpenJDK runtime. Ubuntu 24.04 provides
# openjdk-21-jre; Debian/Ubuntu with Java 21 can also satisfy it via a local
# JDK because the launcher respects JAVA_HOME.

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"

if [[ -z "${SCTERM_VERSION:-}" ]]; then
  SCTERM_VERSION="$(sed -n 's:.*<version>\([^<][^<]*\)</version>.*:\1:p' pom.xml | head -n 1 | tr -d '[:space:]')"
fi
if [[ -z "$SCTERM_VERSION" ]]; then
  echo "无法从 pom.xml 读取版本号" >&2
  exit 1
fi

DEB_REVISION="${DEB_REVISION:-1}"
PACKAGE_VERSION="${SCTERM_VERSION}-${DEB_REVISION}"
ARCH="$(dpkg --print-architecture 2>/dev/null || true)"
if [[ -z "$ARCH" ]]; then
  case "$(uname -m)" in
    x86_64) ARCH="amd64" ;;
    aarch64) ARCH="arm64" ;;
    *) ARCH="$(uname -m)" ;;
  esac
fi

JAR="$ROOT/target/scterm.jar"
ICON_SOURCE="$ROOT/packaging/linux/scterm.png"
if [[ ! -f "$JAR" ]]; then
  echo "缺少 $JAR；请先在 Windows 或 Linux 上运行：./mvnw -DskipTests package" >&2
  exit 1
fi
if [[ ! -f "$ICON_SOURCE" ]]; then
  echo "缺少 Linux 图标：$ICON_SOURCE" >&2
  exit 1
fi

# Build metadata on the WSL/Linux native filesystem. Bind-mounted Windows
# drives often report 0777 for every directory, which dpkg-deb rejects for
# DEBIAN. The final artifact is still copied to the project's dist/ directory.
STAGING_ROOT="${SCTERM_DEB_WORKDIR:-$HOME/.cache/scterm-deb}"
PKG_ROOT="$STAGING_ROOT/scterm_${PACKAGE_VERSION}_${ARCH}"
rm -rf "$PKG_ROOT"
mkdir -p \
  "$PKG_ROOT/DEBIAN" \
  "$PKG_ROOT/opt/scterm" \
  "$PKG_ROOT/usr/bin" \
  "$PKG_ROOT/usr/share/applications" \
  "$PKG_ROOT/usr/share/icons/hicolor/256x256/apps" \
  "$PKG_ROOT/usr/share/doc/scterm"

install -m 0644 "$JAR" "$PKG_ROOT/opt/scterm/scterm.jar"
install -m 0644 "$ICON_SOURCE" "$PKG_ROOT/usr/share/icons/hicolor/256x256/apps/scterm.png"

cat > "$PKG_ROOT/usr/bin/scterm" <<'LAUNCHER'
#!/bin/sh
set -eu

# Prefer an explicit JAVA_HOME. Otherwise use PATH and finally common JDK 21 locations.
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
elif command -v java >/dev/null 2>&1; then
  JAVA="$(command -v java)"
else
  for candidate in \
    /usr/lib/jvm/java-21-openjdk-amd64/bin/java \
    /usr/lib/jvm/java-21-openjdk-arm64/bin/java \
    /usr/lib/jvm/java-21-openjdk/bin/java; do
    if [ -x "$candidate" ]; then
      JAVA="$candidate"
      break
    fi
  done
fi

if [ -z "${JAVA:-}" ]; then
  echo "未找到 Java 21 运行时。请安装 openjdk-21-jre，或设置 JAVA_HOME。" >&2
  exit 127
fi

exec "$JAVA" \
  -Dfile.encoding=UTF-8 \
  -Dawt.useSystemAAFontSettings=on \
  -Dswing.aatext=true \
  -jar /opt/scterm/scterm.jar \
  "$@"
LAUNCHER
chmod 0755 "$PKG_ROOT/usr/bin/scterm"

cat > "$PKG_ROOT/usr/share/applications/scterm.desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=Smartchat Term
GenericName=SSH Workspace
Comment=本地优先的 SSH 工作台、终端、SFTP 与 AI 命令审批
Exec=/usr/bin/scterm %U
Icon=scterm
Terminal=false
Categories=Network;FileTransfer;TerminalEmulator;Development;
Keywords=SSH;Terminal;SFTP;Server;AI;SCterm;
StartupNotify=true
StartupWMClass=com-scterm-SctermApplication
DESKTOP
chmod 0644 "$PKG_ROOT/usr/share/applications/scterm.desktop"

cat > "$PKG_ROOT/DEBIAN/control" <<CONTROL
Package: scterm
Version: ${PACKAGE_VERSION}
Section: net
Priority: optional
Architecture: ${ARCH}
Maintainer: Smartchat Studio <liuzhi1986@outlook.com>
Installed-Size: $(du -sk "$PKG_ROOT/opt" | awk '{print $1}')
Depends: openjdk-21-jre | openjdk-21-jdk, fontconfig, libc6
Recommends: fonts-noto-cjk
Suggests: openssh-client
Description: Smartchat Term / SCterm - local-first SSH workspace
 Smartchat Term is a desktop SSH workspace with connection folders,
 a multi-tab terminal, SFTP file management, resource dashboards,
 command audit logs, and an AI assistant whose commands require
 explicit human approval.
CONTROL
chmod 0644 "$PKG_ROOT/DEBIAN/control"

cat > "$PKG_ROOT/DEBIAN/postinst" <<'POSTINST'
#!/bin/sh
set -e
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database -q /usr/share/applications || true
fi
if command -v gtk-update-icon-cache >/dev/null 2>&1; then
  gtk-update-icon-cache -q -t -f /usr/share/icons/hicolor || true
fi
exit 0
POSTINST

cat > "$PKG_ROOT/DEBIAN/postrm" <<'POSTRM'
#!/bin/sh
set -e
if command -v update-desktop-database >/dev/null 2>&1; then
  update-desktop-database -q /usr/share/applications || true
fi
if command -v gtk-update-icon-cache >/dev/null 2>&1; then
  gtk-update-icon-cache -q -t -f /usr/share/icons/hicolor || true
fi
exit 0
POSTRM
chmod 0755 "$PKG_ROOT/DEBIAN/postinst" "$PKG_ROOT/DEBIAN/postrm"

cat > "$PKG_ROOT/usr/share/doc/scterm/copyright" <<'COPYRIGHT'
Format: https://www.debian.org/doc/packaging-manuals/copyright-format/1.0/
Upstream-Name: Smartchat Term
Upstream-Contact: Smartchat Studio <liuzhi1986@outlook.com>
Source: https://github.com/liamliu1986/scterm

Files: *
Copyright: 2026 Smartchat Studio
License: MITNC-1.0
 License text is available in /usr/share/doc/scterm/LICENSE.gz when present,
 and at https://github.com/liamliu1986/scterm/blob/main/LICENSE.
 Third-party components and bundled fonts follow their own licenses; see
 https://github.com/liamliu1986/scterm/blob/main/THIRD-PARTY-NOTICES.md.
COPYRIGHT
chmod 0644 "$PKG_ROOT/usr/share/doc/scterm/copyright"

if [[ -f "$ROOT/LICENSE" ]]; then
  gzip -9 -c "$ROOT/LICENSE" > "$PKG_ROOT/usr/share/doc/scterm/LICENSE.gz"
  chmod 0644 "$PKG_ROOT/usr/share/doc/scterm/LICENSE.gz"
fi

mkdir -p "$ROOT/dist"
OUTPUT="$ROOT/dist/Scterm-Ubuntu-${SCTERM_VERSION}-${ARCH}.deb"
rm -f "$OUTPUT"

# --root-owner-group keeps installed file ownership as root:root even when
# dpkg-deb is invoked from WSL on a DrvFs mount.
dpkg-deb --root-owner-group --build "$PKG_ROOT" "$OUTPUT"

echo
echo "DEB 已生成：$OUTPUT"
dpkg-deb -I "$OUTPUT"
echo "--- 关键内容 ---"
dpkg-deb -c "$OUTPUT" | grep -E '/opt/scterm/scterm.jar|/usr/bin/scterm|scterm.desktop|scterm.png|copyright' || true
echo
sha256sum "$OUTPUT"
stat -c '大小：%s 字节' "$OUTPUT"
