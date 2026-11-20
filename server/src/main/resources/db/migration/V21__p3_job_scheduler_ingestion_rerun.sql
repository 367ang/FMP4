-- V21 接口任务、失败重跑（P3-11 / issue #15）：
-- 1) scheduled_job 补调度元数据 next_run_at/last_run_at（JobScheduler cron 到期扫描与 CAS 防双触发）；
-- 2) 种子 INGESTION_SYNC 定时任务（调度器只创建 batch_job，worker 经 shared BatchHandler SPI 执行）；
-- 3) ingest_request 加 sync_release_ids JSONB——首次同步固定的规则版本集合
--    [{"dataRuleId":...,"releaseId":...},...]（账务红线第 4 条「重试沿用原版本」：
--    目标记录历史已有 rule_release_id 可追溯，但失败行无历史，批次级固定集合使重跑可还原原快照）。
-- expand-only、幂等：仅 ADD COLUMN IF NOT EXISTS 与 ON CONFLICT DO NOTHING，无破坏性变更。

-- ========== scheduled_job 调度元数据（幂等加列） ==========
ALTER TABLE scheduled_job ADD COLUMN IF NOT EXISTS next_run_at TIMESTAMPTZ;
ALTER TABLE scheduled_job ADD COLUMN IF NOT EXISTS last_run_at TIMESTAMPTZ;
-- 到期扫描走索引（enabled 选中后按 next_run_at 过滤）
CREATE INDEX IF NOT EXISTS idx_scheduled_job_next_run ON scheduled_job (next_run_at);

-- ========== 种子：接口同步定时任务（幂等，job_code 唯一索引兜底重复导入） ==========
-- cron 为 Spring 6 字段格式（秒 分 时 日 月 周）：每 5 分钟一次；next_run_at=now() 使首个调度周期即到期。
INSERT INTO scheduled_job (job_code, job_type, cron, params, enabled, next_run_at)
VALUES ('INGESTION_SYNC', 'INGESTION_SYNC', '0 */5 * * * *', NULL, TRUE, now())
ON CONFLICT (job_code) DO NOTHING;

-- ========== ingest_request 重跑版本固定集合（幂等加列） ==========
ALTER TABLE ingest_request ADD COLUMN IF NOT EXISTS sync_release_ids JSONB;
