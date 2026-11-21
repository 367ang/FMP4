-- V30 posting 按月凭证编号 voucher_sequence（P4-07）
-- 依据：概要设计 §6.7（SYS-/MAN- 两族、(tenant, sequence_type, accounting_month) 键、原子 UPDATE ... RETURNING 分配、
--       序列租户内按月从 1 开始、已回滚历史凭证号码不重新分配）
-- 红线 5：编号分配由数据库原子 upsert（INSERT ... ON CONFLICT DO UPDATE ... RETURNING）完成，应用层无竞态窗口
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；无 DROP
-- 幂等：CREATE ... IF NOT EXISTS 可重复执行
-- 说明：current_value 只增不减（号码不复用）；已回滚凭证行保留于 voucher，序号自然不复用。

CREATE TABLE IF NOT EXISTS voucher_sequence (
    -- 序列主键
    id               BIGSERIAL PRIMARY KEY,
    -- 单租户默认值（一期单组织单账套，概要设计 §6.7）
    tenant_id        VARCHAR(64) NOT NULL DEFAULT 'default',
    -- 序列族：SYS（系统）/ MAN（手工），与 voucher.voucher_family 同名同值域
    sequence_type    VARCHAR(8)  NOT NULL
                     CONSTRAINT chk_voucher_sequence_type CHECK (sequence_type IN ('SYS', 'MAN')),
    -- 会计月份 yyyyMM（取会计日期所在月，概要设计 §6.7；字典序 = 时间序）
    accounting_month CHAR(6)     NOT NULL
                     CONSTRAINT chk_voucher_sequence_month CHECK (accounting_month ~ '^[0-9]{6}$'),
    -- 已分配到的最大序号（只增不减，号码不复用）
    current_value    BIGINT      NOT NULL DEFAULT 0
                     CONSTRAINT chk_voucher_sequence_value CHECK (current_value >= 0),
    row_version      BIGINT      NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- 编号键唯一（数据库兜底并发重号）
    CONSTRAINT uk_voucher_sequence UNIQUE (tenant_id, sequence_type, accounting_month)
);
