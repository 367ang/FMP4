/* 原型演示数据 —— 基于 PAY_ORDER 支付订单场景，对齐 BRD/PRD/概要设计口径 */

export const subjects = [
  { code: '1001', name: '库存现金', level: 1, type: '资产', direction: '借', status: 'NORMAL', children: 0 },
  { code: '1002', name: '银行存款', level: 1, type: '资产', direction: '借', status: 'NORMAL', children: 2 },
  { code: '100201', name: '银行存款-基本户', level: 2, type: '资产', direction: '借', status: 'NORMAL', children: 2 },
  { code: '10020101', name: '基本户-工商银行', level: 3, type: '资产', direction: '借', status: 'NORMAL', children: 0 },
  { code: '10020102', name: '基本户-招商银行', level: 3, type: '资产', direction: '借', status: 'NORMAL', children: 0 },
  { code: '1122', name: '应收账款', level: 1, type: '资产', direction: '借', status: 'NORMAL', children: 1 },
  { code: '112201', name: '应收账款-客户', level: 2, type: '资产', direction: '借', status: 'NORMAL', children: 1 },
  { code: '11220101', name: '应收客户-华东区', level: 3, type: '资产', direction: '借', status: 'NORMAL', children: 0 },
  { code: '2202', name: '应付账款', level: 1, type: '负债', direction: '贷', status: 'NORMAL', children: 1 },
  { code: '220201', name: '应付账款-供应商', level: 2, type: '负债', direction: '贷', status: 'NORMAL', children: 1 },
  { code: '22020101', name: '应付供应商-顺丰物流', level: 3, type: '负债', direction: '贷', status: 'FROZEN_SUBJ', children: 0 },
  { code: '2221', name: '应交税费', level: 1, type: '负债', direction: '贷', status: 'NORMAL', children: 1 },
  { code: '222101', name: '应交增值税', level: 2, type: '负债', direction: '贷', status: 'NORMAL', children: 1 },
  { code: '22210101', name: '销项税额', level: 3, type: '负债', direction: '贷', status: 'NORMAL', children: 0 },
  { code: '6001', name: '主营业务收入', level: 1, type: '损益', direction: '贷', status: 'NORMAL', children: 1 },
  { code: '600101', name: '商品销售收入', level: 2, type: '损益', direction: '贷', status: 'NORMAL', children: 1 },
  { code: '60010101', name: '线上商品销售收入', level: 3, type: '损益', direction: '贷', status: 'NORMAL', children: 0 },
  { code: '6602', name: '管理费用', level: 1, type: '损益', direction: '借', status: 'NORMAL', children: 1 },
  { code: '660201', name: '办公费', level: 2, type: '损益', direction: '借', status: 'NORMAL', children: 1 },
  { code: '66020101', name: '办公用品采购', level: 3, type: '损益', direction: '借', status: 'NORMAL', children: 0 },
]

export const valueSets = [
  { code: 'VS_PAY_CHANNEL', name: '支付渠道', items: 6, status: 'FROZEN', refs: 3, updatedAt: '2026-11-02 14:22' },
  { code: 'VS_BIZ_TYPE', name: '业务类型', items: 4, status: 'FROZEN', refs: 5, updatedAt: '2026-10-28 09:15' },
  { code: 'VS_CURRENCY', name: '币种', items: 3, status: 'FROZEN', refs: 8, updatedAt: '2026-10-20 11:40' },
  { code: 'VS_DIRECTION', name: '收付方向', items: 2, status: 'DRAFT', refs: 0, updatedAt: '2026-11-10 16:08' },
  { code: 'VS_ORG_REGION', name: '区域', items: 7, status: 'DISABLED', refs: 1, updatedAt: '2026-09-15 10:00' },
]

export const voucherTemplates = [
  { code: 'VT_PAY', name: '支付业务凭证表', fields: 12, required: 8, status: 'FROZEN', version: 'v3', refs: 4 },
  { code: 'VT_RECEIPT', name: '收款业务凭证表', fields: 10, required: 7, status: 'FROZEN', version: 'v2', refs: 2 },
  { code: 'VT_MANUAL', name: '手工凭证表', fields: 8, required: 6, status: 'FROZEN', version: 'v1', refs: 1 },
  { code: 'VT_REFUND', name: '退款业务凭证表', fields: 11, required: 8, status: 'DRAFT', version: 'v1', refs: 0 },
]

