-- V7 规则发布快照表 rule_release（P2-01：统一配置版本模型）
-- 依据：概要设计 §5.2（DRAFT/FROZEN/DISABLED 生命周期；每次冻结生成 rule_release 不可变快照）、§7.3（通用规则组）
-- 红线：发布快照不可变且内联/固定依赖版本（第 4 条）；有效期统一 [effective_from, effective_to)（第 7 条）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；本表无金额列，快照内容中的金额由 content_json 以十进制字符串承载
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

CREATE TABLE IF NOT EXISTS rule_release (
    -- 快照主键（执行批次固定引用 release_id，见概要设计 §5.2）
    release_id      BIGSERIAL PRIMARY KEY,
    -- 配置类型：如 accounting_event / subject / value_set / voucher_template / filter_group / mapping_def / accounting_rule
    config_type     VARCHAR(64)  NOT NULL,
    -- 配置对象业务主键（对应各配置头表 id）
    config_id       BIGINT       NOT NULL,
    -- 同一配置线（config_type + config_id）内递增的版本号
    version_no      INTEGER      NOT NULL,
    -- 冻结时打包的可执行内容快照（JSONB；金额以十进制字符串保存，禁止浮点）
    content_json    JSONB        NOT NULL,
    -- 内容哈希（SHA-256 十六进制 64 字符），执行时校验快照完整性
    content_hash    VARCHAR(64)  NOT NULL,
    -- 依赖版本：内联或固定精确版本（事件/分类/分录/筛选/映射/值集/凭证表结构）
    dependency_json JSONB,
    -- 有效期统一 [effective_from, effective_to)，空失效日表示长期有效（账务红线第 7 条）
    effective_from  DATE         NOT NULL,
    effective_to    DATE,
    -- 冻结操作人（不可变快照，不随后续草稿变化）
    operator        VARCHAR(64)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同一配置线（config_type + config_id）内版本号唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_rule_release_version
    ON rule_release (config_type, config_id, version_no);

-- 按配置线查询版本列表；按会计日期过滤有效期选择当前最高冻结版本
CREATE INDEX IF NOT EXISTS idx_rule_release_config
    ON rule_release (config_type, config_id, effective_from, effective_to);
