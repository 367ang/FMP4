#!/usr/bin/env bash
# FMP4 本地服务手动管理：launchd 只做按需托管，不做开机自启
set -uo pipefail
DOMAIN="gui/$(id -u)"
LA="$HOME/Library/LaunchAgents"

NAMES=(pg redis kafka minio server web)
LABELS=(sh.brew.postgresql@16 sh.brew.redis sh.brew.kafka sh.brew.minio com.fmp4.backend com.fmp4.web)
PLISTS=("$LA"/sh.brew.postgresql@* "$LA/sh.brew.redis.plist" "$LA/sh.brew.kafka.plist" \
        "$LA/sh.brew.minio.plist" "$LA/com.fmp4.backend.plist" "$LA/com.fmp4.web.plist")
PORTS=(5432 6379 9092 9000 8080 5174)
LOGS=(/opt/homebrew/var/log/postgresql@16.log /opt/homebrew/var/log/redis.log \
      /opt/homebrew/var/log/kafka/kafka_output.log /opt/homebrew/var/log/minio.log \
      "$HOME/Library/Logs/fmp4-backend.log" "$HOME/Library/Logs/fmp4-web.log")

state_of() { launchctl print "$DOMAIN/${LABELS[$1]}" 2>/dev/null | awk '/state =/{print $3; exit}'; }
idx() { for i in "${!NAMES[@]}"; do [ "${NAMES[$i]}" = "$1" ] && { echo "$i"; return 0; }; done; return 1; }
boot_one() { launchctl bootstrap "$DOMAIN" "${PLISTS[$1]}" 2>/dev/null || true; }
start_one() {
  local i=$1 s
  s=$(state_of "$i")
  if [ "$s" = "running" ]; then echo "  ${NAMES[$i]}: 已在运行，跳过"; return 0; fi
  boot_one "$i"
  # 后台触发启动：kickstart 本身会阻塞等待 running，服务起不来时会永久卡住终端，
  # 故放到后台；就绪与否统一由 up 分支的端口轮询判定。
  launchctl kickstart "$DOMAIN/${LABELS[$i]}" >/dev/null 2>&1 &
  echo "  ${NAMES[$i]}: 已触发启动（状态 $(state_of "$i")）"
}
stop_one() { launchctl bootout "$DOMAIN/${LABELS[$1]}" 2>/dev/null || true; }

case "${1:-status}" in
  up)
    echo "== 启动（仅拉起未运行的服务）=="
    for n in pg redis kafka minio server web; do i=$(idx "$n") && start_one "$i"; sleep 1; done
    echo "== 等待就绪（最多 60 秒，按端口判断）=="
    for n in pg redis kafka minio server web; do
      i=$(idx "$n") || continue; p=${PORTS[$i]}; left=60
      while [ "$left" -gt 0 ]; do
        lsof -nP -iTCP:$p -sTCP:LISTEN >/dev/null 2>&1 && break
        sleep 1; left=$((left-1))
      done
      if [ "$left" -gt 0 ]; then echo "  ${NAMES[$i]} :$p 已就绪"; else echo "  ${NAMES[$i]} :$p 超时未就绪（查 logs ${NAMES[$i]}）"; fi
    done ;;
  down)
    echo "== 停止（反向）=="
    for n in web server minio kafka redis pg; do i=$(idx "$n") && stop_one "$i" && echo "  ${n}: 已停止"; done ;;
  status)
    for i in "${!NAMES[@]}"; do
      s=$(state_of "$i")
      port_ok=$(lsof -nP -iTCP:${PORTS[$i]} -sTCP:LISTEN >/dev/null 2>&1 && echo "LISTEN" || echo "-")
      printf '%-7s %-20s %-14s :%-5s %s\n' "${NAMES[$i]}" "${LABELS[$i]}" "${s:-未加载}" "${PORTS[$i]}" "$port_ok"
    done ;;
  logs)
    i=$(idx "${2:?服务名: pg|redis|kafka|minio|server|web}") && tail -n "${3:-80}" "${LOGS[$i]}" ;;
  web-plist)
    # 动态解析 node 目录：优先当前 PATH 中的 node，其次扫描 Homebrew 的 node@X（取最新版）。
    # plist 是静态 XML，不能写 $(...)，只能在生成时把解析结果写死进去。
    NODE_BIN="$(dirname "$(command -v node 2>/dev/null)" 2>/dev/null)"
    if [ ! -x "${NODE_BIN:-/nonexistent}/node" ]; then
      NODE_BIN="$(ls -d /opt/homebrew/opt/node@*/bin 2>/dev/null | sort | tail -1)"
    fi
    if [ -z "$NODE_BIN" ] || [ ! -x "$NODE_BIN/node" ]; then
      echo "找不到 node，无法生成 plist" >&2; exit 1
    fi
    PNPM="$(command -v pnpm 2>/dev/null || echo /opt/homebrew/bin/pnpm)"
    WEB_DIR="$(plutil -extract WorkingDirectory raw -o - "$LA/com.fmp4.web.plist" 2>/dev/null)"
    [ -n "$WEB_DIR" ] || { echo "无法从现有 plist 读取 WorkingDirectory" >&2; exit 1; }
    NEW_PATH="/opt/homebrew/bin:$NODE_BIN:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
    cat > "$LA/com.fmp4.web.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>EnvironmentVariables</key>
	<dict>
		<key>PATH</key>
		<string>$NEW_PATH</string>
	</dict>
	<key>KeepAlive</key>
	<true/>
	<key>Label</key>
	<string>com.fmp4.web</string>
	<key>ProgramArguments</key>
	<array>
		<string>/bin/bash</string>
		<string>-c</string>
		<string>exec '$PNPM' --dir '$WEB_DIR' dev --port 5174 --strictPort</string>
	</array>
	<key>RunAtLoad</key>
	<false/>
	<key>StandardErrorPath</key>
	<string>$HOME/Library/Logs/fmp4-web.log</string>
	<key>StandardOutPath</key>
	<string>$HOME/Library/Logs/fmp4-web.log</string>
	<key>ThrottleInterval</key>
	<integer>15</integer>
	<key>WorkingDirectory</key>
	<string>$WEB_DIR</string>
</dict>
</plist>
PLIST
    launchctl bootout "$DOMAIN/com.fmp4.web" 2>/dev/null || true
    sleep 1
    launchctl bootstrap "$DOMAIN" "$LA/com.fmp4.web.plist" 2>/dev/null || true
    launchctl kickstart "$DOMAIN/com.fmp4.web" >/dev/null 2>&1 &
    echo "web plist 已重新生成并加载（node: $NODE_BIN）" ;;
  *) echo "用法：$0 up|down|status|logs <pg|redis|kafka|minio|server|web> [行数] | web-plist" >&2; exit 1 ;;
esac