export const interfaces = [
  { code: 'PAY_ORDER', name: '支付订单接口', source: 'PAYMENT', version: 'v2', status: 'PUBLISHED', fields: 9, uniqueKey: 'bizNo', today: 1243 },
  { code: 'REFUND_ORDER', name: '退款订单接口', source: 'PAYMENT', version: 'v1', status: 'PUBLISHED', fields: 10, uniqueKey: 'bizNo', today: 87 },
  { code: 'SETTLE_BILL', name: '结算单接口', source: 'SETTLE', version: 'v1', status: 'DRAFT', fields: 12, uniqueKey: 'billNo + lineNo', today: 0 },
]

export const ingestBatches = [
  { id: 'IB20261112-0032', interfaceCode: 'PAY_ORDER', source: 'PAYMENT', received: 500, valid: 498, invalid: 2, synced: 498, status: 'SUCCEEDED', time: '2026-11-12 10:32:18' },
  { id: 'IB20261112-0031', interfaceCode: 'PAY_ORDER', source: 'PAYMENT', received: 500, valid: 500, invalid: 0, synced: 500, status: 'SUCCEEDED', time: '2026-11-12 09:15:44' },
  { id: 'IB20261112-0030', interfaceCode: 'REFUND_ORDER', source: 'PAYMENT', received: 87, valid: 85, invalid: 2, synced: 85, status: 'SUCCEEDED', time: '2026-11-12 08:47:02' },
  { id: 'IB20261111-0029', interfaceCode: 'PAY_ORDER', source: 'PAYMENT', received: 500, valid: 496, invalid: 4, synced: 496, status: 'SUCCEEDED', time: '2026-11-11 17:20:31' },
  { id: 'IB20261111-0028', interfaceCode: 'PAY_ORDER', source: 'PAYMENT', received: 243, valid: 240, invalid: 3, synced: 240, status: 'SUCCEEDED', time: '2026-11-11 14:05:12' },
]

export const interfaceLines = [
  { id: 'L-10231', bizNo: 'PAY20261112001', batch: 'IB20261112-0032', amount: '1000.00', status: 'VALID', error: '' },
  { id: 'L-10232', bizNo: 'PAY20261112002', batch: 'IB20261112-0032', amount: '2580.50', status: 'VALID', error: '' },
  { id: 'L-10233', bizNo: 'PAY20261112003', batch: 'IB20261112-0032', amount: '', status: 'INVALID', error: 'amount 必输字段为空' },
  { id: 'L-10234', bizNo: 'PAY20261112004', batch: 'IB20261112-0032', amount: '399.00', status: 'VALID', error: '' },
  { id: 'L-10235', bizNo: 'PAY20261112002', batch: 'IB20261112-0032', amount: '2580.50', status: 'INVALID', error: '业务唯一键重复（source_record_key 冲突）' },
  { id: 'L-10236', bizNo: 'PAY20261112005', batch: 'IB20261112-0032', amount: '12000.00', status: 'VALID', error: '' },
  { id: 'L-10237', bizNo: 'PAY20261112006', batch: 'IB20261112-0032', amount: '66.80', status: 'VALID', error: '' },
  { id: 'L-10238', bizNo: 'RFD20261112001', batch: 'IB20261112-0030', amount: '500.00', status: 'VALID', error: '' },
  { id: 'L-10239', bizNo: 'RFD20261112002', batch: 'IB20261112-0030', amount: 'abc', status: 'INVALID', error: 'amount 类型错误：期望 NUMERIC' },
]

