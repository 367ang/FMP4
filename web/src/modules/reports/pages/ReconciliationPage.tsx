import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Input, Select, Space, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema.d.ts';
import { pageReconciliation } from '@/api/reports';
import type { ReconciliationDiffItem, ReconciliationQuery, ReconciliationRow } from '@/api/reports';
import { ApiError } from '@/api/client';
import AmountText from '@/components/AmountText';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag from '@/components/StatusTag';
import {
  DayRangePicker,
  ListEmptyState,
  ListToolbar,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useUrlQueryState,
} from '@/components/server-list';
import { useExport } from '@/components/export/useExport';
import ReconciliationRowDrawer from '../components/ReconciliationRowDrawer';

/**
 * 业财对账页（工单 12 + 13，概要设计 §9.2 / ADR-0008；B3b-2 B 端列表模式接线）：ListToolbar
 * （低频条件折叠）+ DayRangePicker（≤31 天、默认当月）+ 会计事件下拉（复用会计事件列表端点）+
 * bizNo/batchId/status/diffType/currency 筛选；条件进 URL search params、服务端分页；行 = 事件
 * 来源范围内目标记录（锚点）+ 手工凭证「财务自录」来源域行。列：业务单号/会计日期/状态
 * （StatusTag 中文）/冲销状态/正向凭证号/业务值（跳 A）/锚点值/账务值/差额（业务值 − 账务值，
 * 负数红字）/净额/差异类型（多个 Tag，提示项按后端 advisory 标志渲染中性灰）/备注；差异行高亮；
 * 行点击打开对账行详情抽屉（双向穿透：查看凭证 VoucherDetailDrawer、查看原始单据接口行）；
 * 导出按钮接 useExport（参数 = 当前筛选，与列表同口径）。错误 ErrorAlert 含 traceId。
 * 排序不适用（报表默认序即业务序，契约未扩展，见任务 B3b-2 口径）；列设置齿轮嵌操作列表头
 * （fmp4-cols.reconciliation）；空态两态；固定可视区（fill + scroll.y 仅触发固定表头）。
 */

