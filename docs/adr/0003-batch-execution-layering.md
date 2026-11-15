# ADR-0003：批处理采用「通用执行层 + 业务扩展层」分层

- 状态：已接受
- 日期：2026-11-15
- 关联文档：`docs/design/会计中台系统概要设计.md` §3.3、§5.2、§6.3、§7.2、§7.3、§8.1、§10.3

## 背景

P1 任务框架已在 `job` 模块建立 `scheduled_job`、`batch_job`、`batch_item`、`job_run`、`job_permit`，实现认领（`SKIP LOCKED`）、租约心跳、重试、数据库全局并发许可与批次状态机。P4 的会计执行批还需要批次级 `release_id`、会计事件与会计日期范围、`PARTIAL_FAILED` 终态及成功/失败统计。

原文档对 `batch_job`/`batch_item` 的表属主表述不一致，导致同一张表出现两个属主，也与 `accounting` 不得直接读写 `job` 表的模块边界冲突。若把 `release_id` 等业务语义直接塞进通用任务表，又会让通用执行层承担会计算法。

## 决策

采用**通用执行层 + 业务扩展层**两层结构：

1. **通用执行层（`job` 拥有）**：`scheduled_job`、`batch_job`、`batch_item`、`job_run`、`job_permit`。`batch_job` 是批次状态、统计与重试的唯一来源；P4 增加通用字段 `total_count`、`success_count`、`failed_count`，`BatchStatus` 增加 `PARTIAL_FAILED`。
2. **业务扩展层（`accounting` 拥有）**：`accounting_batch` 以 `batch_id` 为主键、与 `batch_job.id` 1:1，只存 `release_id`、`accounting_event_id`、`accounting_date_from`、`accounting_date_to`、`request_id`、`created_by`、`created_at`，**不存状态与计数**；`accounting_attempt` 存 `batch_id`、`target_record_id`、`release_id`、`status`、`remark`、`voucher_id`、`created_at`，作为逐条处理历史。
3. **交互契约（`shared` SPI）**：`BatchRuntime`（`launch`/`status`/`rerun`，由 `job` 实现）与 `BatchHandler`（`jobType`/`prepare`/`selectItemKeys`/`processItem`，由业务模块实现）。`accounting` 只依赖 `shared`，**不依赖 `job`**；`job` 只编排应用服务，不实现具体会计算法。
4. **创建与执行**：`POST /api/v1/accounting-batches` 由 `accounting` 接收，经 `BatchRuntime.launch` 创建 `batch_job` 并调用 `handler.prepare` 写 `accounting_batch`，同一本地事务返回 `202 + batchId`；执行由 `job` worker 认领 `batch_job`，逐条调用 `handler.processItem`，`accounting` 写 `accounting_attempt`，`job` 写 `batch_item`，批次终态与计数只落 `batch_job`。

## 理由

1. **单一事实源**：批次状态与统计只在 `batch_job`，避免 `batch_job` 与 `accounting_batch` 双状态机、双计数。
2. **单一属主**：每张表只有一个模块写入，符合模块边界与「禁止跨模块直接更新他方表」约束；`accounting` 不依赖 `job`，ArchUnit 现有方向不变。
3. **通用能力复用**：认领、租约、并发许可、超时中断与幂等重跑可同时服务接入、报表等异步任务，不需要为会计复制一套批次框架。
4. **业务语义强类型**：`release_id`、会计事件与会计日期范围落在 `accounting_batch`，与既有 `target_record` + `tgt_*` 的「统一控制表 + 业务扩展表」模式一致，避免把业务字段塞进通用任务表。

## 后果

- 正面：界面/查询可稳定区分「通用批次状态」与「会计业务定义」；P1 已交付的 `batch_job`/`batch_item` 不改语义，只做向后兼容的加列与状态扩展。
- 负面：P4 新增 `accounting_batch` 表与 `shared` 批处理 SPI，代码量高于把业务字段塞进通用表；跨模块交互必须经 SPI，不能图省事直接读写 `batch_job`。
- 迁移：P4 迁移为 `batch_job` 增加 `total_count`/`success_count`/`failed_count`（默认 0）并支持 `PARTIAL_FAILED`；新建 `accounting_batch`、`accounting_attempt`；不改 P1 已建表的数据。
- 约束：`accounting_batch` 永远不写状态与计数；`accounting` 不得依赖 `job`；`job` 不得包含 `release_id` 等业务字段。
