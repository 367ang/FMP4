#!/usr/bin/env bash
# FMP4 本地后端常驻服务管理（macOS launchd LaunchAgent）。
#
# 解决的问题：后端以 mvn spring-boot:run 挂在终端/会话里，会话结束进程即退出，
# 前端 Vite 代理 /api → 127.0.0.1:8080 报 ECONNREFUSED。注册为 LaunchAgent 后：
# 登录自启（RunAtLoad）、崩溃自动拉起（KeepAlive）、不再随终端退出。
#
# 前置：本机基础设施已运行（PostgreSQL 5432 / Redis 6379 / Kafka 9092 / MinIO 9000，
# 后端 application.yml 默认值即指向它们）；Java 21 + Maven。
#
# 用法：
#   scripts/dev-server.sh install [server-dir]  # 安装并立即启动；默认 <脚本所在仓库>/server
#   scripts/dev-server.sh start                 # 启动（已注册则 kickstart 重启）
#   scripts/dev-server.sh stop                  # 停止（含 8080 残留进程兜底清理）
#   scripts/dev-server.sh restart               # 重启
#   scripts/dev-server.sh status                # 服务状态 + 健康检查 + 服务对象目录
#   scripts/dev-server.sh logs [n]              # 查看日志尾部（默认 80 行）
#   scripts/dev-server.sh uninstall             # 停止并移除 LaunchAgent
#
# 日志：~/Library/Logs/fmp4-backend.log ；LaunchAgent：~/Library/LaunchAgents/com.fmp4.backend.plist
set -euo pipefail

LABEL="com.fmp4.backend"
PLIST="$HOME/Library/LaunchAgents/${LABEL}.plist"
LOG_DIR="$HOME/Library/Logs"
LOG="$LOG_DIR/fmp4-backend.log"
HEALTH_URL="http://127.0.0.1:8080/actuator/health"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || echo "$SCRIPT_DIR/..")"
SERVER_DIR="${2:-$REPO_ROOT/server}"

log() { printf '[fmp4-backend] %s\n' "$*"; }
die() { printf '[fmp4-backend] 错误：%s\n' "$*" >&2; exit 1; }

resolve_mvn() {
  if [ -n "${MVN:-}" ] && [ -x "$MVN" ]; then echo "$MVN"; return; fi
  command -v mvn || echo /opt/homebrew/bin/mvn
}

resolve_java_home() {
  # 1) 显式 JAVA_HOME；2) /usr/libexec/java_home；3) Homebrew openjdk@21 / openjdk 兜底
  if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then echo "$JAVA_HOME"; return; fi
  local jh
  jh="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
  if [ -n "$jh" ]; then echo "$jh"; return; fi
  local candidate
  for candidate in \
    /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home \
    /opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home; do
    if [ -x "$candidate/bin/java" ]; then echo "$candidate"; return; fi
  done
  echo ""
}

uid() { id -u; }

bootout() { launchctl bootout "gui/$(uid)/${LABEL}" 2>/dev/null || launchctl unload "$PLIST" 2>/dev/null || true; }

kill_port_8080() {
  local pids
  pids="$(lsof -tiTCP:8080 -sTCP:LISTEN 2>/dev/null || true)"
  if [ -n "$pids" ]; then
    log "清理 8080 残留进程：$pids"
    echo "$pids" | xargs kill 2>/dev/null || true
    sleep 1
  fi
}

health() { curl -s --max-time 2 "$HEALTH_URL" 2>/dev/null | grep -q '"UP"'; }

wait_health() {
  local i=0
  while [ "$i" -lt 120 ]; do
    if health; then return 0; fi
    sleep 2
    i=$((i + 1))
  done
  return 1
}

cmd_install() {
  [ -f "$SERVER_DIR/pom.xml" ] || die "未找到 $SERVER_DIR/pom.xml（用法：install [server-dir]）"
  local mvn java_home
  mvn="$(resolve_mvn)"
  [ -x "$mvn" ] || die "未找到 mvn"
  java_home="$(resolve_java_home)"
  [ -n "$java_home" ] || die "未找到 Java 21（JAVA_HOME）"

  mkdir -p "$HOME/Library/LaunchAgents" "$LOG_DIR"
  bootout
  kill_port_8080

  cat > "$PLIST" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key>
  <string>${LABEL}</string>
  <key>ProgramArguments</key>
  <array>
    <string>/bin/bash</string>
    <string>-c</string>
    <string>exec '${mvn}' -f '${SERVER_DIR}/pom.xml' spring-boot:run</string>
  </array>
  <key>WorkingDirectory</key>
  <string>${SERVER_DIR}</string>
  <key>EnvironmentVariables</key>
  <dict>
    <key>JAVA_HOME</key>
    <string>${java_home}</string>
    <key>PATH</key>
    <string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string>
  </dict>
  <key>RunAtLoad</key>
  <true/>
  <key>KeepAlive</key>
  <true/>
  <key>ThrottleInterval</key>
  <integer>15</integer>
  <key>StandardOutPath</key>
  <string>${LOG}</string>
  <key>StandardErrorPath</key>
  <string>${LOG}</string>
</dict>
</plist>
PLIST

  launchctl bootstrap "gui/$(uid)" "$PLIST" 2>/dev/null || launchctl load "$PLIST"
  log "LaunchAgent 已安装：$PLIST（服务对象：$SERVER_DIR）"
  log "等待后端健康检查（首次需编译，最长约 4 分钟）…"
  if wait_health; then
    log "后端已就绪：$HEALTH_URL → UP"
  else
    log "超时未就绪——查看日志：scripts/dev-server.sh logs 100"
    exit 1
  fi
}

cmd_start() {
  [ -f "$PLIST" ] || die "尚未安装：先执行 scripts/dev-server.sh install"
  launchctl kickstart -k "gui/$(uid)/${LABEL}"
  log "已触发重启，等待健康检查…"
  if wait_health; then log "后端已就绪"; else log "超时未就绪——查看日志：scripts/dev-server.sh logs 100"; exit 1; fi
}

cmd_stop() {
  bootout
  kill_port_8080
  log "后端已停止（LaunchAgent 保留，可 start 再启动；uninstall 可彻底移除）"
}

cmd_restart() { cmd_stop; cmd_start; }

cmd_status() {
  local state
  state="$(launchctl print "gui/$(uid)/${LABEL}" 2>/dev/null | awk '/state =/ {print $3; exit}')"
  if [ -n "$state" ]; then
    log "LaunchAgent：已加载（state = $state）"
    grep -o "exec '[^']*'" "$PLIST" | head -1 | sed 's/^/  程序：/;s/exec //' || true
  else
    log "LaunchAgent：未加载（$PLIST 不存在或未 bootstrap）"
  fi
  if health; then
    log "健康检查：$HEALTH_URL → UP"
  else
    log "健康检查：8080 不可达"
  fi
}

cmd_logs() { tail -n "${2:-80}" "$LOG"; }

cmd_uninstall() {
  bootout
  kill_port_8080
  rm -f "$PLIST"
  log "LaunchAgent 已移除（日志保留于 $LOG）"
}

case "${1:-}" in
  install) cmd_install "$@" ;;
  start) cmd_start ;;
  stop) cmd_stop ;;
  restart) cmd_restart ;;
  status) cmd_status ;;
  logs) cmd_logs "$@" ;;
  uninstall) cmd_uninstall ;;
  *) die "用法：scripts/dev-server.sh install [server-dir] | start | stop | restart | status | logs [n] | uninstall" ;;
esac
