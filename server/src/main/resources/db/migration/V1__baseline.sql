-- V1 基线：用户/角色最小表 + 内置值集最小表
-- 依据：概要设计 §7.3（支撑组 app_user/app_role、主数据组 value_set/value_set_item）、§11.1（密码仅存 BCrypt 哈希）
-- 约束：expand-only，仅 CREATE，不含 DROP；金额列如涉金额一律 NUMERIC(28,2)（本基线不涉及金额列）
-- 目的：为 P1-03 登录会话与 P1-06 审计提供基础；内置值集内容后续由配置包/迁移按需导入

-- ========== iam：用户与角色 ==========

CREATE TABLE app_role (
    id           BIGSERIAL PRIMARY KEY,
    code         VARCHAR(64)  NOT NULL,
    name         VARCHAR(128) NOT NULL,
    description  VARCHAR(512),
    version      INTEGER      NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uk_app_role_code ON app_role (code);

CREATE TABLE app_user (
    id            BIGSERIAL PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL,
    -- 仅保存 BCrypt 哈希，禁止明文/可逆加密
    password_hash VARCHAR(72)  NOT NULL,
    display_name  VARCHAR(128),
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    version       INTEGER      NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uk_app_user_username ON app_user (username);

-- 用户-角色关联（多对多，最小权限模型）
CREATE TABLE app_user_role (
    user_id BIGINT NOT NULL REFERENCES app_user (id),
    role_id BIGINT NOT NULL REFERENCES app_role (id),
    PRIMARY KEY (user_id, role_id)
);

-- ========== masterdata：内置值集最小表 ==========
-- 仅建表结构；内置值集内容（如状态字典）后续按需由配置包或独立迁移导入

CREATE TABLE value_set (
    id            BIGSERIAL PRIMARY KEY,
    code          VARCHAR(64)  NOT NULL,
    name          VARCHAR(128) NOT NULL,
    description   VARCHAR(512),
    -- 有效期统一 [effective_from, effective_to)，空失效日表示长期有效
    effective_from DATE,
    effective_to   DATE,
    version        INTEGER      NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uk_value_set_code ON value_set (code);

CREATE TABLE value_set_item (
    id            BIGSERIAL PRIMARY KEY,
    value_set_id  BIGINT       NOT NULL REFERENCES value_set (id),
    item_code     VARCHAR(64)  NOT NULL,
    item_label    VARCHAR(128) NOT NULL,
    display_order INTEGER      NOT NULL DEFAULT 0,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    effective_from DATE,
    effective_to   DATE,
    version       INTEGER      NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE UNIQUE INDEX uk_value_set_item_code ON value_set_item (value_set_id, item_code);
