# ingestion — 数据接入

| 项 | 内容 |
| --- | --- |
| 职责 | 接口定义（头行、唯一键、发布）、上游接入（HTTPS 通用接口 + Kafka 消费通道 K1）、原始报文存储、请求与业务双重防重、接口验证（完整错误明细）、数据规则维护与发布、目标层同步与来源版本控制（行级报文哈希幂等 + 显式更正 + 目标处理历史） |
| 不承担 | 凭证生成 |
| 表所有权 | `interface_def` · `interface_version` · `interface_field_def` · `data_rule` · `data_rule_field` · `ingest_request` · `interface_header` · `interface_line` · `target_record` · `target_record_history` · `tgt_*` · `v_tgt_*`（逻辑视图） |
| 建设阶段 | P3 进行中：P3-03（V14 接入事实与目标层重塑）、P3-05（V15 接口定义 + 页面）、P3-07（V16 interface_version：发布/解冻/停用 CAS + 配置模板导入/导出）、P3-08（上游 HTTPS 接收 + 请求级防重）、P3-05-W3（V17 行级隔离验证）与 P3-06-W3（V18 data_rule/data_rule_field：维护/发布/页面）已交付；P3-07-W3 目标同步批已交付（接收事务提交后同请求线程按已发布数据规则快照执行同步：筛选门控/字段传递/映射/符号/插入，行级事务 + 单行失败隔离）；P3-W4-08（V19）来源版本与防覆盖已交付（行级 payload_hash + 同哈希幂等判定、同步批防覆盖收窄、`POST /interface-lines/{lineId}/correction` 显式更正、`target_record_history` 目标处理历史）；P3-W4-10 Kafka 接收通道统一管线已交付（旧硬编码消费链退役：Kafka Listener 与 HTTPS Controller 共用 `UpstreamRecordService.receive` + `TargetSyncService.syncBatch` 同一管线）；P3-W4-09 导入查看与目标穿透已交付（`GET /batches` 批次分页列表、`/interface-lines` 扩展筛选、`GET /target-records` 目标记录分页与穿透详情——来源行原始报文/哈希链路/数据规则版本与处理历史，纯只读查询；历史补推语义由既有接收链锁定：目标 accounting_date 取报文映射值归期，重复补推受防覆盖约束）；P3-W5-11（V21）接口任务、失败重跑与 PAY_ORDER 演示配置包已交付（`IngestionSyncBatchHandler` 接入 shared 批处理 SPI：jobType=INGESTION_SYNC，item=待同步/失败重试接入批次；`TargetSyncService.syncRetry` 重跑入口——SYNC_FAILED 行重试、SYNCED 行跳过、重跑沿用首次同步固定的规则版本集合 `ingest_request.sync_release_ids`（红线 4）；定时链路 = scheduled_job 种子（cron 每 5 分钟）→ job 调度器创建批次 → worker 按 SPI 调 handler；`POST /api/v1/ingestion/config-packages/import` 配置包导入端点（单事务、幂等 SKIPPED 不覆盖已发布版本、contentHash 篡改拒绝 422、导入自动发布），配置包与 HMAC 推送演示脚本见仓库 `config/pay-order/` 与 `scripts/demo-push.sh`）；P3-W5-12 M3 收口（issue #16）：接入异常与性能证据归档——五类异常 × HTTPS/Kafka 两通道与并发四场景覆盖矩阵、Kafka 通道部分失败/历史日期补缺 IT（`M3WrapupIT`，开关 `M3_WRAPUP_IT_LOCAL`）、接入性能样本 IT（`M3PerformanceIT`，断言只做正确性、吞吐仅记录），验收证据见 `docs/plan/p3-data-engine/M3-验收报告.md` |

## Kafka 接收通道（P3-W4-10 统一管线）

