-- V22 重跑链路列注释补齐（V20 序号填平的伴生修复）
-- 背景：V20 补 COMMENT 时误将 ingest_request.sync_release_ids（V21 才创建的列）的 COMMENT
--      写入 V20——全新库按版本号顺序执行 V20→V21 时 V20 引用不存在的列必失败
--      （fmp_dev_p317 全新库实测停于 V19 暴露）。修复路径：V20 撤销该条 COMMENT
--      （已应用迁移文件 checksum 不可凭空变更，fmp_dev 经 flyway repair 对齐），
--      V21 引入对象的 COMMENT 归本迁移（V21 交付时本应一并写明，此处补齐）。
-- 约束：expand-only（仅 COMMENT ON，零行为变更）；COMMENT ON 幂等可重复执行。
-- 幂等：COMMENT ON 可重复执行。

COMMENT ON COLUMN ingest_request.sync_release_ids IS
    '首次同步固定的数据规则发布版本集合 [{"dataRuleId":...,"releaseId":...}]（账务红线 4：
     重跑沿用原版本快照还原执行材料，不回查当前最新发布版本；失败行重试按本集合）';
COMMENT ON COLUMN scheduled_job.next_run_at IS
    '调度器到期扫描锚点（JobScheduler 按 cron 计算的下一次到期时间；到期 CAS 推进防双触发）';
COMMENT ON COLUMN scheduled_job.last_run_at IS
    '最近一次调度触发时间（调度器创建 batch_job 后回写，供观测排程节奏）';
