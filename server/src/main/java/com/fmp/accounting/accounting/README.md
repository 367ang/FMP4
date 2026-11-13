# accounting — 会计执行

| 项 | 内容 |
| --- | --- |
| 职责 | 事件选数、规则匹配、必输/类型/科目/借贷平衡校验、执行批次与目标记录状态机 |
| 不承担 | ERP 入账（远期 outbox）；凭证与投影落库归 posting |
| 表所有权 | `batch_job` · `batch_item` · `accounting_attempt` |
| 建设阶段 | P4（W11，P4-03；并发/性能验证 W14） |

## 分层

`api/` `POST /api/v1/accounting-batches` 及回滚命令端点 · `service/` 执行批编排（认领、逐条短事务、失败隔离、批次统计）· `domain/` 批次状态机（`RUNNING`/`SUCCEEDED`/`PARTIAL_FAILED`/`FAILED`/`INTERRUPTED`）、规则匹配语义 · `infra/` 对应 Mapper。

## 关键约束

- worker 按 `NEW + row_version` CAS 抢占；单记录短事务，失败仅置 `GENERATED_ERROR` + 完整 `remark`，不写有效凭证及投影，不阻塞其他记录。
- 执行批启动固定 `release_id`；重试沿用原版本；修正规则后必须新建执行批。
- 默认每批 5,000 条，keyset 选数、规则批量预加载。