- 消息信封与 HTTPS 请求体同构：`{"sourceSystem":"PAYMENT","interfaceCode":"PAY_ORDER","header":{...},"records":[...]}`（多 `interfaceCode` 信封字段用于路由归属），一期演示环境直接切换、无旧扁平格式兼容。
- 统一调用：`UpstreamRecordListener` 组装 `receive(interfaceCode, KAFKA|topic|partition|offset, 消息原始字节, KafkaLocator)`（topic/partition/offset 落 `ingest_request.kafka_*` 列，HTTPS 通道为空）→ 接收成功后与 HTTPS Controller 同款挂接 `TargetSyncService.syncBatch`；验证/幂等/双重防重/错误明细/固定 release_id/防覆盖语义与 HTTPS 完全一致，payload_hash 两通道同为报文原始字节 SHA-256。
- 幂等键 = Kafka 合成定位键 `KAFKA|topic|partition|offset`（V14 预留格式）：重复投递同 offset 即同键，请求级幂等四态自动拦截；业务唯一键防重经 `source_record_key` 唯一索引与 HTTPS 共用同一键空间。
- ack 决策（at-least-once，数据库事务成功后才确认消费位点）：接收成功（VALIDATED）→ syncBatch 完成后 ack；整批 REJECTED（已留痕）→ ack（毒丸防护）；幂等重放 → ack（syncBatch 按请求状态门控跳过，首次未同步完则续跑）；业务拒绝（非 JSON/缺信封/接口不存在或未发布或停用）→ ack 不重投（无法落痕时仅记 warn 日志）；系统异常（落库失败/同步抛非业务异常）→ 不 ack 抛出，Kafka 重投，唯一键兜底。
- 配置：`fmp.ingestion.kafka.topic`（默认 `fmp.ingestion.pay-order`）/ `fmp.ingestion.kafka.group`；IT 开关 `KAFKA_PIPELINE_IT_LOCAL`（随机测试 topic，真 broker 链路）。

## 分层

`api/` 上游通用接口 `/api/v1/ingestion/{interfaceCode}/records`、批次查询（单批次详情 + 批次/行/目标记录分页列表与目标穿透详情）、配置模板导入导出 · `service/` 验证、防重、数据规则维护与发布、目标同步批（`TargetSyncService` 编排 + `TargetSyncLineExecutor` 行级事务 + `DataRuleSnapshot` 快照还原）、导入数据查询（`IngestionQueryService` 纯只读：批次/行/目标记录分页与穿透关联组装，跨模块读经 rule `ReleaseSnapshotService` 回查快照版本）· `domain/` 接口契约、验证结果、目标状态机（`NEW`/`NO_POSTING`/`GENERATED`/`GENERATED_ERROR`/`REV_GENERATED`…）· `infra/` 对应 Mapper。

## 列表排序契约（ADR-0010）

`GET /api/v1/interfaces`、`GET /api/v1/data-rules`（白名单 code/name/status/rowVersion/updatedAt，
默认编码序）与 `GET /api/v1/ingestion/batches`（白名单 interfaceCode/status/receivedAt，默认接收
时间倒序）、`GET /api/v1/ingestion/target-records`（白名单 accountingDate/bizNo/accountingStatus/
targetType/sourceVersion/updatedAt，默认会计日期倒序）支持 `sortField`/`sortOrder`
（只传 sortField 默认升序，全空 = 默认序）；非法 400
（`ING_SORT_FIELD_INVALID` / `ING_SORT_ORDER_INVALID`）。校验经 `shared/api/ListSortSupport`
（B3a 泛化），mapper `<choose>` 映射固定列名（红线 9）。

## 状态机

### 接口行（`interface_line.status`）

| 迁移 | 触发 | 说明 |
| --- | --- | --- |
| （接收）→ `VALIDATED` | 接收验证通过 | 待同步 |
| （接收）→ `REJECTED` | 行验证失败 | 留痕 + `error_details`，不参与同步 |
| `VALIDATED` → `SYNCED` | 同步批该行完成全部规则处理且至少一次成功写入/更新 | 规则级 DUPLICATE/筛选跳过不阻断 |
| `VALIDATED` → `SYNC_FAILED` | 同步批执行失败 | `error_message` 首错 + `error_details` 完整明细；已成功规则写入保留（重跑幂等归后续票） |
| 保持 `VALIDATED` | 全部规则筛选未命中/全部 DUPLICATE/无 FROZEN 规则 | 无规则写入，待后续执行 |

验证阶段 `DUPLICATE` 行不入库（不参与同步）。

### 接收请求（`ingest_request.status`）

| 迁移 | 触发 |
| --- | --- |
| （接收）→ `VALIDATED` | 存在 ≥1 个通过候选行 |
| （接收）→ `REJECTED` | 全部行 REJECTED / 无行可收 |
| `VALIDATED` → `SYNCED` | 同步批全部参与行 SYNCED（带前置状态条件更新） |
| `VALIDATED` → `SYNC_FAILED` | 同步批存在 SYNC_FAILED 行（`error_message` 承载摘要统计） |
| 保持 `VALIDATED` | 无参与行（全部 DUPLICATE/筛选跳过/无 FROZEN 规则） |

### 目标记录（`target_record.accounting_status`）

| 值 | 写入方 |
| --- | --- |
| `NEW` | 目标同步批首次写入（初始状态） |
| `NO_POSTING` | P4 账务处理域 |
| `GENERATED` / `GENERATED_ERROR` / `REV_GENERATED` | P4 凭证生成 |

