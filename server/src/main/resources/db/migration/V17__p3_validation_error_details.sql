-- V17 接口验证完整错误明细（P3-05 / issue #9：行级隔离验证 + 结构化错误明细）
-- 依据：概要设计 §11.3（一次性返回并保存全部不符合项，错误定位到记录和字段）、
--       §7.3（接口事实三表承载验证状态与错误）、§10.3（/interface-lines 错误查询预留端点）、
--       §12.3（traceId 全链路关联：批次查询与前端错误展示）
-- 语义：接口验证从「全部通过才落库（不创建半批次）」演进为「逐行隔离」——
--       头/行验证失败各自落库 REJECTED 并保存结构化错误明细（不再丢弃无效行），
--       有效行保留 VALIDATED 待同步；DUPLICATE（请求内重复/跨请求已存在）仍不入库
--       （概要 §10.2 不覆盖已有数据），由响应行级摘要与请求 error_message 摘要承载。
--       ingest_request.trace_id 承接 shared/support/TraceContext 当前链路标识，
--       供批次查询响应透出（票 09 前端错误展示 traceId）。
-- 红线：验证状态与结构化错误明细同事务落库（第 5 条状态一致性）；
--       error_details 仅承载验证结果元数据（fieldCode/rule/message/recordIndex/fieldPath），
--       不承载业务报文内容（报文原文已由 payload/line_payload 留痕）
-- 约束：expand-only，仅 ADD COLUMN IF NOT EXISTS，无 DROP/改列；三列均可空
--       （历史行为 REJECTED 不落头/行、DUPLICATE 不落行、Kafka 链无 traceId，NULL 即旧语义）
-- 幂等：全部 ADD COLUMN IF NOT EXISTS，可重复执行

ALTER TABLE interface_header
    ADD COLUMN IF NOT EXISTS error_details JSONB;

COMMENT ON COLUMN interface_header.error_details IS
    '头验证结构化错误明细（JSON 数组：fieldCode/rule/message/recordIndex/fieldPath）；仅 REJECTED 头非空';

ALTER TABLE interface_line
    ADD COLUMN IF NOT EXISTS error_details JSONB;

COMMENT ON COLUMN interface_line.error_details IS
    '行验证结构化错误明细（JSON 数组：fieldCode/rule/message/recordIndex/fieldPath）；仅 REJECTED 行非空';

ALTER TABLE ingest_request
    ADD COLUMN IF NOT EXISTS trace_id VARCHAR(64);

COMMENT ON COLUMN ingest_request.trace_id IS
    '接收请求链路标识（TraceContext.traceId，TraceIdFilter 生成或透传）；批次查询响应透出，空为 NULL';
