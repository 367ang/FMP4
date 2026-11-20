#!/usr/bin/env bash
# PAY_ORDER 演示样本 HMAC 推送脚本（P3-11 / issue #15 验收 4：可重复执行的样本推送方式）。
#
# 签名规范（与服务端 HmacSignatureService 一致，概要设计 §11.1 上游客户端认证）：
#   待签名串 = {clientId}\n{timestamp}\n{nonce}\n{method}\n{path}\n{bodySha256Hex}
#   X-Signature = HMAC-SHA256(客户端密钥, 待签名串) 十六进制小写；
#   body 哈希 = 请求体原始字节 SHA-256（与 Idempotency-Key 语义解耦）。
#
# 客户端配置（服务端 application.yml）：
#   iam.upstream.clients.demo-client: ${UPSTREAM_DEMO_SECRET:...}      # 客户端密钥
#   iam.upstream.client-interfaces.demo-client: PAY_ORDER              # 允许推送的接口列表
#
# 用法：
#   export UPSTREAM_DEMO_SECRET='与服务端一致的客户端密钥'   # 密钥从环境变量读，不入代码库/日志（红线 9）
#   ./scripts/demo-push.sh config/pay-order/samples/pay-order-normal.json
#   ./scripts/demo-push.sh config/pay-order/samples/pay-order-invalid.json
#   ./scripts/demo-push.sh config/pay-order/samples/pay-order-historical.json
# 可选参数：[clientId]（默认 demo-client）[base-url]（默认 http://localhost:8080）
#
# 幂等：每次执行生成新 Idempotency-Key——重复推送同一样本时业务键（bizNo/transDate）DUPLICATE
# 不重复写目标；同键同报文换新幂等键为业务级重复（202 + DUPLICATE），非请求级重放。
set -euo pipefail

SAMPLE="${1:?用法: demo-push.sh <样本文件.json> [clientId] [base-url]}"
CLIENT_ID="${2:-demo-client}"
BASE_URL="${3:-http://localhost:8080}"
# 密钥只从环境变量读取（缺失即报错退出），绝不硬编码或写入日志
SECRET="${UPSTREAM_DEMO_SECRET:?须设置 UPSTREAM_DEMO_SECRET 环境变量（客户端密钥）}"

RECORDS_PATH="/api/v1/ingestion/PAY_ORDER/records"

BODY="$(cat "$SAMPLE")"
# 请求体原始字节 SHA-256（macOS 用 shasum，GNU 用 sha256sum）
BODY_HASH="$(printf '%s' "$BODY" | (sha256sum 2>/dev/null || shasum -a 256) | awk '{print $1}')"

TS="$(date +%s)"
NONCE="$(uuidgen 2>/dev/null || python3 -c 'import uuid; print(uuid.uuid4())')"
IDEM_KEY="demo-$(date +%s)-$$-$RANDOM"

# 待签名串（换行分隔六字段，与 HmacSignatureService.sign 同构）
SIGNING_STRING="$(printf '%s\n%s\n%s\n%s\n%s\n%s' "$CLIENT_ID" "$TS" "$NONCE" "POST" "$RECORDS_PATH" "$BODY_HASH")"
SIGNATURE="$(printf '%s' "$SIGNING_STRING" | openssl dgst -sha256 -hmac "$SECRET" -hex | sed 's/^.*= //')"

echo ">>> 推送样本: $SAMPLE (Idempotency-Key: $IDEM_KEY)"
curl -sS -X POST "${BASE_URL}${RECORDS_PATH}" \
  -H 'Content-Type: application/json' \
  -H "X-Client-Id: ${CLIENT_ID}" \
  -H "X-Timestamp: ${TS}" \
  -H "X-Nonce: ${NONCE}" \
  -H "X-Signature: ${SIGNATURE}" \
  -H "Idempotency-Key: ${IDEM_KEY}" \
  --data-binary "$BODY" \
  -w '\n>>> HTTP %{http_code}\n'