同步批更新语义（P3-W4-08 收窄）：同步批内不再自动更新任何已有目标（默认普通重推不得隐式覆盖）——目标同键已存在一律记规则级 DUPLICATE（不新增、不重复更新，无论规则 `update_existing` 与目标状态）。`update_existing` 的语义变为「该规则的记录允许显式更正」（更正端点前置校验），`update_flag` 继续作为更正时的字段范围。

来源版本与防覆盖（P3-W4-08 / V19）：

- `interface_line.payload_hash`：行级报文哈希，库端表达式 `encode(sha256(convert_to(line_payload::jsonb::text,'UTF8')),'hex')` 与 V14 请求级哈希同源（先入 jsonb 规范化再哈希，重推报文键序差异不影响判定）。跨请求同业务键重推按行哈希区分两类语义：同哈希 → 「同哈希重推，返回原处理结果」（不新增或重复更新目标事实，即使规则声明允许更正）；不同哈希 → 「报文不同，普通重推不覆盖，请走显式更正」。`target_record.source_payload_hash` 保持 V14 请求级语义不变（行级哈希经 `source_line_id → interface_line.payload_hash` 关联读取）。
- 显式更正端点 `POST /api/v1/ingestion/interface-lines/{lineId}/correction`（内部会话认证链 2，非 HMAC；body 为新的行字段值，结构与接收 records[] 元素一致）：整个更正用例单事务——按当前最新发布版本验证新值（复用接收 validateAndNormalize 口径，422 一次性完整明细）→ 状态门控（仅 `NEW` 可更正；`GENERATED`/`REV_GENERATED` 禁止覆盖 422、`GENERATED_ERROR` 提示先错误回滚到 NEW——回滚功能归 P4 本票不实现；未来状态默认禁止）→ 按 `target_record_history` 的 INSERT 记录反查首次写入规则、取其最新发布快照重执行规则链（筛选门控未命中 422 拒绝目标不动；快照 `update_existing=false` 409「规则声明为仅插入」；无首写历史 422）→ `target_record` 前置 `accounting_status='NEW'` AND `row_version` CAS 条件更新 `source_version+1`（0 行 409 并发冲突）→ `tgt_pay_order` 按 `update_flag=true` 字段更新 → 追加 `target_record_history`（operation=CORRECTION、input_line_hash=新值哈希、rule_release_id=本次执行快照）。
- `target_record_history`（append-only）：每次实际写入目标一行，保存操作后的 `source_version`、本次输入行哈希与执行使用的 `rule_release_id`/`data_rule_id`/操作人——历史职责由本表承接；`target_record.remark` 维持「当前错误摘要」语义不变。

## 关键约束

- 未发布接口拒绝接收；同一业务键同报文哈希重推返回原结果（P3-W4-08 行级哈希判定），不同报文仅 `NEW` 时显式更正递增 `source_version`；`GENERATED`/`REV_GENERATED` 不可覆盖，`GENERATED_ERROR` 提示先错误回滚。
- 验证一次性返回并保存全部不符合项（类型、必输、长度、精度、枚举、唯一键），错误定位到记录和字段（recordIndex/fieldPath/rule/message）；行级隔离：无效行落库 REJECTED 留痕、有效行 VALIDATED 待同步不回滚整批，请求内重复（DUPLICATE_IN_REQUEST）与跨请求已存在（DUPLICATE_KEY_EXISTS）不入库、摘要入请求 error_message。
- 目标同步批（P3-07）：接收事务提交后同请求线程执行（无异步 worker，批次调度归后续票）；同步批启动时固定版本——按接口查全部 FROZEN 数据规则、每条取 `rule_release`（config_type='data_rule'）最新发布快照为唯一执行材料，运行时不回查字段行/映射/筛选组草稿表（账务红线第 4 条）；筛选复用 rule 模块 `FilterEvaluator`、映射复用 `MappingExecutor`（不在 ingestion 另写解释器）；金额全程 BigDecimal（NUMERIC(28,2)）、禁浮点与规则内 now()/随机；`target_record` 与 `tgt_pay_order` 同一本地事务写入，`source_line_id`/`source_record_key`/`source_payload_hash` 可追溯，`batch_id` 保持 NULL（P4 执行批概念）；数据库唯一索引兜底重复推送不产生重复目标事实；同步批内不自动更新已有目标（P3-W4-08 防覆盖收窄，显式更正与同步共用 `TargetFieldEvaluator` 字段计算）。
- 历史补推按 `accounting_date` 归期；原始报文保留 12 个月（清理动作归 audit 模块留痕）。