/** 差异类型中文文案（颜色不在此映射——由后端 advisory 标志单源决定：提示项中性灰、阻断差异红色） */
const DIFF_TYPE_LABEL: Record<string, string> = {
  TARGET_VOUCHER_MISMATCH: '目标与凭证金额不一致',
  IFACE_TARGET_MISMATCH: '业务值与目标列不一致',
  AMOUNT_RULE_UNSUPPORTED: '无法沿配置比对',
  SAME_PERIOD_REVERSAL_PAIR: '同期红冲对',
  NO_SOURCE_HISTORY: '无来源历史',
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

/** 列设置元数据（《规范》§8.4）：主标识列（业务单号）与操作列不可隐藏；pageKey = reconciliation */
const RECONCILIATION_COLUMN_META = [
  { key: 'bizNo', title: '业务单号', alwaysVisible: true },
  { key: 'accountingDate', title: '会计日期' },
  { key: 'status', title: '状态' },
  { key: 'reversalStatus', title: '冲销状态' },
  { key: 'voucherNo', title: '正向凭证号' },
  { key: 'businessValue', title: '业务值' },
  { key: 'anchorValue', title: '锚点值' },
  { key: 'voucherValue', title: '账务值' },
  { key: 'varianceAmount', title: '差额' },
  { key: 'netAmount', title: '净额' },
  { key: 'diffTypes', title: '差异类型' },
  { key: 'manualMeta', title: '录入人 / 复核状态' },
  { key: 'remark', title: '备注' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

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
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.reconciliation，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('reconciliation', RECONCILIATION_COLUMN_META);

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

  const { exporting, error: exportError, exportFile, clearError: clearExportError } = useExport();

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先校验行数上限再流式写出）
  const handleExport = () => {
    if (eventId == null) return;
    const query = new URLSearchParams({
      eventId: String(eventId),
      dateFrom: state.dateFrom ?? '',
      dateTo: state.dateTo ?? '',
    });
    if (state.extras.bizNo) query.set('bizNo', state.extras.bizNo);
    if (state.extras.batchId) query.set('batchId', state.extras.batchId);
    if (state.extras.status) query.set('status', state.extras.status);
    if (state.extras.diffType) query.set('diffType', state.extras.diffType);
    if (state.extras.currency) query.set('currency', state.extras.currency);
    void exportFile(`/api/v1/reports/reconciliation/export?${query.toString()}`, '业财对账导出.xlsx');
  };

  // 对账行详情抽屉（双向穿透入口）
  const [detailRow, setDetailRow] = useState<ReconciliationRow | undefined>(undefined);

  const error = listQuery.error instanceof ApiError ? listQuery.error : undefined;
  const rows = listQuery.data?.list ?? [];

  // 空态两态判定（§8.6）：bizNo/batchId/status/diffType/currency 属筛选条件（eventId 为查询前提，page/pageSize 不算）
  const hasFilter = Boolean(
    state.extras.bizNo || state.extras.batchId || state.extras.status || state.extras.diffType || state.extras.currency,
  );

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
          // 主标识列（§8.4）：编码类一键复制（§8.4）
          row.bizNo ? (
            <Typography.Text copyable={{ text: row.bizNo }}>{row.bizNo}</Typography.Text>
          ) : (
            '—'
          )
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
      align: 'center',
      render: (_, row) => (
        <Space size={4} wrap>
          {/* 后端 accountingStatusLabel 与概要设计 §9.2-4 对账口径逐字一致（NEW→未生成、
              生成失败、已红冲；财务自录），未收录编码回显 StatusTag 字典 */}
          {row.accountingStatusLabel ?? <StatusTag status={row.accountingStatus ?? ''} />}
          {/* 回滚态走 StatusTag 字典（§7 唯一来源：ROLLED_BACK 中性灰），不再页内直写 Tag */}
          {row.rolledBack ? <StatusTag status="ROLLED_BACK" /> : null}
        </Space>
      ),
    },
    {
      title: '冲销状态',
      dataIndex: 'reversalStatus',
      key: 'reversalStatus',
      width: 90,
      align: 'center',
      render: (v: string | null) => <StatusTag status={v ?? ''} kind="reversal" />,
    },
    {
      title: '正向凭证号',
      dataIndex: 'voucherNo',
      key: 'voucherNo',
      width: 180,
      // 编码类一键复制（§8.4）
      render: (v: string | null) => (v ? <Typography.Text copyable={{ text: v }}>{v}</Typography.Text> : '—'),
    },
    {
      title: '业务值',
      dataIndex: 'businessValue',
      key: 'businessValue',
      align: 'right',
      width: 120,
      render: (v: string | null) => <AmountText value={v} />,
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
      title: '差额',
      dataIndex: 'varianceAmount',
      key: 'varianceAmount',
      align: 'right',
      width: 120,
      // 差额 = 业务值 − 账务值（§9.2-2 四列口径，展示指标）；负数红字由 AmountText 承载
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
    {
      // 列设置齿轮置于操作列表头内居右（§8.4）：偏好持久化 fmp4-cols.reconciliation
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={RECONCILIATION_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      width: 90,
      // 操作列固定右侧（§8.4），配合 scroll.x；常规桌面宽度无横向滚动，主标识列不做 fixed:left
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction testId="row-detail-link" onClick={() => setDetailRow(row)}>
            详情
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="业财对账"
      description="行 = 所选事件来源范围内的目标记录（锚点）+ 范围内手工凭证（财务自录）；跳 A 沿数据规则冻结快照比对接口行值与目标列，跳 B 沿事件冻结快照比对目标列值与分录金额；差额 = 业务值 − 账务值；日期范围最多 31 天。"
      fill
    >
      <ListToolbar
        onSearch={handleSearch}
        // 重置口径（§8.3 D-R1）：useUrlQueryState.reset = 清空条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
        onReset={reset}
        loading={listQuery.isFetching}
        onExport={handleExport}
        exporting={exporting}
        exportDisabled={eventId == null}
        advanced={
          <>
            {/* 筛选控件 ≥6 启用折叠（§8.3）：事件/期间/业务单号/状态/差异类型常显，批次 ID/币种收进「展开筛选」 */}
            <Input
              aria-label="批次 ID"
              placeholder="批次 ID"
              allowClear
              style={{ width: 120 }}
              value={draftBatchId}
              onChange={(e) => setDraftBatchId(e.target.value)}
            />
            <Input
              aria-label="币种"
              placeholder="币种"
              allowClear
              style={{ width: 100 }}
              value={draftCurrency}
              onChange={(e) => setDraftCurrency(e.target.value)}
            />
          </>
        }
      >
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
      </ListToolbar>
      {error ? (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert code={error.code} message={error.message} traceId={error.traceId ?? undefined} />
        </div>
      ) : null}
      {exportError ? (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={exportError.code}
            message={exportError.message}
            traceId={exportError.traceId ?? undefined}
            closable
            onClose={clearExportError}
          />
        </div>
      ) : null}
      <Panel>
        <Table<ReconciliationRow>
          size="small"
          rowKey={(row) => (row.targetRecordId != null ? `T${row.targetRecordId}` : `V${row.voucherNo}`)}
          columns={tableColumns}
          dataSource={rows}
          loading={listQuery.isFetching}
          pagination={false}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1600, y: 240 }
          }
          locale={{
            // 空态两态（§8.6）：有筛选条件空 → no-result；无条件空 → no-data（只读报表无引导动作）；
            // 未选事件仍保留原提示（事件为查询前提，非筛选条件）
            emptyText: eventId == null ? '请先选择会计事件' : hasFilter ? (
              <ListEmptyState type="no-result" onReset={reset} />
            ) : (
              <ListEmptyState type="no-data" />
            ),
          }}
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
      </Panel>
      <ReconciliationRowDrawer row={detailRow} onClose={() => setDetailRow(undefined)} />
    </PageShell>
  );
}

export default ReconciliationPage;
