# job — 计划任务与批处理

| 项 | 内容 |
| --- | --- |
| 职责 | Cron 计划、批次认领、租约与心跳、并发限制、超时中断与重试、运行日志 |
| 不承担 | 具体会计算法（只编排应用服务） |
| 表所有权 | `scheduled_job` · `job_run` · `job_permit` · `batch_job` · `batch_item` |
| 建设阶段 | P1（W3，框架 P1-07）；P3 接口任务（W9，P3-08） |

## 分层

`api/` `/api/v1/scheduled-jobs`、`/api/v1/job-runs`、`POST /job-runs/{id}/retry` · `service/` 调度、认领（`FOR UPDATE SKIP LOCKED`）、租约回收 · `domain/` 任务类型、互斥与并发许可模型 · `infra/` 对应 Mapper。

## 关键约束

- 调度器只创建 `batch_job`，不直接执行业务。
- 同类型任务数据库互斥（advisory lock 或等价唯一约束）；不同类型全局并发上限 3，由数据库运行许可控制而非单实例内存。
- 批次 `lock_until` + 心跳；超时协作取消 + `statement_timeout`，标记 `INTERRUPTED` 允许重跑，重跑依赖幂等。
- 同类型计划重复触发只返回已有运行实例，不叠加执行。
