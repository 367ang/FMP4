# PAY_ORDER 演示配置包（P3-11 / issue #15）

可重复导入的 PAY_ORDER P3 演示配置：接口模板（P3-07 模板格式）+ 数据规则 + 样本报文。
导入即可完成 HTTPS 到目标层全链路演示（导入自动发布，无需手工补发布）。

> **P4 取消链路（已落地，`docs/plan/p4-accounting-loop/issues/04-cancel-chain.md`）**：
> - 取消接口 **`PAY_ORDER_CANCEL`**（取消单号 `cancelBizNo` 业务唯一键），取消数据入独立目标表
>   **`tgt_pay_order_cancel`**（B 表：`cancel_biz_no` / `order_no` / `cancel_date`，不带金额——
>   一期仅全额复制红冲，部分冲销不做不埋点；V28 迁移 + `v_tgt_pay_order_cancel` 逻辑视图）。
>   **A 表零触碰**（A/B 互不更新），防覆盖红线沿用 P3 语义，零新增同步能力（同步链按目标类型
>   分派，`TargetSpecs` 注册单源）。
> - 取消数据规则 **`PAY_ORDER_CANCEL_DEFAULT`**：`cancel_biz_no`/`order_no`/`cancel_date`
>   三字段直传 B 表；归期 `accounting_date` 不经规则配置、由执行层固定取 `cancel_date`
>   （取消账务落取消发生期间，红线 8 无 `now()`、不读推送当日）；`target_record.biz_no`
>   固定承载取消单号。受 P3「SOURCE_FIELD 来源字段同规则内唯一」约束（V18 唯一索引），
>   归期与 `cancel_date` 不重复映射同一来源字段。
> - 会计侧事件配置（包 05 落地）：**E成交**（正向：分类 + 分录规则）与 **E取消**（冲销事件三属性：
>   基于原单冲销 / 正向事件引用=E成交 / 关联键 `B.order_no = A.biz_no`）。
> - 冲销链路（见《[逆向账务设计方案](../../docs/design/逆向账务设计方案.md)》）：
>   E取消 执行批按关联键定位原凭证复制取反，会计日期 = `cancel_date`（取消账务落取消发生期间）；
>   A/B 状态同事务联动（`REV_GENERATED` / `GENERATED`）；重复取消由「同一原凭证仅一张有效红冲」先到先得防重（包 06/10 落地）。
> - 取消样本：跨月取消、取消先于正向到达、同一原单重复取消（供包 06/13 测试）。


## 文件清单

| 文件 | 内容 |
| --- | --- |
| [interface.json](interface.json) | 接口配置模板（P3-07 模板导出格式 `{"templateVersion":1,"interface":{...},"contentHash"}`） |
| [data-rule.json](data-rule.json) | 数据规则配置（`{"configVersion":1,"rule":{...},"contentHash"}`） |
| [interface-cancel.json](interface-cancel.json) | 取消接口配置模板（P3-07 模板格式，`PAY_ORDER_CANCEL`） |
| [data-rule-cancel.json](data-rule-cancel.json) | 取消数据规则配置（`PAY_ORDER_CANCEL_DEFAULT`） |
| [accounting-config.json](accounting-config.json) | **P4 会计侧配置包**（`{"configVersion":1,"voucherTemplate":{...},"eventSource":{...},"reverseEventSource":{...},"positiveEvent":{...},"reverseEvent":{...},"contentHash"}`）：凭证表 `VT_PAY_P4` + 事件来源 `ES-PAY-ORDER-P4`（A 表 `v_tgt_pay_order`）+ 冲销事件来源 `ES-PAY-ORDER-CANCEL-P4`（B 表 `v_tgt_pay_order_cancel`）+ **E成交** `EV-PAY-ORDER-P4`（子事件/分类 `CLS-PAY-P4`/一借一贷分录规则/事件级冻结）+ **E取消** `EV-PAY-ORDER-CANCEL-P4`（冲销事件三属性/冻结） |
| [golden-expectations.json](golden-expectations.json) | **黄金期望凭证集**（`{"expectationVersion":1,"cases":[...],"contentHash"}`）：ATS-1 正常 1,000 借贷 / ATS-2 金额缺失失败 / ATS-3 跨月取消 V' 落取消月 / 错误回滚后重生成——供包 06 执行链与包 13 ATS 自动化消费 |
| [samples/pay-order-normal.json](samples/pay-order-normal.json) | 正常样本（正常金额/日期，2 行） |
| [samples/pay-order-invalid.json](samples/pay-order-invalid.json) | 异常样本（金额非法/缺必输/日期非法，3 行全无效） |
| [samples/pay-order-historical.json](samples/pay-order-historical.json) | 历史日期样本（transDate=2026-01-15，归期验证） |
| [samples/pay-order-cancel-cross-month.json](samples/pay-order-cancel-cross-month.json) | 跨月取消样本（对 11 月正单 `PAY-DEMO-0001` 于 12 月取消，归期=cancel_date） |
| [samples/pay-order-cancel-before-forward.json](samples/pay-order-cancel-before-forward.json) | 取消先于正向样本（原单尚未推送，B 表独立写入） |
| [samples/pay-order-cancel-duplicate.json](samples/pay-order-cancel-duplicate.json) | 同一原单重复取消样本（两笔取消单同 `orderNo`，会计域先到先得防重） |

