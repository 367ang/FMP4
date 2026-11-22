-- V32 投影台账记录维度（P4-10 红冲 / P4-09 回滚的维度复制来源）
-- 依据：概要设计 §6.4（财务回滚按原凭证投影反向操作，不得按当前规则重算）、§6.5（红冲同维度对冲）、
--       红线 6（复制取反不重算）；expand-only，仅 ADD COLUMN IF NOT EXISTS
-- 说明：APPLY 台账登记时固化该凭证的投影维度（dimension_json/hash）——红冲与回滚按台账维度
--       对冲/冲减，无需重新解释凭证表快照；手工凭证（无发布快照）同样适用。
-- 幂等：ADD COLUMN IF NOT EXISTS 可重复执行

ALTER TABLE projection_ledger
    ADD COLUMN IF NOT EXISTS dimension_json JSONB,
    ADD COLUMN IF NOT EXISTS dimension_hash VARCHAR(64);

COMMENT ON COLUMN projection_ledger.dimension_json IS '该凭证 APPLY 时的投影维度（红冲/回滚按台账维度对冲，不重算）';
COMMENT ON COLUMN projection_ledger.dimension_hash IS '维度哈希 SHA-256(dimension_json)';