export const targetRecords = [
  { id: 'TR-88012', bizNo: 'PAY20261112001', type: '支付订单', date: '2026-11-12', amount: '1000.00', status: 'GENERATED', voucher: 'SYS-202611-000126', batch: 'AB-20261112-08', remark: '' },
  { id: 'TR-88013', bizNo: 'PAY20261112002', type: '支付订单', date: '2026-11-12', amount: '2580.50', status: 'GENERATED', voucher: 'SYS-202611-000127', batch: 'AB-20261112-08', remark: '' },
  { id: 'TR-88014', bizNo: 'PAY20261112003', type: '支付订单', date: '2026-11-12', amount: '', status: 'GENERATED_ERROR', voucher: '', batch: 'AB-20261112-08', remark: '规则路径：EVT_PAY/PAY_SUCCESS/CL_ONLINE；金额必输字段为空，分录行 #2 取值失败' },
  { id: 'TR-88015', bizNo: 'PAY20261112004', type: '支付订单', date: '2026-11-12', amount: '399.00', status: 'GENERATED', voucher: 'SYS-202611-000128', batch: 'AB-20261112-08', remark: '' },
  { id: 'TR-88016', bizNo: 'PAY20261112005', type: '支付订单', date: '2026-11-12', amount: '12000.00', status: 'REV_GENERATED', voucher: 'SYS-202611-000121', batch: 'AB-20261112-05', remark: '2026-11-12 被 SYS-202611-000130 红冲' },
  { id: 'TR-88017', bizNo: 'PAY20261112006', type: '支付订单', date: '2026-11-12', amount: '66.80', status: 'NEW', voucher: '', batch: '', remark: '' },
  { id: 'TR-88018', bizNo: 'RFD20261112001', type: '退款订单', date: '2026-11-12', amount: '500.00', status: 'GENERATED', voucher: 'SYS-202611-000129', batch: 'AB-20261112-08', remark: '' },
  { id: 'TR-88019', bizNo: 'PAY20261111087', type: '支付订单', date: '2026-11-11', amount: '880.00', status: 'NO_POSTING', voucher: '', batch: '', remark: '标记无需建账' },
  { id: 'TR-88020', bizNo: 'PAY20261111092', type: '支付订单', date: '2026-11-11', amount: '3200.00', status: 'GENERATED', voucher: 'SYS-202611-000118', batch: 'AB-20261111-12', remark: '' },
]

export const eventSources = [
  { code: 'ES_PAY_TARGET', name: '支付目标表来源', kind: '目标表', target: 'v_tgt_pay_order', status: 'FROZEN', events: 1 },
  { code: 'ES_RFD_TARGET', name: '退款目标表来源', kind: '目标表', target: 'v_tgt_refund_order', status: 'FROZEN', events: 1 },
  { code: 'ES_SETTLE_SQL', name: '结算汇总 SQL 来源', kind: '受限SQL', target: 'SELECT …（只读白名单）', status: 'DRAFT', events: 0 },
]

export const accountingEvents = [
  { code: 'EVT_PAY', name: '支付业务事件', source: 'ES_PAY_TARGET', subEvents: 2, status: 'FROZEN', version: 'v5', dateField: 'trans_date', bizField: 'biz_no' },
  { code: 'EVT_RFD', name: '退款业务事件', source: 'ES_RFD_TARGET', subEvents: 1, status: 'FROZEN', version: 'v2', dateField: 'refund_date', bizField: 'biz_no' },
  { code: 'EVT_SETTLE', name: '结算事件', source: 'ES_SETTLE_SQL', subEvents: 0, status: 'DRAFT', version: 'v1', dateField: 'settle_date', bizField: 'bill_no' },
]

export const accountingClasses = [
  { code: 'CL_ONLINE', name: '线上支付分类', event: 'EVT_PAY', scenario: '渠道=线上', template: 'VT_PAY', rules: 2, status: 'FROZEN' },
  { code: 'CL_OFFLINE', name: '线下支付分类', event: 'EVT_PAY', scenario: '渠道=线下', template: 'VT_PAY', rules: 2, status: 'FROZEN' },
  { code: 'CL_RFD', name: '退款分类', event: 'EVT_RFD', scenario: '全部', template: 'VT_REFUND', rules: 2, status: 'DRAFT' },
]

