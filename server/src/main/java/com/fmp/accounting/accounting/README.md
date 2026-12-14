# accounting — 会计执行

| 项 | 内容 |
| --- | --- |
| 职责 | 事件选数、规则匹配、必输/类型/科目/借贷平衡校验、执行批业务定义与逐条处理、目标记录状态机 |
| 不承担 | ERP 入账（远期 outbox）；凭证与投影落库归 posting；批次认领、租约、并发、重试与统计归 job |
| 表所有权 | `accounting_batch` · `accounting_attempt` |
| 建设阶段 | P4（W11，P4-03；并发/性能验证 W14） |

`accounting_batch` 与 `batch_job` 1:1（`PK = batch_id`），只存 `release_id`、会计事件、会计日期范围、`request_id` 等业务定义，**不存批次状态与计数**；`accounting_attempt` 存逐条处理历史。

## 分层

`api/` `POST /api/v1/accounting-batches` 与批次查询 · `service/` 经 `shared` 的 `BatchRuntime` 创建批次、实现 `shared` 的 `BatchHandler` 逐条处理、单记录短事务 · `domain/` 规则匹配与业务状态 · `infra/` 对应 Mapper。

## 列表排序契约（ADR-0010）

`GET /api/v1/accounting-events/{eventId}/records`（事件账务列表）支持 `sortField`（enum 白名单
accountingDate/bizNo/status/batchId，非法 400 `ACC_SORT_FIELD_INVALID` / `ACC_SORT_ORDER_INVALID`）+
`sortOrder`（asc|desc）；只传 sortField 默认升序，全空 = 默认会计日期倒序（id 稳定次序键）。
校验经 `shared/api/ListSortSupport`（B3a 泛化），mapper `<choose>` 映射固定列名（红线 9）；
导出保持固定 keyset 序，不随排序参数变化。

## 关键约束

- 批次认领、租约、并发、重试与统计由 `job` 的 `batch_job` 统一承载；本模块**不直接读写** `batch_job` / `batch_item`。
- `release_id` 固定在 `accounting_batch`；重跑沿用原版本；修正规则后必须新建执行批。
- 计划任务相对日期窗口（`dateWindow` TODAY/YESTERDAY，工单 11 / ADR-0009）：prepare 以批次
  创建时刻为基准解析为绝对日期并固定当时最新的冻结版本（事件级 + 来源级快照各取最新），在
  worker 首次认领时连同窗口留痕写入 `accounting_batch` 固化；运行时只读扩展行上的固化值，
  重跑沿用同一行。
- 逐条处理时按 `NEW + row_version` CAS 抢占；单记录短事务，失败仅置 `GENERATED_ERROR` + 完整 `remark`，不写有效凭证及投影，不阻塞其他记录。
- 默认每批 5,000 条，keyset 选数、规则批量预加载。
