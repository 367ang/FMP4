# 09: 任务中心 API

**What to build:** 任务中心的后端：计划任务 CRUD（Cron、任务类型、参数、启停）与立即执行；运行日志列表；批次列表（状态、统计、时间）；批次详情补齐统计、运行记录与错误信息；重跑放宽到 `INTERRUPTED`/`FAILED`；`jobType` 校验；404/409 返回统一错误体。计划任务本身不持有规则版本（ADR-0009）。

**Blocked by:** None (can start immediately)

**Status:** done（2026-11-29，合并 `d56cd3d`）

- [x] `/api/v1/scheduled-jobs` CRUD + `enabled`（CAS）+ `run-now`（创建批次并返回 `202 + batchId`）；Cron 表达式校验；更新携带 `version`，冲突 `409`
- [x] `GET /api/v1/job-runs` 列表（默认当月、≤31 天、服务端分页）
- [x] `GET /api/v1/batch-jobs` 列表：状态/统计改为 SQL 聚合（不读全量明细）；`GET /{id}` 补齐 item 统计、最近运行、错误信息、params 与时间
- [x] `POST /{id}/rerun` 允许 `INTERRUPTED`、`FAILED`（各 handler 的 `selectItemKeys` 只返回仍需处理的键）；`POST /api/v1/batch-jobs` 校验 `jobType` 已注册；404/409 返回统一错误体
- [x] IT（S1+S2）：创建计划 → 立即执行 → 运行日志 → 列表统计；`FAILED` 批次重跑只处理仍需处理项；非法 `jobType` 400；不可重跑 409 统一错误体
- [x] OpenAPI 先行；概要设计 §10.3 任务端点清单更新（删除 `job-runs/{id}/retry`，补列表端点）

**交付记录**：端点清单——`/api/v1/scheduled-jobs`（GET 列表按 `updated_at` 默认当月 / GET·POST / PUT `/{id}` / PUT `/{id}/enabled` / POST `/{id}/run-now`）、`GET /api/v1/job-runs`、`GET /api/v1/batch-jobs` 列表与详情；错误码 `JOB_CRON_INVALID`/`JOB_TYPE_NOT_REGISTERED`/`JOB_PARAMS_INVALID`（400）、`JOB_JOB_CODE_DUPLICATED`/`JOB_VERSION_CONFLICT`/`JOB_BATCH_NOT_RERUNNABLE`（409）、`JOB_SCHEDULED_JOB_NOT_FOUND`/`JOB_BATCH_NOT_FOUND`（404）、`JOB_QUERY_SPAN_TOO_LARGE`。重跑语义：批次 CAS 回置（前置状态 + `row_version`）与 `FAILED` 明细回置同事务，成功项靠 `item_key` 幂等不重做；`BatchHandlerRegistry` 为 worker 认领与入口校验共用的单一注册表；查询口径（默认当月、≤31 天、分页钳制）收敛到 `JobQuerySupport`。已登记口径：计划任务创建/更新同样校验 `jobType` 已注册；`run-now` 不推进 cron 排期，停用任务仍可立即执行（注解写明）；计划任务/run-now 未做 `requestId` 幂等（表无该列，重复点击只多一个幂等批次，工单 10 前端按钮防重）。契约由后端导出（`web/openapi.json` 117 paths）。