export const accountingRules = [
  { id: 'AR-001', class: 'CL_ONLINE', line: 1, direction: '借', subject: '10020101 基本户-工商银行', amount: 'amount（原始金额）', summary: '支付收款-{biz_no}', status: 'FROZEN' },
  { id: 'AR-002', class: 'CL_ONLINE', line: 2, direction: '贷', subject: '60010101 线上商品销售收入', amount: 'amount（原始金额）', summary: '确认收入-{biz_no}', status: 'FROZEN' },
  { id: 'AR-003', class: 'CL_OFFLINE', line: 1, direction: '借', subject: '10020102 基本户-招商银行', amount: 'amount', summary: '线下收款-{biz_no}', status: 'FROZEN' },
  { id: 'AR-004', class: 'CL_OFFLINE', line: 2, direction: '贷', subject: '60010101 线上商品销售收入', amount: 'amount', summary: '确认收入-{biz_no}', status: 'FROZEN' },
]

export const filterGroups = [
  { code: 'FG_ONLINE', name: '线上渠道条件组', nodes: 'AND(channel EQ ONLINE, amount GT 0)', refs: 2, status: 'FROZEN' },
  { code: 'FG_OFFLINE', name: '线下渠道条件组', nodes: 'AND(channel EQ OFFLINE)', refs: 1, status: 'FROZEN' },
  { code: 'FG_LARGE', name: '大额支付条件组', nodes: 'AND(amount GE 10000)', refs: 0, status: 'DRAFT' },
]

export const mappings = [
  { code: 'MAP_CHANNEL', name: '支付渠道映射', kind: '值集映射', from: 'channel_code', to: 'VS_PAY_CHANNEL', status: 'FROZEN', refs: 2 },
  { code: 'MAP_SUBJ', name: '渠道-科目映射', kind: '组合字段映射', from: 'channel + biz_type', to: 'subject_code', status: 'FROZEN', refs: 1 },
  { code: 'MAP_REGION', name: '区域映射', kind: '单字段映射', from: 'region_code', to: 'VS_ORG_REGION', status: 'DISABLED', refs: 0 },
]

export const dataRules = [
  { code: 'DR_PAY2TGT', name: '支付订单→目标表', interface: 'PAY_ORDER', target: 'tgt_pay_order', mode: '插入', status: 'FROZEN', fields: 9 },
  { code: 'DR_RFD2TGT', name: '退款订单→目标表', interface: 'REFUND_ORDER', target: 'tgt_refund_order', mode: '插入', status: 'FROZEN', fields: 10 },
  { code: 'DR_SETTLE2TGT', name: '结算单→目标表', interface: 'SETTLE_BILL', target: 'tgt_settle_bill', mode: '插入/更新', status: 'DRAFT', fields: 12 },
]

export const vouchers = [
  { no: 'SYS-202611-000126', date: '2026-11-12', kind: '系统凭证', summary: '支付收款-PAY20261112001', debit: '1000.00', credit: '1000.00', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'NORMAL', target: 'TR-88012' },
  { no: 'SYS-202611-000127', date: '2026-11-12', kind: '系统凭证', summary: '支付收款-PAY20261112002', debit: '2580.50', credit: '2580.50', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'NORMAL', target: 'TR-88013' },
  { no: 'SYS-202611-000128', date: '2026-11-12', kind: '系统凭证', summary: '支付收款-PAY20261112004', debit: '399.00', credit: '399.00', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'NORMAL', target: 'TR-88015' },
  { no: 'SYS-202611-000129', date: '2026-11-12', kind: '系统凭证', summary: '退款入账-RFD20261112001', debit: '500.00', credit: '500.00', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'NORMAL', target: 'TR-88018' },
  { no: 'SYS-202611-000121', date: '2026-11-12', kind: '系统凭证', summary: '支付收款-PAY20261112005', debit: '12000.00', credit: '12000.00', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'REVERSED', target: 'TR-88016', reversedBy: 'SYS-202611-000130' },
  { no: 'SYS-202611-000130', date: '2026-11-12', kind: '系统凭证', summary: '红冲：SYS-202611-000121 支付收款-PAY20261112005 2026-11-12', debit: '-12000.00', credit: '-12000.00', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'NORMAL', isReversal: true, reversalOf: 'SYS-202611-000121', target: 'TR-88016' },
  { no: 'MAN-202611-000012', date: '2026-11-12', kind: '手工凭证', summary: '计提 11 月办公室租金', debit: '8500.00', credit: '8500.00', review: 'PENDING', effective: 'INACTIVE', reversal: 'NORMAL', target: '' },
  { no: 'MAN-202611-000011', date: '2026-11-11', kind: '手工凭证', summary: '购买办公用品一批', debit: '1280.00', credit: '1280.00', review: 'APPROVED', effective: 'EFFECTIVE', reversal: 'NORMAL', target: '' },
  { no: 'MAN-202611-000010', date: '2026-11-10', kind: '手工凭证', summary: '调整 10 月错记费用', debit: '600.00', credit: '600.00', review: 'REJECTED', effective: 'INACTIVE', reversal: 'NORMAL', target: '' },
  { no: 'SYS-202611-000118', date: '2026-11-11', kind: '系统凭证', summary: '支付收款-PAY20261111092', debit: '3200.00', credit: '3200.00', review: 'NOT_REQUIRED', effective: 'EFFECTIVE', reversal: 'NORMAL', target: 'TR-88020' },
]

