import { useQuery, keepPreviousData } from '@tanstack/react-query';
import { Button, Input, Select, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { httpClient } from '@/api/client';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import {
  DayRangePicker,
  ListEmptyState,
  ListToolbar,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useDraftFilters,
  useUrlQueryState,
} from '@/components/server-list';
import StatusTag from '@/components/StatusTag';
import { useExport } from '@/components/export/useExport';
import type { components } from '@/api/schema.d.ts';
import VoucherDetailDrawer from '@/components/VoucherDetailDrawer';

/**
 * 凭证列表页（P4·12FE，概要设计 §6.6 查询口径；P5-07 统一交互 N5；B3b-2 B 端列表模式接线）：
 * ListToolbar（查询/重置/导出 + 低频条件折叠）+ DayRangePicker + useUrlQueryState 日模式——
 * 凭证号/日期范围（默认整月、跨度最多 31 天）/来源/凭证种类/三态筛选（条件与排序进 URL search params、
 * 服务端分页）；排序三态走 ADR-0010 白名单（voucherNo/accountingDate/sourceType/reviewStatus/
 * effectiveStatus/entryKind，默认会计日期倒序）；列设置齿轮嵌操作列表头（fmp4-cols.vouchers）；
 * 空态两态；固定可视区（fill + scroll.y 仅触发固定表头）；重置清空条件并恢复整月默认；
 * 导出与在线查询同一组筛选参数；凭证号后端为精确等值匹配；行打开分录明细抽屉——冲销双向穿透、
 * 复核/驳回操作（手工凭证 PENDING）、红冲/回滚状态中性灰、负数金额红字。
 */
type VoucherRow = components['schemas']['VoucherListResponse'];

const EXTRA_KEYS = ['voucherNo', 'sourceType', 'entryKind', 'reviewStatus', 'effectiveStatus'] as const;

/** 排序白名单（契约 GET /api/v1/vouchers，ADR-0010）：页面仅发送白名单键 */
const VOUCHER_SORT_FIELDS = new Set<string>([
  'voucherNo',
  'accountingDate',
  'sourceType',
  'reviewStatus',
  'effectiveStatus',
  'entryKind',
]);

/** 排序字段（契约白名单子集） */
type VoucherSortField =
  | 'voucherNo'
  | 'accountingDate'
  | 'sourceType'
  | 'reviewStatus'
  | 'effectiveStatus'
  | 'entryKind';

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 列 key → 契约排序字段映射（列 dataIndex 为 snake_case，须显式对应白名单键） */
const SORT_FIELD_BY_COLUMN_KEY: Record<string, VoucherSortField> = {
  voucher_no: 'voucherNo',
  accounting_date: 'accountingDate',
  source_type: 'sourceType',
  review_status: 'reviewStatus',
  effective_status: 'effectiveStatus',
  entry_kind: 'entryKind',
};

/** 列设置元数据（《规范》§8.4）：主标识列（凭证号）与操作列不可隐藏；pageKey = vouchers */
const VOUCHER_COLUMN_META = [
  { key: 'voucher_no', title: '凭证号', alwaysVisible: true },
  { key: 'accounting_date', title: '会计日期' },
  { key: 'source_type', title: '来源' },
  { key: 'entry_kind', title: '种类' },
  { key: 'review_status', title: '复核状态' },
  { key: 'effective_status', title: '生效状态' },
  { key: 'reversal_status', title: '冲销状态' },
  { key: 'summary', title: '摘要' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function VoucherListPage() {
  const { state, setConditions, setPagination, setSort, reset } = useUrlQueryState({ extraKeys: EXTRA_KEYS });
  const voucherNo = state.extras.voucherNo ?? '';
  const sourceType = state.extras.sourceType ?? '';
  const entryKind = state.extras.entryKind ?? '';
  const reviewStatus = state.extras.reviewStatus ?? '';
  const effectiveStatus = state.extras.effectiveStatus ?? '';
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortField =
    state.sortField && VOUCHER_SORT_FIELDS.has(state.sortField) ? (state.sortField as VoucherSortField) : undefined;
  const sortOrder = sortField ? state.sortOrder ?? 'asc' : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.vouchers，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('vouchers', VOUCHER_COLUMN_META);

  // 草稿态筛选：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）
  const { drafts, setDraft, search } = useDraftFilters(EXTRA_KEYS, state.extras, (extras) => setConditions({ extras }), reset);

  const [detailId, setDetailId] = useState<number | undefined>(undefined);
  const { exporting, error: exportError, exportFile, clearError } = useExport();

  const listQuery = useQuery({
    queryKey: ['vouchers', voucherNo, state.dateFrom, state.dateTo, sourceType, entryKind, reviewStatus, effectiveStatus, state.page, state.pageSize, sortField, sortOrder],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseVoucherListResponse']>('/api/v1/vouchers', {
        query: {
          voucherNo: voucherNo || undefined,
          dateFrom: state.dateFrom,
          dateTo: state.dateTo,
          sourceType: sourceType || undefined,
          entryKind: entryKind || undefined,
          reviewStatus: reviewStatus || undefined,
          effectiveStatus: effectiveStatus || undefined,
          sortField,
          sortOrder,
          page: state.page,
          pageSize: state.pageSize,
        },
      }),
    placeholderData: keepPreviousData,
  });

  const handleSearch = () => {
    search({
      voucherNo: (drafts.voucherNo ?? '').trim() || null,
      sourceType: drafts.sourceType || null,
      entryKind: drafts.entryKind || null,
      reviewStatus: drafts.reviewStatus || null,
      effectiveStatus: drafts.effectiveStatus || null,
    });
  };

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先 COUNT 校验上限再流式写出）
  const handleExport = () => {
    const query = new URLSearchParams({ dateFrom: state.dateFrom, dateTo: state.dateTo });
    if (voucherNo) query.set('voucherNo', voucherNo);
    if (sourceType) query.set('sourceType', sourceType);
    if (entryKind) query.set('entryKind', entryKind);
    if (reviewStatus) query.set('reviewStatus', reviewStatus);
    if (effectiveStatus) query.set('effectiveStatus', effectiveStatus);
    void exportFile(`/api/v1/vouchers/export?${query.toString()}`, '凭证列表导出.xlsx');
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: VoucherSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<VoucherRow>['onChange'] = (pagination, filters, sorter) => {
    void pagination;
    void filters;
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→传 null 清两参；
    // 页码归 1 由 useUrlQueryState.setSort 内建（§8.7）
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field = active?.column?.key ? SORT_FIELD_BY_COLUMN_KEY[String(active.column.key)] : undefined;
    const order = active?.order === 'ascend' ? 'asc' : active?.order === 'descend' ? 'desc' : null;
    setSort(field ?? '', field && order ? order : null);
  };

  // 空态两态判定（§8.6）：五个业务筛选条件任一存在（page/pageSize/sortField 不算）
  const hasFilter = Boolean(voucherNo || sourceType || entryKind || reviewStatus || effectiveStatus);

  const columns: TableProps<VoucherRow>['columns'] = [
    {
      title: '凭证号',
      dataIndex: 'voucher_no',
      key: 'voucher_no',
      width: 200,
      ...sortProps('voucherNo'),
      // 主标识列（§8.4）：渲染为链接跳详情；编码类附一键复制（§8.4，copyable 只复制凭证号本身）
      render: (_, row) => (
        <Typography.Text copyable={{ text: row.voucher_no ?? '' }} style={{ display: 'inline-flex', alignItems: 'center' }}>
          <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailId(Number(row.id))}>
            {row.voucher_no ?? '—'}
          </Button>
        </Typography.Text>
      ),
    },
    { title: '会计日期', dataIndex: 'accounting_date', key: 'accounting_date', width: 110, ...sortProps('accountingDate') },
    {
      title: '来源',
      dataIndex: 'source_type',
      key: 'source_type',
      width: 100,
      align: 'center',
      ...sortProps('sourceType'),
      render: (v: string) => <StatusTag status={v} />,
    },
    {
      title: '种类',
      dataIndex: 'entry_kind',
      key: 'entry_kind',
      width: 100,
      align: 'center',
      ...sortProps('entryKind'),
      render: (v: string) => <StatusTag status={v} />,
    },
    {
      title: '复核状态',
      dataIndex: 'review_status',
      key: 'review_status',
      width: 110,
      align: 'center',
      ...sortProps('reviewStatus'),
      render: (v: string) => <StatusTag status={v} kind="review" />,
    },
    {
      title: '生效状态',
      dataIndex: 'effective_status',
      key: 'effective_status',
      width: 100,
      align: 'center',
      ...sortProps('effectiveStatus'),
      render: (v: string) => <StatusTag status={v} />,
    },
    {
      title: '冲销状态',
      dataIndex: 'reversal_status',
      key: 'reversal_status',
      width: 100,
      align: 'center',
      render: (v: string) => <StatusTag status={v} kind="reversal" />,
    },
    {
      title: '摘要',
      dataIndex: 'summary',
      key: 'summary',
      // 长文本单行截断 + 悬浮 Tooltip（§8.4）：Typography.Text ellipsis 取代裸 column.ellipsis
      render: (v: string | null | undefined) =>
        v ? (
          <Typography.Text ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {v}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4）：偏好持久化 fmp4-cols.vouchers
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={VOUCHER_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      width: 100,
      // 操作列固定右侧（§8.4），配合 scroll.x；常规桌面宽度无横向滚动，主标识列不做 fixed:left
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction onClick={() => setDetailId(Number(row.id))}>
            分录明细
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="凭证查询"
      description="凭证号为精确匹配；查询日期跨度最多 31 天（§4.2）。红冲/回滚状态为中性灰展示，红冲行金额为负数（红色）。"
      fill
    >
      {/* 筛选控件 ≥6 启用折叠（§8.3）：凭证号与期间高频常显，来源/种类/三态收进「展开筛选」 */}
      <ListToolbar
        onSearch={handleSearch}
        // 重置口径（§8.3 D-R1）：useUrlQueryState.reset = 清空条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
        onReset={reset}
        onExport={handleExport}
        loading={listQuery.isFetching}
        exporting={exporting}
        advanced={
          <>
            <Select
              aria-label="来源"
              allowClear
              placeholder="全部"
              style={{ width: 110 }}
              value={drafts.sourceType || undefined}
              onChange={(v) => setDraft('sourceType', v ?? '')}
              options={[{ value: 'SYSTEM', label: '系统凭证' }, { value: 'MANUAL', label: '手工凭证' }]}
            />
            <Select
              aria-label="种类"
              allowClear
              placeholder="全部"
              style={{ width: 110 }}
              value={drafts.entryKind || undefined}
              onChange={(v) => setDraft('entryKind', v ?? '')}
              options={[{ value: 'NORMAL', label: '普通' }, { value: 'REVERSAL', label: '红冲凭证' }]}
            />
            <Select
              aria-label="复核状态"
              allowClear
              placeholder="全部"
              style={{ width: 120 }}
              value={drafts.reviewStatus || undefined}
              onChange={(v) => setDraft('reviewStatus', v ?? '')}
              options={[
                { value: 'NOT_REQUIRED', label: '无需复核' },
                { value: 'PENDING', label: '待复核' },
                { value: 'APPROVED', label: '已复核' },
                { value: 'REJECTED', label: '已驳回' },
              ]}
            />
            <Select
              aria-label="生效状态"
              allowClear
              placeholder="全部"
              style={{ width: 110 }}
              value={drafts.effectiveStatus || undefined}
              onChange={(v) => setDraft('effectiveStatus', v ?? '')}
              options={[
                { value: 'INACTIVE', label: '未生效' },
                { value: 'EFFECTIVE', label: '已生效' },
              ]}
            />
          </>
        }
      >
        <Input
          aria-label="凭证号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={drafts.voucherNo ?? ''}
          onChange={(e) => setDraft('voucherNo', e.target.value)}
        />
        <DayRangePicker value={[state.dateFrom, state.dateTo]} onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })} />
      </ListToolbar>
      {exportError && (
        <div style={{ marginBottom: 8 }}>
          <ErrorAlert
            code={exportError.code}
            message={exportError.message}
            details={exportError.details ?? undefined}
            traceId={exportError.traceId ?? undefined}
            closable
            onClose={clearError}
          />
        </div>
      )}
      <Panel>
        <Table<VoucherRow>
          size="small"
          rowKey={(row) => String(row.id)}
          columns={tableColumns}
          dataSource={listQuery.data?.list ?? []}
          loading={listQuery.isFetching}
          pagination={false}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1200, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：存在业务筛选条件且结果空 → no-result；无条件空 → no-data
            //（手工凭证入口在全局导航，页内无新建引导动作）
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={reset} />
            ) : (
              <ListEmptyState type="no-data" />
            ),
          }}
        />
        <ServerPagination page={state.page} pageSize={state.pageSize} total={listQuery.data?.total ?? 0} onChange={(page, pageSize) => setPagination({ page, pageSize })} />
      </Panel>

      <VoucherDetailDrawer
        voucherId={detailId}
        onClose={() => setDetailId(undefined)}
        onOpenVoucher={(id) => setDetailId(id)}
      />
    </PageShell>
  );
}

export default VoucherListPage;
