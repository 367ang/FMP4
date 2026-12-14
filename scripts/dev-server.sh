#!/usr/bin/env bash
# FMP4 本地前后端常驻服务管理（macOS launchd LaunchAgent）。
#
# 解决的问题：mvn spring-boot:run / pnpm dev 挂在终端或会话里，会话结束进程即退出——
# 前端 Vite 代理 /api → 127.0.0.1:8080 报 ECONNREFUSED、5174 打不开。注册为 LaunchAgent 后：
# 登录自启（RunAtLoad）、崩溃自动拉起（KeepAlive）、不再随终端退出。
#
# 前置（server 服务）：本机基础设施已运行（PostgreSQL 5432 / Redis 6379 / Kafka 9092 /
# MinIO 9000，后端 application.yml 默认值即指向它们）；Java 21 + Maven。
# 前置（web 服务）：Node 22 + pnpm；代理 /api → 8080（依赖 server 服务已安装）。
#
# 用法（服务：server = 后端 :8080，web = 前端 :5174）：
#   scripts/dev-server.sh server install [--manual] [server-dir]  # 安装并启动；默认 <脚本所在仓库>/server
#   scripts/dev-server.sh web install [--manual] [web-dir]        # 安装并启动；默认 <脚本所在仓库>/web（端口 5174）
#     --manual：生成 RunAtLoad=false（由 fmp4-ctl.sh 手动拉起）；缺省 RunAtLoad=true（登录自启）
#   scripts/dev-server.sh server|web start|stop|restart|status|logs [n]|uninstall
#
# 日志：~/Library/Logs/fmp4-backend.log / fmp4-web.log
# LaunchAgent：~/Library/LaunchAgents/com.fmp4.backend.plist / com.fmp4.web.plist
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR" rev-parse --show-toplevel 2>/dev/null || echo "$SCRIPT_DIR/..")"

SERVICE="${1:-}"
CMD="${2:-}"
ARG3="${3:-}"

log() { printf '[fmp4-%s] %s\n' "$SERVICE" "$*"; }
die() { printf '[fmp4-%s] 错误：%s\n' "$SERVICE" "$*" >&2; exit 1; }

uid() { id -u; }

# ---- 服务配置 ----
# ---- 服务配置（LABEL/PLIST/LOG/PORT/DIR/HEALTH_OK 在 init_* 中按服务初始化） ----

init_server() {
  LABEL="com.fmp4.backend"
  PLIST="$HOME/Library/LaunchAgents/${LABEL}.plist"
  LOG="$HOME/Library/Logs/fmp4-backend.log"
  PORT=8080
  DIR="${ARG3:-$REPO_ROOT/server}"
  HEALTH_OK() { curl -s --max-time 2 "http://127.0.0.1:${PORT}/actuator/health" 2>/dev/null | grep -q '"UP"'; }
}

init_web() {
  LABEL="com.fmp4.web"
  PLIST="$HOME/Library/LaunchAgents/${LABEL}.plist"
  LOG="$HOME/Library/Logs/fmp4-web.log"
  PORT=5174
  DIR="${ARG3:-$REPO_ROOT/web}"
  HEALTH_OK() { [ "$(curl -s --max-time 2 -o /dev/null -w '%{http_code}' "http://127.0.0.1:${PORT}/" 2>/dev/null)" = "200" ]; }
}

bootout() { launchctl bootout "gui/$(uid)/${LABEL}" 2>/dev/null || launchctl unload "$PLIST" 2>/dev/null || true; }

kill_service_port() {
  local pids
  pids="$(lsof -tiTCP:$PORT -sTCP:LISTEN 2>/dev/null || true)"
  if [ -n "$pids" ]; then
    log "清理 $PORT 端口残留进程：$pids"
    echo "$pids" | xargs kill 2>/dev/null || true
    sleep 1
  fi
}

wait_ready() {
  local i=0
  while [ "$i" -lt 120 ]; do
    if HEALTH_OK; then return 0; fi
    sleep 2
    i=$((i + 1))
  done
  return 1
}

cmd_install() {
  # 解析 install 的可选参数：--manual / --auto 与 [dir]，位置可任意
  local manual=false dir_arg="" a
  for a in "$@"; do
    case "$a" in
      --manual) manual=true ;;
      --auto)   manual=false ;;
      *)        dir_arg="$a" ;;
    esac
  done
  [ -n "$dir_arg" ] && DIR="$dir_arg" || DIR="${REPO_ROOT}/${SERVICE}"
  local RUN_AT_LOAD=true
  if [ "$manual" = true ]; then RUN_AT_LOAD=false; fi

  case "$SERVICE" in
    server)
      [ -f "$DIR/pom.xml" ] || die "未找到 $DIR/pom.xml（用法：dev-server.sh server install [--manual] [server-dir]）"
      MVN="$(command -v mvn || echo /opt/homebrew/bin/mvn)"
      [ -x "$MVN" ] || die "未找到 mvn"
      if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then JAVA_HOME="$JAVA_HOME"; else
        JAVA_HOME="$(/usr/libexec/java_home -v 21 2>/dev/null || true)"
        [ -n "$JAVA_HOME" ] || JAVA_HOME="$(ls -d /opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home 2>/dev/null || true)"
        [ -n "$JAVA_HOME" ] || die "未找到 Java 21（JAVA_HOME）"
      fi
      RUN="exec '$MVN' -f '$DIR/pom.xml' spring-boot:run"
      ;;
    web)
      [ -f "$DIR/package.json" ] || die "未找到 $DIR/package.json（用法：dev-server.sh web install [--manual] [web-dir]）"
      PNPM="$(command -v pnpm || echo /opt/homebrew/bin/pnpm)"
      [ -x "$PNPM" ] || die "未找到 pnpm"
      RUN="exec '$PNPM' --dir '$DIR' dev --port ${PORT} --strictPort"
      ;;
  esac

  # 动态解析 node 目录（与 fmp4-ctl.sh 的 web-plist 保持一致）：
  # 优先当前 PATH 中的 node，取不到时扫描 Homebrew 的 node@X（取最新版）。
  NODE_BIN="$(dirname "$(command -v node 2>/dev/null)" 2>/dev/null)"
  if [ ! -x "${NODE_BIN:-/nonexistent}/node" ]; then
    NODE_BIN="$(ls -d /opt/homebrew/opt/node@*/bin 2>/dev/null | sort | tail -1)"
  fi
  if [ -n "$NODE_BIN" ] && [ -x "$NODE_BIN/node" ]; then
    BASE_PATH="/opt/homebrew/bin:${NODE_BIN}:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
  else
    BASE_PATH="/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
  fi

  mkdir -p "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
  bootout
  kill_service_port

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
    <string>${RUN}</string>
  </array>
  <key>WorkingDirectory</key>
  <string>${DIR}</string>
  <key>EnvironmentVariables</key>
  <dict>
    <key>PATH</key>
    <string>${BASE_PATH}</string>
