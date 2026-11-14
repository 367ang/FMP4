#!/usr/bin/env bash
# OpenAPI 类型生成脚本（P1-04-b）
# 依据：AGENTS.md 前端规则「API 类型由 openapi-typescript 从 OpenAPI 契约生成，先契约后页面，不手写字段类型」
#
# 用法：
#   scripts/gen-api.sh                 # 优先从运行中的后端 http://localhost:8080/v3/api-docs 生成
#   API_SOURCE=web/openapi.json scripts/gen-api.sh   # 从静态契约生成（后端未启动时）
#
# 产物：web/src/api/schema.d.ts（生成，勿手改）

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WEB_DIR="$REPO_ROOT/web"
OUT_FILE="$WEB_DIR/src/api/schema.d.ts"
API_SOURCE="${API_SOURCE:-http://localhost:8080/v3/api-docs}"

cd "$WEB_DIR"

echo "==> OpenAPI 来源: $API_SOURCE"
echo "==> 生成目标:     $OUT_FILE"

# openapi-typescript 支持直接读 URL 或本地文件
pnpm exec openapi-typescript "$API_SOURCE" -o "$OUT_FILE"

echo "==> 生成完成"
