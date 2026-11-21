-- V24 事件来源运行时只读数据库账号（P4-01BE / issue 01：安全框架 8 项之「运行时只读账号」）
-- 依据：概要设计 §5.4-2（表和视图必须在元数据白名单，运行使用只能访问这些视图的只读数据库账号）、
--       V4 先例（本地演示口径：凭据仅用于本地开发与联调，生产部署必须另行替换）
-- 语义：受限 SQL（模式二样本预览与运行选数）经独立只读数据源执行；该账号仅授予
--       v_tgt_* 逻辑视图 SELECT——数据库层兜底表白名单（越权读基表/非白名单表在数据库侧拒绝，
--       应用层 SqlGuard 白名单是第一道防线，本迁移是第二道纵深防线）。
-- 红线：无金额/状态语义，不触碰账务事实表；expand-only，无 DROP（角色不随回滚删除，重复执行幂等跳过）。
-- 衔接：后续新增 v_tgt_* 视图的迁移（如包 04 的 v_tgt_pay_order_cancel）须自行追加
--       GRANT SELECT ON <视图> TO fmp_event_ro（数据库权限不随视图创建自动扩散，防意外放权）。
-- 幂等：角色存在性检查 + 循环 GRANT，可重复执行

-- ========== 只读角色（本地演示口径，参考 V4：明文仅供本地开发联调，生产部署另行替换） ==========
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fmp_event_ro') THEN
        CREATE ROLE fmp_event_ro LOGIN PASSWORD 'fmp_event_ro_local_only_change_me';
    END IF;
END
$$;

-- schema 使用权限（视图位于 public schema）
GRANT USAGE ON SCHEMA public TO fmp_event_ro;

-- ========== 白名单授权：仅 v_tgt_* 逻辑视图（目标层，§7.4） ==========
-- 动态枚举当前库中全部 v_tgt_ 前缀视图逐个 GRANT SELECT；基表（target_record/tgt_*）
-- 与其他模块表一律不授权——越权读取在数据库侧直接拒绝
DO $$
DECLARE
    view_row RECORD;
BEGIN
    FOR view_row IN
        SELECT viewname FROM pg_views
        WHERE schemaname = 'public' AND viewname LIKE 'v\_tgt\_%'
    LOOP
        EXECUTE format('GRANT SELECT ON %I TO fmp_event_ro', view_row.viewname);
    END LOOP;
END
$$;
