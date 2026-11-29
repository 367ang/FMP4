-- V36 accounting_batch 相对日期窗口与来源快照留痕列（工单 11 / ADR-0009）
-- 依据：ADR-0009（计划任务在批次创建时刻固定规则版本，日期用相对窗口）、
--       概要设计 §10.3（GET /accounting-batches/{id} 返回日期窗口）
-- 表属主：accounting（accounting_batch）；expand-only，仅 ADD COLUMN IF NOT EXISTS，无 DROP
-- 口径：计划批在 prepare 以批次创建时刻为基准解析窗口（TODAY/YESTERDAY）为绝对日期、
--       固定当时最新的冻结版本（事件级快照与事件来源快照各取最新）后，把窗口原样留痕于
--       date_window、固定的来源快照留痕于 source_release_id；手动批 date_window 为 NULL
--       （source_release_id 在创建时随显式来源版本写入）。
-- batch_kind：本表同时承载账务生成（ACCOUNTING_GENERATION）与执行回滚（ACCOUNTING_ROLLBACK）
--       两类批次的业务定义，详情端点据实返回真实 jobType（accounting 不读 batch_job）。

ALTER TABLE accounting_batch ADD COLUMN IF NOT EXISTS source_release_id BIGINT;
ALTER TABLE accounting_batch ADD COLUMN IF NOT EXISTS date_window VARCHAR(16);
ALTER TABLE accounting_batch ADD COLUMN IF NOT EXISTS batch_kind VARCHAR(32) NOT NULL DEFAULT 'ACCOUNTING_GENERATION';
