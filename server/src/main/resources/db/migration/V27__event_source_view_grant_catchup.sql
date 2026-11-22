-- V27 只读账号白名单衔接：v_tgt_pay_order_cancel 补授权（P4-03BE / issue 03 迁移段顺带）
-- 依据：V24 动态 GRANT 运行于 V28 之前（迁移版本序），包 04 建的 v_tgt_pay_order_cancel 视图
--       未被 V24 循环覆盖；「谁建视图谁补 GRANT」按迁移顺序归后建者（lead 指定 03BE 段落实）。
-- 语义：与 V24 同口径——事件来源模式二受限 SQL 的运行时只读账号 fmp_event_ro 仅授予
--       v_tgt_* 逻辑视图 SELECT；本迁移幂等补授已存在的取消链路视图，使冲销事件（模式二
--       或后续执行选数）可经只读账号访问 B 表视图。
-- 红线：无金额/状态语义，不触碰账务事实表；expand-only，无 DROP；重复执行幂等。
-- 衔接：后续再新增 v_tgt_* 视图的迁移（如二期扩展）须自行追加同款 GRANT（数据库权限
--       不随视图创建自动扩散，防意外放权，见 V24 注释）。
-- 幂等：DO 块存在性检查 + 条件 GRANT，可重复执行

DO $$
DECLARE
    view_row RECORD;
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'fmp_event_ro') THEN
        FOR view_row IN
            SELECT viewname FROM pg_views
            WHERE schemaname = 'public' AND viewname LIKE 'v\_tgt\_%'
        LOOP
            EXECUTE format('GRANT SELECT ON %I TO fmp_event_ro', view_row.viewname);
        END LOOP;
    END IF;
END
$$;
