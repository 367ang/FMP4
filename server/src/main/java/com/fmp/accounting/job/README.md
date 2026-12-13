# job — 计划任务与批处理

| 项 | 内容 |
| --- | --- |
| 职责 | Cron 计划、通用批处理执行层（`batch_job`/`batch_item` 的认领、租约、并发、重试、超时中断、统计）、运行日志 |
| 不承担 | 具体会计算法（只编排应用服务）；不解释业务字段 |
| 表所有权 | `scheduled_job` · `job_run` · `job_permit` · `batch_job` · `batch_item` |
| 建设阶段 | P1（W3，框架 P1-07）；P3-W5 接口任务（P3-11，issue #15：worker/scheduler/BatchRuntime/BatchHandler SPI 落地）；P3-W5-12 M3 收口（issue #16：超时中断重跑语义纳入接入异常覆盖矩阵，IT 补缺与归档见 `docs/plan/p3-data-engine/M3-验收报告.md`）；P5（工单 09：任务中心 API——计划任务 CRUD/启停/立即执行、运行日志列表、批次列表与详情统计、重跑放宽到 FAILED；工单 09b：批次逐条明细分页端点与列表错误信息摘要，202 契约修正） |

## 分层

`api/` `/api/v1/scheduled-jobs`（列表（期间必填：dateFrom/dateTo 缺失 400 `JOB_QUERY_PERIOD_REQUIRED`，按 updated_at 过滤、跨度 ≤31 天；排序（ADR-0010）sortField 白名单 jobCode/jobType/enabled/updatedAt + sortOrder，非法 400 `JOB_SORT_FIELD_INVALID`/`JOB_SORT_ORDER_INVALID`，全空 = id 倒序）/详情/创建/更新（携带 rowVersion，冲突 409）/启停（CAS）/run-now 返回 `202 + batchId`；Cron 非法 400、job_code 重复 409、jobType 未注册 400，工单 09） · `/api/v1/batch-jobs`（创建（jobType 校验，返回 202）/列表（jobType/status/日期筛选（期间必填）+ 排序白名单 jobType/status/createdAt（ADR-0010，非法 400 `JOB_SORT_FIELD_INVALID`/`JOB_SORT_ORDER_INVALID`，全空 = id 倒序）+ item 四态统计 SQL 聚合 + 错误信息摘要，工单 09b）/详情（统计、最近运行、错误信息、params 与时间）/`{id}/items` 逐条明细分页（可选 status 过滤，排序 updated_at 倒序、再按 id，不读全量明细，不存在 404，工单 09b）/重跑（返回 202，工单 09b 契约修正）） · `/api/v1/job-runs`（运行日志列表，期间必填（缺失 400 `JOB_QUERY_PERIOD_REQUIRED`）、≤31 天、分页；排序白名单 batchId/status/createdAt（ADR-0010，非法 400 `JOB_SORT_FIELD_INVALID`/`JOB_SORT_ORDER_INVALID`，全空 = id 倒序），工单 09） · `service/` 通用批处理运行时：`BatchJobService`（认领/租约/并发许可/重试，P1 已有）、`BatchWorker`（运行循环，P3-11）、`JobScheduler`（cron 到期创建批次，P3-11；`createBatchFor` 供 run-now 复用）、`BatchRuntime`（launch/status/rerun 门面，P3-11）、`BatchItemService`（明细幂等声明与终态 + 逐条明细分页，工单 09b）、`BatchHandlerRegistry`（已注册 jobType 登记，worker 认领与入口校验共用）、`ScheduledJobService`/`BatchJobQueryService`/`JobRunQueryService`（任务中心查询用例，工单 09；查询口径收敛于 `JobQuerySupport`——期间必填、≤31 天、分页钳制） · `domain/` 任务类型、批次状态机、互斥与并发许可模型 · `infra/` 对应 Mapper。

