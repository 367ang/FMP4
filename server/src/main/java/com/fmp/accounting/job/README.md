# job — 计划任务与批处理

| 项 | 内容 |
| --- | --- |
| 职责 | Cron 计划、通用批处理执行层（`batch_job`/`batch_item` 的认领、租约、并发、重试、超时中断、统计）、运行日志 |
| 不承担 | 具体会计算法（只编排应用服务）；不解释业务字段 |
| 表所有权 | `scheduled_job` · `job_run` · `job_permit` · `batch_job` · `batch_item` |
| 建设阶段 | P1（W3，框架 P1-07）；P3 接口任务（W9，P3-08） |

## 分层

`api/` `/api/v1/scheduled-jobs`、`/api/v1/job-runs`、`POST /job-runs/{id}/retry` · `service/` 调度、通用批处理运行时（认领、租约、并发许可、重试与统计）、租约回收 · `domain/` 任务类型、批次状态机、互斥与并发许可模型 · `infra/` 对应 Mapper。

## 关键约束

- `batch_job` 是批次状态与统计的**唯一来源**；`batch_item` 是批次内逐条执行状态与幂等依据。
- 业务模块通过 `shared` 批处理 SPI 注册 handler，并提供各自的业务扩展表（如 `accounting_batch`）；`job` 只按 `job_type` 调度 handler，不解释业务字段。
- 调度器只创建 `batch_job`，不直接执行业务。
- 同类型任务数据库互斥（advisory lock 或等价唯一约束）；不同类型全局并发上限 3，由数据库运行许可控制而非单实例内存。
- 批次 `lock_until` + 心跳；超时协作取消 + `statement_timeout`，标记 `INTERRUPTED` 允许重跑，重跑依赖幂等。
- 同类型计划重复触发只返回已有运行实例，不叠加执行。
