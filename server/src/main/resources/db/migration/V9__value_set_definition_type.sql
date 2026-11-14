-- V9：value_set 增加定义类型 definition_type（P2-03 值集三类型 + 值项维护）
-- 依据：PRD 第 4.4 节（自由定义/类似字典定义/结构性定义）、概要设计 §7.3（主数据 value_set/value_set_item）
-- 三值：FREE（自由）/ SIMILAR（类似）/ STRUCTURED（结构）
-- 约束：expand-only，仅 ADD COLUMN + ADD CONSTRAINT，无 DROP；历史数据默认 FREE，语义不变

ALTER TABLE value_set
    ADD COLUMN definition_type VARCHAR(16) NOT NULL DEFAULT 'FREE';

-- 数据库兜底限定三值（与 service 层校验一致）
ALTER TABLE value_set
    ADD CONSTRAINT chk_value_set_definition_type
        CHECK (definition_type IN ('FREE', 'SIMILAR', 'STRUCTURED'));
