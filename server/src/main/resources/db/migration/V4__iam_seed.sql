-- V4 IAM 种子数据：内置角色 + admin/viewer 演示用户
-- 依据：概要设计 §11.1（密码仅存 BCrypt 哈希；一期仅默认组织/账套）
-- 说明：以下哈希对应演示口令，仅用于本地开发与联调，生产部署必须另行替换：
--   admin  / admin123   （角色 ROLE_ADMIN）
--   viewer / viewer123  （角色 ROLE_VIEWER）
-- 明文明令禁止进入任何日志（红线 10）；此处注释仅为交付说明，应用代码不读取。

-- ========== 角色 ==========
INSERT INTO app_role (code, name, description)
VALUES
    ('ROLE_ADMIN',  '系统管理员', '拥有全部功能权限，含演示管理端点'),
    ('ROLE_VIEWER', '只读用户',   '仅可访问查询类页面，无管理端点权限')
ON CONFLICT (code) DO NOTHING;

-- ========== 用户 ==========
INSERT INTO app_user (username, password_hash, display_name, enabled)
VALUES
    ('admin',  '$2a$10$i32.LZy3TN2LYbvxqnOo3u0nAqC8tW5u4Qv5P1aISPnJuazkIexgG', '系统管理员', TRUE),
    ('viewer', '$2a$10$KfzsMkHPlfMW9eQsL8DxN.GbQ7x1QkSz60w2KzUvjLzxAsTyN/r0.', '只读用户',   TRUE)
ON CONFLICT (username) DO NOTHING;

-- ========== 用户-角色关联 ==========
INSERT INTO app_user_role (user_id, role_id)
SELECT u.id, r.id
FROM app_user u
JOIN app_role r ON r.code = 'ROLE_ADMIN'
WHERE u.username = 'admin'
ON CONFLICT DO NOTHING;

INSERT INTO app_user_role (user_id, role_id)
SELECT u.id, r.id
FROM app_user u
JOIN app_role r ON r.code = 'ROLE_VIEWER'
WHERE u.username = 'viewer'
ON CONFLICT DO NOTHING;
