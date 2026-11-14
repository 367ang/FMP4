-- V2 审计日志表：audit_log（追加式）
-- 依据：概要设计 §11.2（六类动作：新增/修改/删除/审核/创建/回滚；内容含操作者、时间、对象、动作、前后值、请求 ID、批次 ID、结果和失败原因）
-- 索引：§7.8 审计日志 created_at 倒序
-- 红线：只允许追加；敏感凭据不得进入日志（由应用层掩码兜底，见 SensitiveDataMasker）
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

CREATE TABLE IF NOT EXISTS audit_log (
    id           BIGSERIAL PRIMARY KEY,
    operator     VARCHAR(64)   NOT NULL,
    -- 动作六类：CREATE/UPDATE/DELETE/REVIEW/ROLLBACK/IMPORT_EXPORT 之外由应用层扩展枚举值
    action       VARCHAR(32)   NOT NULL,
    object_type  VARCHAR(64)   NOT NULL,
    object_id    VARCHAR(128)  NOT NULL,
    -- 前后值以 JSONB 保存；金额一律十进制字符串，禁止浮点
    before_value JSONB,
    after_value  JSONB,
    request_id   VARCHAR(64),
    batch_id     VARCHAR(64),
    result       VARCHAR(16)   NOT NULL,
    fail_reason  VARCHAR(1024),
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now()
);

-- 结果枚举约束：SUCCESS / FAIL
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint WHERE conname = 'ck_audit_log_result'
    ) THEN
        ALTER TABLE audit_log
            ADD CONSTRAINT ck_audit_log_result CHECK (result IN ('SUCCESS', 'FAIL'));
    END IF;
END $$;

-- §7.8：审计日志 created_at 倒序
CREATE INDEX IF NOT EXISTS idx_audit_log_created_at ON audit_log (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_audit_log_object ON audit_log (object_type, object_id);
