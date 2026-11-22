-- V35 手工凭证复核与附件确认流（P4-11；概要设计 §6.6 手工凭证、§11.3 附件）
-- 依据：红线 2（三态分离：未复核不进汇总）、§6.4（驳回可编辑重提）、§11.3（附件临时对象/确认/清理）
-- 约束：expand-only，仅 ADD COLUMN IF NOT EXISTS / CREATE INDEX IF NOT EXISTS；无 DROP

-- 驳回原因（仅手工凭证驳回时填写，重提清空；前端「驳回原因展示与重提」数据源）
ALTER TABLE voucher ADD COLUMN IF NOT EXISTS reject_reason VARCHAR(512);

-- 手工凭证的凭证表引用（动态表单渲染与复核投影维度提取依据；跨模块不声明 FK，索引兜底）
ALTER TABLE voucher ADD COLUMN IF NOT EXISTS voucher_template_id BIGINT;

COMMENT ON COLUMN voucher.reject_reason IS '驳回原因（手工凭证 REJECTED 时填写，重提置空，P4-11）';

-- 附件确认流状态：PENDING 临时对象（先传对象后确认）/ CONFIRMED 已确认（随业务事务提交绑定）
-- 既有行（P1/P3 直传样本）默认 CONFIRMED，语义不变
ALTER TABLE attachment ADD COLUMN IF NOT EXISTS status VARCHAR(16) NOT NULL DEFAULT 'CONFIRMED'
    CONSTRAINT chk_attachment_status CHECK (status IN ('PENDING', 'CONFIRMED'));

COMMENT ON COLUMN attachment.status IS '确认流状态：PENDING 临时对象（账务事务提交后确认，超时定时清理）/ CONFIRMED 已确认（P4-11）';

-- 清理扫描索引：仅扫 PENDING 临时对象（不拖账务行锁——只触附件表）
CREATE INDEX IF NOT EXISTS idx_attachment_cleanup
    ON attachment (uploaded_at) WHERE status = 'PENDING';

-- 手工凭证凭证表引用索引（查询侧）
CREATE INDEX IF NOT EXISTS idx_voucher_template ON voucher (voucher_template_id);