## 导入（P4 会计侧配置包）

```bash
POST /api/v1/accounting-config-packages/import   # body = accounting-config.json 全文
```

- **contentHash 校验**：除 `contentHash` 外整包内容按 CanonicalJson 规范序列化（Map 键升序单源）
  复算 SHA-256，不一致按篡改拒绝（422，复算值入 `details.errors`）。
- **凭证表编码**：`VT_PAY_P4` 对齐凭证表编码平台约定（`^[A-Z][A-Z0-9_]{0,63}$`，产品端点可创建同款配置）；
  凭证表生效期取包内 `effectiveFrom`（`2026-01-01`），导入不含 `now()`（红线 8 确定性）。
- **导入可重复**：以正向事件编码（`EV-PAY-ORDER-P4`）为整包幂等锚点——已导入时全部对象
  `SKIPPED` 不覆盖（含已冻结版本）；未导入时整包一个事务创建，任一步骤失败整体回滚。
- **导入即冻结**：凭证表 → 事件来源×2（正向 A 表 / 冲销 B 表，ADR-0006 双表双事件）→ 正向事件
  （子事件/分类/分录取值）→ 事件级冻结（必输覆盖/分类/分录全链校验）→ 冲销事件（三属性校验：
  正向引用已冻结；classes 须空）→ 冻结冲销事件。
- **一期演示包不支持场景筛选组**（`filterGroupCode` 须空）：`CLS-PAY-P4` 无条件命中唯一分类，
  场景扩展经会计分类多行承载（零命中/多命中执行时记失败）。
- **配置与代码版本对应**：本包对应 P4-01～P4-03BE 交付的配置能力（事件来源两模式/会计事件/
  分类/分录取值/事件级冻结快照，分支 `p4/rule`，迁移 V23～V27；冲销 B 表视图 V28 归包 04）；
  `configVersion=1` 随结构变更递增。
- **黄金期望凭证集哈希口径**：[golden-expectations.json](golden-expectations.json) 的 `contentHash`
  与整包同口径（除 `contentHash` 外 CanonicalJson 序列化 SHA-256）；该文件为交付物不导入，
  供包 06 执行链与包 13 ATS 自动化消费（`purpose` 字段标注仅演示/验收用途）。

## 配置版本对应关系