export const voucherEntries: Record<string, { line: number; subject: string; summary: string; debit: string; credit: string }[]> = {
  'SYS-202611-000126': [
    { line: 1, subject: '10020101 基本户-工商银行', summary: '支付收款-PAY20261112001', debit: '1000.00', credit: '' },
    { line: 2, subject: '60010101 线上商品销售收入', summary: '确认收入-PAY20261112001', debit: '', credit: '1000.00' },
  ],
  'SYS-202611-000130': [
    { line: 1, subject: '10020101 基本户-工商银行', summary: '红冲：支付收款-PAY20261112005', debit: '-12000.00', credit: '' },
    { line: 2, subject: '60010101 线上商品销售收入', summary: '红冲：确认收入-PAY20261112005', debit: '', credit: '-12000.00' },
  ],
  'MAN-202611-000012': [
    { line: 1, subject: '66020101 办公用品采购', summary: '计提 11 月办公室租金', debit: '8500.00', credit: '' },
    { line: 2, subject: '22020101 应付供应商-顺丰物流', summary: '计提 11 月办公室租金', debit: '', credit: '8500.00' },
  ],
}

export const accountingBatches = [
  { id: 'AB-20261112-08', event: 'EVT_PAY 支付业务事件', range: '2026-11-12', total: 1283, success: 1280, failed: 3, status: 'PARTIAL_FAILED', release: 'REL-EVT_PAY-v5', time: '2026-11-12 10:35:00' },
  { id: 'AB-20261112-05', event: 'EVT_PAY 支付业务事件', range: '2026-11-12', total: 512, success: 512, failed: 0, status: 'SUCCEEDED', release: 'REL-EVT_PAY-v5', time: '2026-11-12 06:30:00' },
  { id: 'AB-20261111-12', event: 'EVT_RFD 退款业务事件', range: '2026-11-11', total: 85, success: 85, failed: 0, status: 'SUCCEEDED', release: 'REL-EVT_RFD-v2', time: '2026-11-11 22:00:00' },
  { id: 'AB-20261111-09', event: 'EVT_PAY 支付业务事件', range: '2026-11-11', total: 2100, success: 2096, failed: 4, status: 'PARTIAL_FAILED', release: 'REL-EVT_PAY-v5', time: '2026-11-11 22:00:00' },
  { id: 'AB-20261110-03', event: 'EVT_PAY 支付业务事件', range: '2026-11-10', total: 1866, success: 0, failed: 0, status: 'INTERRUPTED', release: 'REL-EVT_PAY-v4', time: '2026-11-10 22:00:00' },
]