- **参数入口校验（工单 11）**：`BatchHandler` 新增 default `validateParams(params)`，
  计划任务创建/更新与 `POST /api/v1/batch-jobs` 在建批前经 `BatchHandlerRegistry` 按 jobType
  调用，非法参数配置时即 400（如账务生成批的相对窗口 `dateWindow` 校验，ADR-0009）；
  其它 handler 保持默认空实现。

## P3-11 运行时结构（issue #15）

- **调度器 `JobScheduler`**：固定间隔扫描 `scheduled_job` 中 enabled 且 `next_run_at` 到期的行，
  按 cron 推进并 CAS（`UPDATE ... WHERE next_run_at = 旧值`，null 用 IS NOT DISTINCT FROM）防并发双触发，
  只创建 `batch_job` 不执行业务（§8.1）。种子 INGESTION_SYNC（V21）每 5 分钟一次。
- **运行循环 `BatchWorker`**：固定间隔认领一个 PENDING 批次（claim 失败静默返回）→ 按 `job_type`
  从 Spring 容器找 `shared` 的 `BatchHandler`（无 handler 置 FAILED 留痕）→ prepare → selectItemKeys →
  逐 item 经 `BatchItemService.declareIfAbsent` 幂等落库（item_key 同批次唯一，重跑不重复执行）→
  processItem → item 置终态 → 批次终态（锁丢失 INTERRUPTED / 有失败项 FAILED / 其余 SUCCEEDED）。
  **独立心跳任务**对本实例注册表中全部批次续租（`ConcurrentHashMap` 注册表），锁丢失即停止处理；
  **独立超时守护**周期调用 `interruptExpired` 中断租约过期批次（可 rerun）。
- **门面 `BatchRuntime`**：`launch`（薄封装 createBatch）/`status`（批次终态 + item 四态统计（SQL 聚合）+ 最近
  job_run 运行日志）/`rerun`（INTERRUPTED 与 FAILED 可重置，重跑依赖 item 幂等）。
- **SPI `shared/batch/BatchHandler`**：业务模块实现（jobType/prepare/selectItemKeys/processItem），
  `job` 只编排不解释业务字段；batch_item.result_message 承载单项处理摘要（运行日志验收口径）。
- **运行开关**（生产默认开，application.yml `fmp.job.*` 环境变量化；IT 基线在 pom failsafe
  systemPropertyVariables 统一关闭，需要真运行循环的 IT 用 `@SpringBootTest(properties=...)` 显式开启）。
  调度线程池需 ≥ 2（worker tick 与心跳并行，`spring.task.scheduling.pool.size=4`）。

## 关键约束

- `batch_job` 是批次状态与统计的**唯一来源**；`batch_item` 是批次内逐条执行状态与幂等依据。
- 业务模块通过 `shared` 批处理 SPI 注册 handler，并提供各自的业务扩展表（如 `accounting_batch`）；`job` 只按 `job_type` 调度 handler，不解释业务字段。
- 调度器只创建 `batch_job`，不直接执行业务。
- 同类型任务数据库互斥（advisory lock 或等价唯一约束）；不同类型全局并发上限 3，由数据库运行许可控制而非单实例内存。
- 批次 `lock_until` + 心跳；超时协作取消 + `statement_timeout`，标记 `INTERRUPTED` 允许重跑，重跑依赖幂等。
- 重跑允许 `INTERRUPTED` 与 `FAILED`（工单 09）：FAILED 批次的失败明细已终态，必须与批次重置
  同事务经 `BatchItemService.resetFailedToPending` 回置 PENDING，否则重跑不会补做；
  各 handler 的 `selectItemKeys` 只返回仍需处理的键，`processItem` 可重复执行。
- 统计口径：批次列表/详情的 item 四态统计走 `batch_item` 按 `batch_id, status` 分组的 SQL 聚合，不读全量明细。
- 同类型计划重复触发只返回已有运行实例，不叠加执行。