$(if [ "$SERVICE" = "server" ]; then
  printf '    <key>JAVA_HOME</key>\n    <string>%s</string>\n' "$JAVA_HOME"
fi)
  </dict>
  <key>RunAtLoad</key>
  <${RUN_AT_LOAD}/>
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
  log "LaunchAgent 已安装：${PLIST}（服务对象：${DIR}）"
  log "等待就绪（首次可能需编译，最长约 4 分钟）…"
  if wait_ready; then
    case "$SERVICE" in
      server) log "后端已就绪：http://127.0.0.1:${PORT}/actuator/health → UP" ;;
      web) log "前端已就绪：http://127.0.0.1:${PORT}/" ;;
    esac
  else
    log "超时未就绪——查看日志：scripts/dev-server.sh $SERVICE logs 100"
    exit 1
  fi
}

cmd_start() {
  [ -f "$PLIST" ] || die "尚未安装：先执行 scripts/dev-server.sh $SERVICE install"
  launchctl kickstart -k "gui/$(uid)/${LABEL}"
  log "已触发重启，等待就绪…"
  if wait_ready; then log "服务已就绪（端口 $PORT）"; else log "超时未就绪——查看日志：scripts/dev-server.sh $SERVICE logs 100"; exit 1; fi
}

cmd_stop() {
  bootout
  kill_service_port
  log "服务已停止（LaunchAgent 配置保留，可 start 再启动；uninstall 彻底移除）"
}

cmd_restart() { cmd_stop; cmd_start; }

cmd_status() {
  local state
  state="$(launchctl print "gui/$(uid)/${LABEL}" 2>/dev/null | awk '/state =/ {print $3; exit}')"
  if [ -n "$state" ]; then
    log "LaunchAgent：已加载（state = $state）"
    grep -o "exec '[^']*'" "$PLIST" 2>/dev/null | head -1 | sed 's/^/  程序：/;s/exec //' || true
  else
    log "LaunchAgent：未加载（$PLIST 不存在或未 bootstrap）"
  fi
  if HEALTH_OK; then
    log "健康检查：端口 $PORT → 正常"
  else
    log "健康检查：端口 $PORT 不可达"
  fi
}

cmd_logs() { tail -n "${ARG3:-80}" "$LOG"; }

cmd_uninstall() {
  bootout
  kill_service_port
  rm -f "$PLIST"
  log "LaunchAgent 已移除（日志保留于 $LOG）"
}

case "$SERVICE" in
  server) init_server ;;
  web) init_web ;;
  *) die "用法：scripts/dev-server.sh server|web install [--manual] [dir] | start | stop | restart | status | logs [n] | uninstall" ;;
esac

case "$CMD" in
  install) cmd_install "${@:3}" ;;
  start) cmd_start ;;
  stop) cmd_stop ;;
  restart) cmd_restart ;;
  status) cmd_status ;;
  logs) cmd_logs ;;
  uninstall) cmd_uninstall ;;
  *) die "用法：scripts/dev-server.sh server|web install [--manual] [dir] | start | stop | restart | status | logs [n] | uninstall" ;;
esac
