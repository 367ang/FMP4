# PAY_ORDER 演示配置包（P3-11 / issue #15）

可重复导入的 PAY_ORDER P3 演示配置：接口模板（P3-07 模板格式）+ 数据规则 + 样本报文。
导入即可完成 HTTPS 到目标层全链路演示（导入自动发布，无需手工补发布）。

## 文件清单

| 文件 | 内容 |
| --- | --- |
| [interface.json](interface.json) | 接口配置模板（P3-07 模板导出格式 `{"templateVersion":1,"interface":{...},"contentHash"}`） |
| [data-rule.json](data-rule.json) | 数据规则配置（`{"configVersion":1,"rule":{...},"contentHash"}`） |
| [samples/pay-order-normal.json](samples/pay-order-normal.json) | 正常样本（正常金额/日期，2 行） |
| [samples/pay-order-invalid.json](samples/pay-order-invalid.json) | 异常样本（金额非法/缺必输/日期非法，3 行全无效） |
| [samples/pay-order-historical.json](samples/pay-order-historical.json) | 历史日期样本（transDate=2026-01-15，归期验证） |

## 配置版本对应关系

| 配置对象 | 编码 | 版本载体 | contentHash |
| --- | --- | --- | --- |
| 接口 | `PAY_ORDER` | `interface_version` v1（DRAFT→FROZEN 发布）+ `rule_release`（config_type=`interface_def`） | 对**归一后** interface 内容（`buildContent` 同一构建器）CanonicalJson 规范序列化 SHA-256 |
| 数据规则 | `PAY_ORDER_DEFAULT` | `rule_release`（config_type=`data_rule`）v1 | 对 `rule` 节点整体 CanonicalJson 规范序列化 SHA-256 |

contentHash 均可复算校验：导入端点复算不一致即 422 拒绝（篡改防护）；接口模板哈希对
导入内容按发布同一归一规则（布尔缺省 false、非唯一键序号置空）复算，数据规则哈希对
rule 节点 JSON（含 null 键）直接复算。

字段与目标列对应（数据规则 `PAY_ORDER_DEFAULT`，全 SOURCE_FIELD/CONSTANT 直传）：

| 目标字段（v_tgt_pay_order） | 取值 |
| --- | --- |
| `biz_no` | SOURCE_FIELD `bizNo` |
| `trans_date` | SOURCE_FIELD `transDate` |
| `accounting_date` | CONSTANT `2026-01-31`（归期按规则显式固定，不以推送当日替代） |
| `amount` | SOURCE_FIELD `amount`（NUMERIC(28,2)，symbol `+1`） |
| `direction` | CONSTANT `PAY` |
| `currency` | SOURCE_FIELD `currency` |

> 取值口径：数据规则约束「来源字段同规则内唯一」（06 既有校验），`transDate` 已由
> `trans_date` 行使用，故 `accounting_date` 以常量显式固定归期。

## 导入步骤

1. 启动服务（默认会话认证，先经登录获取会话 Cookie）。
2. 调导入端点（幂等，可重复执行）：

```bash
curl -X POST http://localhost:8080/api/v1/ingestion/config-packages/import \
  -H 'Content-Type: application/json' \
  -b cookies.txt \
  --data-binary @config/pay-order/interface.json.copy
```

完整请求体 = `{"interfaceTemplate": interface.json, "dataRule": data-rule.json}` 两文件内容
的合并包装。可重复导入：第二次全部返回 `SKIPPED`（编码已存在不覆盖，含已发布版本），
响应摘要形如：

```json
{"objects":[
  {"objectType":"interface_def","code":"PAY_ORDER","status":"IMPORTED","message":"已导入并发布 v1（contentHash 校验通过）：PAY_ORDER"},
  {"objectType":"data_rule","code":"PAY_ORDER_DEFAULT","status":"IMPORTED","message":"已导入并发布 v1（releaseId=...）：PAY_ORDER_DEFAULT"}
]}
```

## 样本推送步骤（HTTPS 全链路）

使用 [scripts/demo-push.sh](../../scripts/demo-push.sh)（HMAC 签名 + Idempotency-Key，可重复执行）：

```bash
export UPSTREAM_DEMO_SECRET='demo-client 密钥'      # 与服务端 iam.upstream.clients.demo-client 一致；不入日志
./scripts/demo-push.sh config/pay-order/samples/pay-order-normal.json
./scripts/demo-push.sh config/pay-order/samples/pay-order-invalid.json      # 422 + 完整错误定位
./scripts/demo-push.sh config/pay-order/samples/pay-order-historical.json   # 归期 2026-01-15
```

推送后验证（SQL）：`ingest_request`（请求状态）→ `interface_header`/`interface_line`
（行状态 + error_details 错误定位）→ `target_record`/`tgt_pay_order`（目标事实）：

- 正常样本：行 VALIDATED→SYNCED，目标 `biz_no=PAY-DEMO-0001`、`trans_date=2026-11-01`、
  归期 `accounting_date=2026-01-31`（规则常量）；
- 异常样本：请求 REJECTED 留痕，每行 error_details 定位到 `records[i].<字段>`；
- 历史样本：交易日期 `2026-01-15` 保留（`trans_date`，不被推送当日覆盖）、
  归期 `accounting_date=2026-01-31`（按规则常量，不以服务器日期替代）。

重复推送同一正常样本（新幂等键）→ 业务键 DUPLICATE 不重复写目标（防覆盖语义沿用 08）；
失败行进入 `SYNC_FAILED` 后由定时任务（`scheduled_job` INGESTION_SYNC，cron 每 5 分钟）
自动重跑，重跑沿用首次同步固定的规则版本（`ingest_request.sync_release_ids`，红线 4）。
