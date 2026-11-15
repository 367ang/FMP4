# 04: 上游 HTTPS 接入 + 请求级防重

**What to build:** 用正式接入事实替换 P1 Stub：上游通过 `POST /api/v1/ingestion/{interfaceCode}/records` 推送记录，获得 `202 + batchId`；请求级幂等与防重放生效。

**Blocked by:** 02 接口发布 + 配置模板导入/导出；03 接入事实与目标层一次性重塑

**Status:** ready-for-agent

- [ ] 复用 P1 `UpstreamHmacAuthFilter`/`HmacSignatureService`，验证 HMAC-SHA256、时间戳、nonce、body hash、防重放与最小接口权限，不重造认证过滤器
- [ ] 接收 `sourceSystem`、头信息与 `records`，按当前发布版本写入 `ingest_request`/`interface_header`/`interface_line`；未发布或已停用接口拒收
- [ ] 请求幂等键为 `source_system + interface_code + Idempotency-Key`：同键同报文返回首次结果，同键不同报文返回 409，数据库唯一约束兜底
- [ ] 原始报文以 JSONB 保存，金额只按十进制字符串解析；成功接收返回 `202 + batchId`，同步校验失败不创建半批次
- [ ] 批次查询可返回接收状态；错误体统一 `code/message/details/traceId`，敏感签名与密钥不得入日志
- [ ] 测试覆盖正常接收、未发布拒收、同键同/异报文、并发同键、签名/时间戳/nonce/body hash 与越权接口