export const ledgerRows = [
  { date: '2026-11-01', summary: '期初余额', voucher: '', debit: '', credit: '', direction: '借', balance: '523,800.00' },
  { date: '2026-11-10', summary: '支付收款-PAY20261110021', voucher: 'SYS-202611-000097', debit: '5,600.00', credit: '', direction: '借', balance: '529,400.00' },
  { date: '2026-11-11', summary: '支付收款-PAY20261111092', voucher: 'SYS-202611-000118', debit: '3,200.00', credit: '', direction: '借', balance: '532,600.00' },
  { date: '2026-11-12', summary: '支付收款-PAY20261112001', voucher: 'SYS-202611-000126', debit: '1,000.00', credit: '', direction: '借', balance: '533,600.00' },
  { date: '2026-11-12', summary: '支付收款-PAY20261112002', voucher: 'SYS-202611-000127', debit: '2,580.50', credit: '', direction: '借', balance: '536,180.50' },
  { date: '2026-11-12', summary: '红冲：支付收款-PAY20261112005', voucher: 'SYS-202611-000130', debit: '-12,000.00', credit: '', direction: '借', balance: '524,180.50' },
  { date: '2026-11-12', summary: '支付收款-PAY20261112005', voucher: 'SYS-202611-000121', debit: '12,000.00', credit: '', direction: '借', balance: '536,180.50' },
]

export const balanceRows = [
  { code: '1002', name: '银行存款', level: 1, openD: '523,800.00', openC: '', debit: '34,660.50', credit: '0.00', closeD: '558,460.50', closeC: '' },
  { code: '100201', name: '银行存款-基本户', level: 2, openD: '523,800.00', openC: '', debit: '34,660.50', credit: '0.00', closeD: '558,460.50', closeC: '' },
  { code: '10020101', name: '基本户-工商银行', level: 3, openD: '420,000.00', openC: '', debit: '28,960.50', credit: '0.00', closeD: '448,960.50', closeC: '' },
  { code: '10020102', name: '基本户-招商银行', level: 3, openD: '103,800.00', openC: '', debit: '5,700.00', credit: '0.00', closeD: '109,500.00', closeC: '' },
  { code: '6001', name: '主营业务收入', level: 1, openD: '', openC: '1,204,000.00', debit: '0.00', credit: '34,660.50', closeD: '', closeC: '1,238,660.50' },
  { code: '600101', name: '商品销售收入', level: 2, openD: '', openC: '1,204,000.00', debit: '0.00', credit: '34,660.50', closeD: '', closeC: '1,238,660.50' },
  { code: '60010101', name: '线上商品销售收入', level: 3, openD: '', openC: '1,204,000.00', debit: '0.00', credit: '34,660.50', closeD: '', closeC: '1,238,660.50' },
  { code: '6602', name: '管理费用', level: 1, openD: '96,300.00', openC: '', debit: '1,280.00', credit: '0.00', closeD: '97,580.00', closeC: '' },
  { code: '660201', name: '办公费', level: 2, openD: '96,300.00', openC: '', debit: '1,280.00', credit: '0.00', closeD: '97,580.00', closeC: '' },
  { code: '66020101', name: '办公用品采购', level: 3, openD: '96,300.00', openC: '', debit: '1,280.00', credit: '0.00', closeD: '97,580.00', closeC: '' },
]

export const reconRows = [
  { bizNo: 'PAY20261112001', date: '2026-11-12', event: 'EVT_PAY', bizAmount: '1000.00', voucherDebit: '1000.00', voucherCredit: '1000.00', diff: '0.00', net: '1000.00', status: 'GENERATED', diffType: '无差异', voucher: 'SYS-202611-000126' },
  { bizNo: 'PAY20261112002', date: '2026-11-12', event: 'EVT_PAY', bizAmount: '2580.50', voucherDebit: '2580.50', voucherCredit: '2580.50', diff: '0.00', net: '2580.50', status: 'GENERATED', diffType: '无差异', voucher: 'SYS-202611-000127' },
  { bizNo: 'PAY20261112003', date: '2026-11-12', event: 'EVT_PAY', bizAmount: '', voucherDebit: '0.00', voucherCredit: '0.00', diff: '', net: '0.00', status: 'GENERATED_ERROR', diffType: '生成失败', voucher: '' },
  { bizNo: 'PAY20261112005', date: '2026-11-12', event: 'EVT_PAY', bizAmount: '12000.00', voucherDebit: '12000.00', voucherCredit: '12000.00', diff: '0.00', net: '0.00', status: 'REV_GENERATED', diffType: '无差异', voucher: 'SYS-202611-000121' },
  { bizNo: 'PAY20261112006', date: '2026-11-12', event: 'EVT_PAY', bizAmount: '66.80', voucherDebit: '0.00', voucherCredit: '0.00', diff: '66.80', net: '0.00', status: 'NEW', diffType: '缺少凭证', voucher: '' },
  { bizNo: 'RFD20261112001', date: '2026-11-12', event: 'EVT_RFD', bizAmount: '500.00', voucherDebit: '500.00', voucherCredit: '500.00', diff: '0.00', net: '500.00', status: 'GENERATED', diffType: '无差异', voucher: 'SYS-202611-000129' },
  { bizNo: 'MAN-000012', date: '2026-11-12', event: '财务自录', bizAmount: '8500.00', voucherDebit: '8500.00', voucherCredit: '8500.00', diff: '0.00', net: '8500.00', status: 'PENDING', diffType: '未复核', voucher: 'MAN-202611-000012' },
]

