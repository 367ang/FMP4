-- V16 接口发布版本表 interface_version（P3-07：接口发布 + 配置模板导入/导出）
-- 依据：概要设计 §5.2（每次发布生成不可变版本快照）、§7.3（接口配置：头行结构、发布状态）、
--       §7.6 第 7 条（业务唯一键组合 source_record_key）、§10.3（数据配置 /interfaces）
-- 语义：interface 的 FROZEN 语义为"已发布"；每次发布（DRAFT→FROZEN）生成一行不可变版本，
--       content_json 内联头定义 + 全部字段行快照，content_hash 为规范序列化（Map 键有序 + 列表稳定
--       排序）后的 SHA-256 十六进制 64 字符；旧版本行永久保留（修改已发布接口须先解冻回 DRAFT）。
--       跨模块发布快照（rule_release，config_type='interface_def'）由 rule 模块通用快照服务写入，
--       两处内容序列化规范必须一致（shared/support/CanonicalJson 单源）。
-- 红线：发布快照不可变（第 4 条）；状态迁移使用前置状态 + row_version 条件更新（第 5 条）；
--       本表无金额列，content_json 中不承载金额数据（仅字段元数据）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS，无 DROP；(interface_id, version_no) 唯一索引兜底
--       同接口并发发布（版本号取 max+1，冲突时事务回滚并语义化 409）
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

CREATE TABLE IF NOT EXISTS interface_version (
    -- 版本主键（interface_version 响应与前端版本历史按 id 引用）
    id            BIGSERIAL PRIMARY KEY,
    -- 所属接口（FK→interface_def；接口头删除前须无版本或为 DRAFT，非 DRAFT 禁止删除）
    interface_id  BIGINT       NOT NULL REFERENCES interface_def (id),
    -- 同一接口配置线内递增的版本号（发布事务内取 max(version_no)+1）
    version_no    INTEGER      NOT NULL,
    -- 发布时打包的内容快照（JSONB）：头定义（code/name/description）+ fields[] 字段行快照
    -- （fieldCode/fieldName/scope/fieldType/required/length/precision/valueSetCode/
    --   uniqueKeyFlag/uniqueKeyOrder/displayOrder）
    content_json  JSONB        NOT NULL,
    -- 内容哈希（SHA-256 十六进制 64 字符，规范序列化单源 shared/support/CanonicalJson），
    -- 与 rule_release.content_hash（config_type='interface_def'）及模板导出哈希一致
    content_hash  VARCHAR(64)  NOT NULL,
    -- 发布操作人（不可变版本，不随后续草稿变化）
    operator      VARCHAR(64)  NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同一接口内版本号唯一，数据库兜底同接口并发发布（影响行数/插入冲突 → 语义化 409）
CREATE UNIQUE INDEX IF NOT EXISTS uk_interface_version_no
    ON interface_version (interface_id, version_no);

-- 按接口查版本列表（版本历史按 version_no 倒序；issue #8 接收端按最新版本取发布内容）
CREATE INDEX IF NOT EXISTS idx_interface_version_interface_id
    ON interface_version (interface_id);
