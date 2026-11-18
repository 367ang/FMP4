-- V15 接口头行结构 interface_def / interface_field_def（P3-05：接口定义 + 页面）
-- 依据：概要设计 §7.3（接口配置：头行结构、业务唯一键、发布状态）、§7.6 第 7 条
--       （接口定义声明业务唯一字段，组合成 source_record_key 并建立唯一约束）、
--       §10.3（数据配置 /interfaces）
-- 状态：复用 rule 模块 ConfigStatus（DRAFT/FROZEN/DISABLED，VARCHAR 存储）；
--       一期仅维护 DRAFT 草稿，发布流转（FROZEN 语义=已发布）归后续票 P3-07
-- 红线：有效期无涉（发布版本归 interface_version，P3-07）；本表无浮点列、无金额列
--       （length/precision 仅为字段元数据，供接口层验证使用）
-- 约束：expand-only，仅 CREATE ... IF NOT EXISTS；code 唯一、(interface_id, field_code) 唯一、
--       业务唯一键序号接口内唯一；无 DROP
-- 幂等：全部 CREATE ... IF NOT EXISTS，可重复执行

-- ========== 接口头 ==========
CREATE TABLE IF NOT EXISTS interface_def (
    -- 接口主键（上游通用接口 /api/v1/ingestion/{interfaceCode}/records 按 code 引用）
    id               BIGSERIAL PRIMARY KEY,
    -- 接口编码，全局唯一
    code             VARCHAR(64)  NOT NULL,
    -- 接口名称
    name             VARCHAR(128) NOT NULL,
    -- 描述（补充性说明）
    description      VARCHAR(512),
    -- 配置状态（复用 rule 模块 ConfigStatus：DRAFT/FROZEN/DISABLED），本表以字符串存储
    status           VARCHAR(16)  NOT NULL DEFAULT 'DRAFT',
    -- 创建命令幂等键（概要设计 §10.1：创建命令携带 requestId，服务端唯一防重）
    request_id       VARCHAR(64),
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 接口编码全局唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_interface_def_code ON interface_def (code);

-- 幂等防重：同一 request_id 仅首次生效；历史数据 request_id 为 NULL，不参与唯一约束
CREATE UNIQUE INDEX IF NOT EXISTS uk_interface_def_request_id
    ON interface_def (request_id)
    WHERE request_id IS NOT NULL;

-- ========== 接口字段行 ==========
CREATE TABLE IF NOT EXISTS interface_field_def (
    -- 字段行主键
    id               BIGSERIAL PRIMARY KEY,
    -- 所属接口
    interface_id     BIGINT       NOT NULL REFERENCES interface_def (id),
    -- 字段编码（同接口内唯一，供报文字段与 source_record_key 组合引用）
    field_code       VARCHAR(64)  NOT NULL,
    -- 字段名称（业务口径含义）
    field_name       VARCHAR(128) NOT NULL,
    -- 头/行范围：HEADER（头信息）/ LINE（行信息）
    scope            VARCHAR(8)   NOT NULL
                     CONSTRAINT chk_interface_field_def_scope
                         CHECK (scope IN ('HEADER', 'LINE')),
    -- 值类型：CHAR（字符）/ NUMBER（数值）/ DECIMAL（金额）/ DATE（日期）/ BOOLEAN（布尔）
    field_type       VARCHAR(16)  NOT NULL
                     CONSTRAINT chk_interface_field_def_type
                         CHECK (field_type IN ('CHAR', 'NUMBER', 'DECIMAL', 'DATE', 'BOOLEAN')),
    -- 是否必输：接口层验证必输字段为空即报错（概要设计 §11.3）
    required         BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 字段长度（仅 CHAR/NUMBER 有意义）
    length           INTEGER,
    -- 小数位数（仅 DECIMAL 有意义）
    precision        INTEGER,
    -- 枚举值集编码：引用 masterdata 值集（value_set.code），仅 CHAR 类型可配置；
    -- 值集有效性由发布前校验兜底（P3-07），本表不加外键
    value_set_code   VARCHAR(64),
    -- 业务唯一键：是否参与 source_record_key 组合（概要设计 §7.6 第 7 条）
    unique_key_flag  BOOLEAN      NOT NULL DEFAULT FALSE,
    -- 业务唯一键序号：参与组合时按升序拼接（1 起）；不参与时为 NULL
    unique_key_order INTEGER
                     CONSTRAINT chk_interface_field_def_uk_order
                         CHECK ((NOT unique_key_flag AND unique_key_order IS NULL)
                             OR (unique_key_flag AND unique_key_order IS NOT NULL
                                 AND unique_key_order > 0)),
    -- 显示顺序：维护与被下游配置引用页面展示时据此排序
    display_order    INTEGER      NOT NULL DEFAULT 0,
    -- 乐观锁版本号（状态 CAS 用，见账务红线第 5 条）
    row_version      BIGINT       NOT NULL DEFAULT 0,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- 同一接口内 field_code 唯一，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_interface_field_def_code
    ON interface_field_def (interface_id, field_code);

-- 参与业务唯一键的字段序号接口内唯一：序号重复会使 source_record_key 组合顺序不确定，数据库兜底
CREATE UNIQUE INDEX IF NOT EXISTS uk_interface_field_def_uk_order
    ON interface_field_def (interface_id, unique_key_order)
    WHERE unique_key_flag;

-- 按接口查字段行
CREATE INDEX IF NOT EXISTS idx_interface_field_def_interface_id
    ON interface_field_def (interface_id);