| 配置对象 | 编码 | 版本载体 | contentHash |
| --- | --- | --- | --- |
| 接口 | `PAY_ORDER` | `interface_version` v1（DRAFT→FROZEN 发布）+ `rule_release`（config_type=`interface_def`） | 对**归一后** interface 内容（`buildContent` 同一构建器）CanonicalJson 规范序列化 SHA-256 |
| 数据规则 | `PAY_ORDER_DEFAULT` | `rule_release`（config_type=`data_rule`）v1 | 对 `rule` 节点整体 CanonicalJson 规范序列化 SHA-256 |
| 接口（取消） | `PAY_ORDER_CANCEL` | `interface_version` v1 + `rule_release`（config_type=`interface_def`） | 对归一后 interface 内容同上复算 |
| 数据规则（取消） | `PAY_ORDER_CANCEL_DEFAULT` | `rule_release`（config_type=`data_rule`）v1 | 对 `rule` 节点整体 CanonicalJson 规范序列化 SHA-256 |
| 事件来源（正向 A 表） | `ES-PAY-ORDER-P4` | `rule_release`（config_type=`event_source`） | 对 content_json（身份+模式语义）CanonicalJson 规范序列化 SHA-256 |
| 事件来源（冲销 B 表） | `ES-PAY-ORDER-CANCEL-P4` | `rule_release`（config_type=`event_source`） | 同上 |
| 会计事件（E成交） | `EV-PAY-ORDER-P4` | `rule_release`（config_type=`accounting_event`） | 对 content_json（分类/规则/取值行内联）CanonicalJson 规范序列化 SHA-256；凭证表结构内联 dependency_json |
| 会计事件（E取消） | `EV-PAY-ORDER-CANCEL-P4` | `rule_release`（config_type=`accounting_event`） | 对 content_json（子事件+冲销三属性内联）CanonicalJson 规范序列化 SHA-256 |
| 会计侧配置包整包 | [accounting-config.json](accounting-config.json) | 导入幂等锚点=正向事件编码 `EV-PAY-ORDER-P4`（无独立版本行，对象版本由 rule_release 承载） | 对整包（除 `contentHash` 外）CanonicalJson 规范序列化 SHA-256，导入端点复算不一致 422 |
| 黄金期望凭证集 | [golden-expectations.json](golden-expectations.json) | 交付物文件（不导入，供包 06/13 消费） | 同整包口径复算 |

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

取消数据规则（`PAY_ORDER_CANCEL_DEFAULT`，目标 `tgt_pay_order_cancel`，全 SOURCE_FIELD 直传）：

| 目标字段（v_tgt_pay_order_cancel） | 取值 |
| --- | --- |
| `cancel_biz_no` | SOURCE_FIELD `cancelBizNo` |
| `order_no` | SOURCE_FIELD `orderNo` |
| `cancel_date` | SOURCE_FIELD `cancelDate` |

> 归期口径：`accounting_date`（target_record 控制字段）不在取消规则可写面内——受 P3
> 「SOURCE_FIELD 来源字段同规则内唯一」约束（V18 部分唯一索引），`cancelDate` 已由
> `cancel_date` 行占用；取消归期由执行层固定取 `cancel_date`（取消账务落取消发生期间），
> `target_record.biz_no` 固定承载取消单号（同值冗余承载，语义见 TargetSyncLineExecutor）。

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
的合并包装（取消包同构：`interface-cancel.json` + `data-rule-cancel.json`）。可重复导入：第二次全部返回 `SKIPPED`（编码已存在不覆盖，含已发布版本），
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

取消样本（`PAY_ORDER_CANCEL` 接口，需先导入取消配置包）：脚本 RECORDS_PATH 当前硬编码
`PAY_ORDER` 路径（P3 演示工具，未随 P4-04 参数化），手工推送时按样本内 `interfaceCode`
改用路径 `/api/v1/ingestion/PAY_ORDER_CANCEL/records`（其余签名参数不变，且上游客户端
须已在 `iam.upstream.client-interfaces` 白名单内登记该接口）。

取消链路验证（SQL）：`target_record`（`target_type='PAY_ORDER_CANCEL'`、`biz_no`=取消单号、
`accounting_date`=`cancel_date`）→ `tgt_pay_order_cancel`（三字段）；A 表
`target_record`（`target_type='PAY_ORDER'`）与 `tgt_pay_order` 不因取消报文发生任何变更。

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
