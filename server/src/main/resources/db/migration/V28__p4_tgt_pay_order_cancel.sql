-- V28 取消链路目标表 B（P4-04 / issue 04-cancel-chain：逆向账务 v2 数据侧）
-- 依据：《逆向账务设计方案》v2 收敛稿 + ADR-0006 双表双事件逆向设计 +
--       概要设计 §7.4（目标表模式 target_record + tgt_<business> + v_tgt_<business>）
-- 语义：tgt_pay_order_cancel 为取消事实目标表（B 表），与正向目标 tgt_pay_order（A 表）
--       经冲销事件关联键 B.order_no = A.biz_no 关联；A/B 互不更新，防覆盖红线零改动，
--       零新增同步能力（同步链复用 P3 标准件，见 TargetSyncLineExecutor 按目标类型分派）。
--       一期仅全额复制红冲：B 表不含金额列，部分冲销不做不埋点（任务包口径）。
--       取消单号业务唯一：接口 PAY_ORDER_CANCEL 唯一键 cancelBizNo → target_record.biz_no
--       同值承载，唯一性由 uk_target_record_source（source_record_key）兜底，B 表不重复建索引。
-- 归期：取消账务落取消发生期间（任务包 04 固定口径）：cancel_date 直传 B 表，
--       target_record.accounting_date 由执行层固定取 cancel_date（红线 8：无 now()，不读推送当日）。
-- 约束：expand-only，仅 CREATE TABLE IF NOT EXISTS / CREATE OR REPLACE VIEW / INSERT ON CONFLICT；
--       迁移号段（lead 拆分）：V28 归 ingestion（rule 占 V23~V27、core-chain 占 V29+）。
-- 幂等：全部语句可重复执行

-- ========== 1. 业务扩展表：PAY_ORDER_CANCEL 强类型字段（最小三字段，§7.4 模式与 tgt_pay_order 对齐） ==========
CREATE TABLE IF NOT EXISTS tgt_pay_order_cancel (
    -- 与 target_record 1:1（§7.4 target_id 一对一）
    target_id      BIGINT        PRIMARY KEY REFERENCES target_record (id),
    -- 取消单号（业务唯一键；target_record.biz_no 同值承载）
    cancel_biz_no  VARCHAR(128)  NOT NULL,
    -- 原支付单号（冲销事件关联键 B.order_no = A.biz_no；同一原单重复取消由会计域
    -- 「同一原凭证仅一张有效红冲」先到先得防重，数据层不拦，见 ADR-0006）
    order_no       VARCHAR(128)  NOT NULL,
    -- 取消日期（取消账务落取消发生期间；target_record.accounting_date 同值承载）
    cancel_date    DATE          NOT NULL
);

COMMENT ON TABLE tgt_pay_order_cancel IS
    '支付订单取消目标表（逆向 v2 B 表）：取消事实，无金额列（一期仅全额复制红冲，部分冲销不做不埋点）；与 A 表 tgt_pay_order 经 order_no = biz_no 关联，A/B 互不更新';
COMMENT ON COLUMN tgt_pay_order_cancel.target_id IS '与 target_record 一对一主键';
COMMENT ON COLUMN tgt_pay_order_cancel.cancel_biz_no IS '取消单号（业务唯一键，接口 PAY_ORDER_CANCEL 唯一键 cancelBizNo；target_record.biz_no 同值承载，唯一性由 uk_target_record_source 兜底）';
COMMENT ON COLUMN tgt_pay_order_cancel.order_no IS '原支付单号（冲销事件关联键 B.order_no = A.biz_no；重复取消由会计域先到先得防重）';
COMMENT ON COLUMN tgt_pay_order_cancel.cancel_date IS '取消日期（取消账务落取消发生期间；target_record.accounting_date 同值承载）';

-- 按原单号检索取消记录（冲销事件执行批按关联键定位 B 表记录，P4-06 使用）
CREATE INDEX IF NOT EXISTS idx_tgt_pay_order_cancel_order ON tgt_pay_order_cancel (order_no);

-- ========== 2. 逻辑视图：暴露控制 + 业务字段，供事件来源、条件组与页面选择（§7.4） ==========
CREATE OR REPLACE VIEW v_tgt_pay_order_cancel AS
SELECT tr.id                    AS target_id,
       tr.target_type,
       tr.biz_no,
       tr.accounting_date,
       tr.accounting_status,
       tr.reversal_status,
       tr.remark,
       tr.source_record_key,
       tr.source_version,
       tpoc.cancel_biz_no,
       tpoc.order_no,
       tpoc.cancel_date
FROM target_record tr
JOIN tgt_pay_order_cancel tpoc ON tpoc.target_id = tr.id;

-- ========== 3. 规则字段元数据注册（V14 先例：注册规则字段元数据）。
--     filter_field_meta 为规则模块字段白名单（V11），此处补齐 v_tgt_pay_order_cancel
--     暴露的业务字段（控制字段 accounting_date/accounting_status/biz_no V11/V14 已预置）；
--     执行期目标可写面按目标类型分派（TargetSpecs），发布/执行白名单单源一致。
INSERT INTO filter_field_meta (field_name, field_type, description, length)
VALUES
    ('cancel_biz_no', 'CHAR', '取消单号（取消事实业务唯一键，v_tgt_pay_order_cancel；冲销事件目标记录业务号）', 128),
    ('order_no',      'CHAR', '原支付单号（冲销事件关联键 B.order_no = A.biz_no，v_tgt_pay_order_cancel）', 128),
    ('cancel_date',   'DATE', '取消日期（取消账务落取消发生期间，v_tgt_pay_order_cancel）', NULL)
ON CONFLICT (field_name) DO NOTHING;
