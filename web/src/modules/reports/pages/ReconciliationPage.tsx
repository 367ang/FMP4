import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Card, Input, Select, Space, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema.d.ts';
import { pageReconciliation } from '@/api/reports';
import type { ReconciliationDiffItem, ReconciliationQuery, ReconciliationRow } from '@/api/reports';
import { ApiError } from '@/api/client';
import AmountText from '@/components/AmountText';
import ErrorAlert from '@/components/ErrorAlert';
import StatusTag from '@/components/StatusTag';
import { DayRangePicker, ListToolbar, ServerPagination, useUrlQueryState } from '@/components/server-list';

/**
 * 业财对账页（工单 12，概要设计 §9.2 / ADR-0008）：ListToolbar + DayRangePicker（≤31 天、
 * 默认当月）+ 会计事件下拉（复用会计事件列表端点）+ bizNo/diffType/currency 筛选；
 * 条件进 URL search params、服务端分页；行 = 事件来源范围内目标记录（锚点）+ 手工凭证
 * 「财务自录」来源域行。列：业务单号/会计日期/状态（StatusTag 中文）/冲销状态/正向凭证号/
 * 锚点值/账务值/净额（金额右对齐仅格式化）/差异类型（多个 Tag，AMOUNT_RULE_UNSUPPORTED
 * 用中性灰提示色）/备注；差异行高亮；错误 ErrorAlert 含 traceId。
 * 跳 A 业务值列、双向穿透与导出归工单 13。
 */

/** 差异类型中文文案（颜色不在此映射——由后端 advisory 标志单源决定：提示项中性灰、阻断差异红色） */
const DIFF_TYPE_LABEL: Record<string, string> = {
  TARGET_VOUCHER_MISMATCH: '目标与凭证金额不一致',
  AMOUNT_RULE_UNSUPPORTED: '无法沿配置比对',
  MISSING_VOUCHER: '缺凭证',
  DUPLICATE_VOUCHER: '重复有效凭证',
  REVERSAL_LINK_MISSING: '红冲互链缺失',
  CURRENCY_MISMATCH: '币种不一致',
  UNBALANCED: '借贷不平',
};

const DIFF_TYPE_OPTIONS = Object.entries(DIFF_TYPE_LABEL).map(([value, label]) => ({
  value,
  label,
}));

/** 账务状态筛选（对账口径文案，与后端 STATUS_LABELS 一致；仅作用于锚点行） */
const STATUS_OPTIONS = [
  { value: 'NEW', label: '未生成' },
  { value: 'GENERATED', label: '已记账' },
  { value: 'GENERATED_ERROR', label: '生成失败' },
  { value: 'REV_GENERATED', label: '已红冲' },
];

const EXTRA_KEYS = ['eventId', 'bizNo', 'batchId', 'status', 'diffType', 'currency'] as const;

