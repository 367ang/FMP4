# 09: 任务中心 API

**What to build:** 任务中心的后端：计划任务 CRUD（Cron、任务类型、参数、启停）与立即执行；运行日志列表；批次列表（状态、统计、时间）；批次详情补齐统计、运行记录与错误信息；重跑放宽到 `INTERRUPTED`/`FAILED`；`jobType` 校验；404/409 返回统一错误体。计划任务本身不持有规则版本（ADR-0009）。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

- [ ] `/api/v1/scheduled-jobs` CRUD + `enabled`（CAS）+ `run-now`（创建批次并返回 `202 + batchId`）；Cron 表达式校验；更新携带 `version`，冲突 `409`
- [ ] `GET /api/v1/job-runs` 列表（默认当月、≤31 天、服务端分页）
- [ ] `GET /api/v1/batch-jobs` 列表：状态/统计改为 SQL 聚合（不读全量明细）；`GET /{id}` 补齐 item 统计、最近运行、错误信息、params 与时间
- [ ] `POST /{id}/rerun` 允许 `INTERRUPTED`、`FAILED`（各 handler 的 `selectItemKeys` 只返回仍需处理的键）；`POST /api/v1/batch-jobs` 校验 `jobType` 已注册；404/409 返回统一错误体
- [ ] IT（S1+S2）：创建计划 → 立即执行 → 运行日志 → 列表统计；`FAILED` 批次重跑只处理仍需处理项；非法 `jobType` 400；不可重跑 409 统一错误体
- [ ] OpenAPI 先行；概要设计 §10.3 任务端点清单更新（删除 `job-runs/{id}/retry`，补列表端点）
