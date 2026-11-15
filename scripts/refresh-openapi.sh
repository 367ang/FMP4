#!/usr/bin/env bash
# 刷新 OpenAPI 契约：从运行中的后端 /v3/api-docs 覆盖 web/openapi.json
#
# 用法：
#   scripts/refresh-openapi.sh                      # 默认从 http://localhost:8080/v3/api-docs
#   API_SOURCE=http://localhost:8080/v3/api-docs scripts/refresh-openapi.sh
#
# 契约刷新后，再执行：cd web && pnpm gen:api
# （前端类型一律由 pnpm gen:api 从静态契约 web/openapi.json 生成，不直接连后端）
#
# 产物：web/openapi.json（契约，随代码提交；schema.d.ts 由其生成，勿手改）

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_FILE="$REPO_ROOT/web/openapi.json"
API_SOURCE="${API_SOURCE:-http://localhost:8080/v3/api-docs}"

echo "==> OpenAPI 来源: $API_SOURCE"
echo "==> 契约目标:     $OUT_FILE"

curl -fsS "$API_SOURCE" -o "$OUT_FILE"

echo "==> 契约已刷新：$OUT_FILE"
echo "==> 下一步：cd web && pnpm gen:api"