function ReconciliationPage() {
  const { state, setConditions, setPagination, reset } = useUrlQueryState({ extraKeys: EXTRA_KEYS });
  const eventIdParam = state.extras.eventId ?? '';
  const eventId = /^\d+$/.test(eventIdParam) ? Number(eventIdParam) : undefined;

  // 筛选草稿态：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）；事件选择仍即时落地
  const [draftBizNo, setDraftBizNo] = useState(state.extras.bizNo ?? '');
  const [draftBatchId, setDraftBatchId] = useState(state.extras.batchId ?? '');
  const [draftStatus, setDraftStatus] = useState(state.extras.status ?? '');
  const [draftDiffType, setDraftDiffType] = useState(state.extras.diffType ?? '');
  const [draftCurrency, setDraftCurrency] = useState(state.extras.currency ?? '');
  useEffect(() => {
    setDraftBizNo(state.extras.bizNo ?? '');
    setDraftBatchId(state.extras.batchId ?? '');
    setDraftStatus(state.extras.status ?? '');
    setDraftDiffType(state.extras.diffType ?? '');
    setDraftCurrency(state.extras.currency ?? '');
  }, [state.extras.bizNo, state.extras.batchId, state.extras.status, state.extras.diffType, state.extras.currency]);

  // 会计事件下拉（复用会计事件列表端点）
  const eventsQuery = useQuery({
    queryKey: ['accountingEvents', 'reconciliation-options'],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseAccountingEventResponse']>('/api/v1/accounting-events', {
        query: { page: 1, pageSize: 200 },
      }),
    staleTime: 5 * 60_000,
  });

  const listQuery = useQuery({
    queryKey: [
      'reports.reconciliation',
      eventId,
      state.dateFrom,
      state.dateTo,
      state.extras.bizNo,
      state.extras.batchId,
      state.extras.status,
      state.extras.diffType,
      state.extras.currency,
      state.page,
      state.pageSize,
    ],
    queryFn: () =>
      pageReconciliation({
        eventId: eventId as number,
        dateFrom: state.dateFrom,
        dateTo: state.dateTo,
        bizNo: state.extras.bizNo || undefined,
        batchId: /^\d+$/.test(state.extras.batchId ?? '') ? Number(state.extras.batchId) : undefined,
        status: (state.extras.status || undefined) as ReconciliationQuery['status'],
        diffType: state.extras.diffType || undefined,
        currency: state.extras.currency || undefined,
        page: state.page,
        pageSize: state.pageSize,
      }),
    enabled: eventId != null,
    placeholderData: keepPreviousData,
  });

  const handleSearch = () => {
    setConditions({
      extras: {
        eventId: state.extras.eventId ?? null,
        bizNo: draftBizNo.trim() || null,
        batchId: /^\d+$/.test(draftBatchId.trim()) ? draftBatchId.trim() : null,
        status: draftStatus || null,
        diffType: draftDiffType || null,
        currency: draftCurrency.trim() || null,
      },
    });
  };

  const handleEventChange = (value?: number) => {
    setConditions({ extras: { eventId: value != null ? String(value) : null } });
  };

  const error = listQuery.error instanceof ApiError ? listQuery.error : undefined;
  const rows = listQuery.data?.list ?? [];

  const columns: TableProps<ReconciliationRow>['columns'] = [
    {
      title: '业务单号',
      dataIndex: 'bizNo',
      key: 'bizNo',
      width: 180,
      render: (_, row) =>
        row.manualVoucher ? (
          <Space size={4} wrap>
            <Tag color="default" style={{ borderRadius: 999 }}>财务自录</Tag>
            <Typography.Text type="secondary">{row.voucherNo ?? '—'}</Typography.Text>
          </Space>
        ) : (
          (row.bizNo ?? '—')
        ),
    },
    {
      title: '会计日期',
      dataIndex: 'accountingDate',
      key: 'accountingDate',
      width: 110,
      render: (v: string | null) => v ?? '—',
    },
    {
      title: '状态',
      key: 'status',
      width: 110,
      render: (_, row) => (
        <Space size={4} wrap>
          {/* 后端 accountingStatusLabel 与概要设计 §9.2-4 对账口径逐字一致（NEW→未生成、
              生成失败、已红冲；财务自录），未收录编码回显 StatusTag 字典 */}
          {row.accountingStatusLabel ?? <StatusTag status={row.accountingStatus ?? ''} />}
          {row.rolledBack ? <Tag color="default" style={{ borderRadius: 999 }}>已回滚</Tag> : null}
        </Space>
      ),
    },
    {
      title: '冲销状态',
      dataIndex: 'reversalStatus',
      key: 'reversalStatus',
      width: 90,
      render: (v: string | null) => <StatusTag status={v ?? ''} kind="reversal" />,
    },
    {
      title: '正向凭证号',
      dataIndex: 'voucherNo',
      key: 'voucherNo',
      width: 180,
      render: (v: string | null) => v ?? '—',
    },
    {
      title: '锚点值',
      dataIndex: 'anchorValue',
      key: 'anchorValue',
      align: 'right',
      width: 120,
      render: (v: string | null) => <AmountText value={v} />,
    },
    {
      title: '账务值',
      dataIndex: 'voucherValue',
      key: 'voucherValue',
      align: 'right',
      width: 120,
      render: (v: string | null) => <AmountText value={v} />,
    },
    {
      title: '净额',
      dataIndex: 'netAmount',
      key: 'netAmount',
      align: 'right',
      width: 120,
      render: (v: string | null) => <AmountText value={v} />,
    },
    {
      title: '差异类型',
      dataIndex: 'diffTypes',
      key: 'diffTypes',
      render: (diffTypes: ReconciliationDiffItem[] | undefined) => (
        <Space size={4} wrap>
          {(diffTypes ?? []).map((item) => (
            <Tag key={item.type ?? ''} color={item.advisory ? 'default' : 'error'} style={{ borderRadius: 999 }}>
              {DIFF_TYPE_LABEL[item.type ?? ''] ?? item.type}
            </Tag>
          ))}
          {diffTypes == null || diffTypes.length === 0 ? <Typography.Text type="secondary">—</Typography.Text> : null}
        </Space>
      ),
    },
    {
      title: '录入人 / 复核状态',
      key: 'manualMeta',
      width: 170,
      render: (_, row) =>
        row.manualVoucher ? (
          <Space size={4} wrap>
            <Typography.Text type="secondary">{row.createdBy ?? '—'}</Typography.Text>
            <StatusTag status={row.reviewStatus ?? ''} kind="review" />
          </Space>
        ) : null,
    },
    {
      title: '备注',
      dataIndex: 'remark',
      key: 'remark',
      render: (v: string | null) => (
        <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
          {v == null ? '—' : v}
        </Typography.Paragraph>
      ),
    },
  ];

  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        业财对账
      </Typography.Title>
      <ListToolbar onSearch={handleSearch} onReset={reset} loading={listQuery.isFetching}>
        <Select
          showSearch
          optionFilterProp="label"
          placeholder="选择会计事件"
          style={{ width: 240 }}
          value={eventId}
          loading={eventsQuery.isLoading}
          onChange={handleEventChange}
          options={(eventsQuery.data?.list ?? []).map((event) => ({
            value: event.id as number,
            label: `${event.code ?? ''} ${event.name ?? ''}`,
          }))}
        />
        <DayRangePicker
          value={[state.dateFrom, state.dateTo]}
          onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })}
        />
        <Input
          aria-label="业务单号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={draftBizNo}
          onChange={(e) => setDraftBizNo(e.target.value)}
        />
        <Input
          aria-label="批次 ID"
          placeholder="批次 ID"
          allowClear
          style={{ width: 120 }}
          value={draftBatchId}
          onChange={(e) => setDraftBatchId(e.target.value)}
        />
        <Select
          aria-label="账务状态筛选"
          allowClear
          placeholder="全部状态"
          style={{ width: 130 }}
          value={draftStatus || undefined}
          onChange={(v) => setDraftStatus(v ?? '')}
          options={STATUS_OPTIONS}
        />
        <Select
          aria-label="差异类型筛选"
          allowClear
          placeholder="全部差异类型"
          style={{ width: 180 }}
          value={draftDiffType || undefined}
          onChange={(v) => setDraftDiffType(v ?? '')}
          options={DIFF_TYPE_OPTIONS}
        />
        <Input
          aria-label="币种"
          placeholder="币种"
          allowClear
          style={{ width: 100 }}
          value={draftCurrency}
          onChange={(e) => setDraftCurrency(e.target.value)}
        />
      </ListToolbar>
      <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
        行 = 所选事件来源范围内的目标记录（锚点）+ 范围内手工凭证（财务自录）；跳 B 沿冻结快照比对
        目标列值与分录金额；日期范围最多 31 天；业务值列（跳 A）与穿透、导出随后续工单交付。
      </Typography.Paragraph>
      {error ? (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert code={error.code} message={error.message} traceId={error.traceId ?? undefined} />
        </div>
      ) : null}
      <Table<ReconciliationRow>
        size="small"
        rowKey={(row) => (row.targetRecordId != null ? `T${row.targetRecordId}` : `V${row.voucherNo}`)}
        columns={columns}
        dataSource={rows}
        loading={listQuery.isFetching}
        pagination={false}
        locale={{ emptyText: eventId == null ? '请先选择会计事件' : '暂无数据' }}
        rowClassName={(row) =>
          (row.diffTypes ?? []).some((item) => !item.advisory) ? 'fmp4-diff-row' : ''
        }
      />
      <ServerPagination
        page={state.page}
        pageSize={state.pageSize}
        total={listQuery.data?.total ?? 0}
        onChange={(page, pageSize) => setPagination({ page, pageSize })}
      />
    </Card>
  );
}

export default ReconciliationPage;