export const closeChecks = [
  { id: 'CC-202611-002', period: '2026-11', status: 'HAS_EXCEPTION', time: '2026-11-12 11:00:00', items: [
    { type: '生成失败', count: 3, desc: '目标记录 GENERATED_ERROR（含 TR-88014）', link: '事件账务' },
    { type: '未复核手工凭证', count: 1, desc: 'MAN-202611-000012 待复核', link: '凭证分录' },
    { type: '接口验证失败', count: 4, desc: 'PAY_ORDER 接口 4 条验证失败', link: '导入数据查看' },
  ] },
  { id: 'CC-202611-001', period: '2026-11', status: 'HAS_EXCEPTION', time: '2026-11-12 09:00:00', items: [
    { type: '生成失败', count: 4, desc: '目标记录 GENERATED_ERROR', link: '事件账务' },
    { type: '未复核手工凭证', count: 2, desc: '2 张手工凭证待复核', link: '凭证分录' },
  ] },
  { id: 'CC-202610-003', period: '2026-10', status: 'CHECK_PASSED', time: '2026-10-31 18:00:00', items: [] },
]

export const scheduledJobs = [
  { code: 'JOB_PAY_DAILY', name: '支付事件日生成任务', type: '账务生成', cron: '0 30 6 * * ?', status: 'ENABLED', lastRun: '2026-11-12 06:30:00', lastStatus: 'SUCCEEDED' },
  { code: 'JOB_RFD_DAILY', name: '退款事件日生成任务', type: '账务生成', cron: '0 0 22 * * ?', status: 'ENABLED', lastRun: '2026-11-11 22:00:00', lastStatus: 'SUCCEEDED' },
  { code: 'JOB_RECON_HOURLY', name: '业财对账小时任务', type: '对账核对', cron: '0 0 * * * ?', status: 'ENABLED', lastRun: '2026-11-12 11:00:00', lastStatus: 'SUCCEEDED' },
  { code: 'JOB_CLEAN_MONTHLY', name: '原始报文月度清理', type: '数据清理', cron: '0 0 3 1 * ?', status: 'DISABLED', lastRun: '2026-11-01 03:00:00', lastStatus: 'SUCCEEDED' },
]

export const jobRuns = [
  { id: 'JR-99213', job: 'JOB_RECON_HOURLY', start: '2026-11-12 11:00:00', duration: '42s', status: 'SUCCEEDED', note: '核对 6,214 条，差异 2 条' },
  { id: 'JR-99201', job: 'JOB_PAY_DAILY', start: '2026-11-12 06:30:00', duration: '3m12s', status: 'SUCCEEDED', note: '批次 AB-20261112-05，512/512 成功' },
  { id: 'JR-99187', job: 'JOB_RFD_DAILY', start: '2026-11-11 22:00:00', duration: '28s', status: 'SUCCEEDED', note: '批次 AB-20261111-12，85/85 成功' },
  { id: 'JR-99155', job: 'JOB_PAY_DAILY', start: '2026-11-11 06:30:00', duration: '4m05s', status: 'FAILED', note: '数据库锁等待超时，已自动重跑成功' },
  { id: 'JR-99120', job: 'JOB_CLEAN_MONTHLY', start: '2026-11-01 03:00:00', duration: '1m47s', status: 'SUCCEEDED', note: '清理 2025-10 前原始报文 182,300 条，留墓碑' },
]
