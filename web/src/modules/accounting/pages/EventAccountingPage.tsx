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
import EventRecordDrawer from '../components/EventRecordDrawer';

/**
 * 事件账务页（P4·12FE；P5-07 统一交互 N5；B3b-2 B 端列表模式接线）：ListToolbar（查询/重置/导出）+
 * DayRangePicker + useUrlQueryState 日模式——按事件 + 日期范围（默认整月、跨度最多 31 天）+
 * 状态/bizNo 过滤目标记录（筛选/排序进 URL search params、服务端分页）；重置清空条件并恢复整月默认；
 * 排序三态走 ADR-0010 白名单（accountingDate/bizNo/status/batchId，默认会计日期倒序）；
 * 列设置齿轮嵌操作列表头（fmp4-cols.target-records）；空态两态；固定可视区（fill + scroll.y 仅触发固定表头）；
 * remark 完整随行展示；导出与在线查询同一组筛选参数；行打开记录抽屉——处理历史、批次运行态
 * （走 StatusTag 字典）、原单穿透至接口行；冲销/回滚入口占位（创建/回滚经执行批，P4-06 已交付执行批页）。
 */
type RecordRow = components['schemas']['EventRecordListResponse'];

const EXTRA_KEYS = ['eventId', 'status', 'bizNo'] as const;

/** 排序白名单（契约 GET /api/v1/accounting-events/{eventId}/records，ADR-0010）：页面仅发送白名单键 */
const RECORD_SORT_FIELDS = new Set<string>(['accountingDate', 'bizNo', 'status', 'batchId']);

/** 排序字段（契约白名单子集） */
type RecordSortField = 'accountingDate' | 'bizNo' | 'status' | 'batchId';

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 列 key → 契约排序字段映射（列 dataIndex 为 snake_case，须显式对应白名单键） */
const SORT_FIELD_BY_COLUMN_KEY: Record<string, RecordSortField> = {
  accounting_date: 'accountingDate',
  biz_no: 'bizNo',
  accounting_status: 'status',
  batch_id: 'batchId',
};

/** 列设置元数据（《规范》§8.4）：主标识列（业务单号）与操作列不可隐藏；pageKey = target-records */
const TARGET_RECORD_COLUMN_META = [
  { key: 'biz_no', title: '业务单号', alwaysVisible: true },
  { key: 'accounting_date', title: '会计日期' },
  { key: 'accounting_status', title: '账务状态' },
  { key: 'reversal_status', title: '冲销状态' },
  { key: 'remark', title: 'remark（完整）' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function EventAccountingPage() {
  const { state, setConditions, setPagination, setSort, reset } = useUrlQueryState({ extraKeys: EXTRA_KEYS });
  const eventIdParam = state.extras.eventId ?? '';
  const eventId = /^\d+$/.test(eventIdParam) ? Number(eventIdParam) : undefined;
  const status = state.extras.status ?? '';
  const bizNo = state.extras.bizNo ?? '';
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortField = state.sortField && RECORD_SORT_FIELDS.has(state.sortField) ? (state.sortField as RecordSortField) : undefined;
  const sortOrder = sortField ? state.sortOrder ?? 'asc' : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.target-records，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('target-records', TARGET_RECORD_COLUMN_META);

  // 草稿态筛选：输入即时可编辑，点「查询」才落地进 URL（回到第 1 页）；事件选择仍即时落地
  const { drafts, setDraft, search } = useDraftFilters(EXTRA_KEYS, state.extras, (extras) => setConditions({ extras }), reset);

  const [detailRecordId, setDetailRecordId] = useState<number | undefined>(undefined);
  const { exporting, error: exportError, exportFile, clearError } = useExport();

  const eventsQuery = useQuery({
    queryKey: ['accountingEvents', 'event-accounting-options'],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseAccountingEventResponse']>('/api/v1/accounting-events', {
        query: { page: 1, pageSize: 200 },
      }),
    staleTime: 5 * 60_000,
  });

  const listQuery = useQuery({
    queryKey: ['eventRecords', eventId, state.dateFrom, state.dateTo, status, bizNo, state.page, state.pageSize, sortField, sortOrder],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseEventRecordListResponse']>(
        `/api/v1/accounting-events/${eventId}/records`,
        {
          query: { dateFrom: state.dateFrom, dateTo: state.dateTo, status: status || undefined, bizNo: bizNo || undefined, sortField, sortOrder, page: state.page, pageSize: state.pageSize },
        },
      ),
    enabled: eventId != null,
    placeholderData: keepPreviousData,
  });

  const handleSearch = () => {
    search({
      status: drafts.status || null,
      bizNo: (drafts.bizNo ?? '').trim() || null,
    });
  };

  const handleEventChange = (value?: number) => {
    setConditions({ extras: { eventId: value != null ? String(value) : null } });
  };

  // 导出参数 = 当前 URL 筛选条件（与列表查询同口径；后端先 COUNT 校验上限再流式写出）
  const handleExport = () => {
    if (eventId == null) return;
    const query = new URLSearchParams({ dateFrom: state.dateFrom, dateTo: state.dateTo });
    if (status) query.set('status', status);
    if (bizNo) query.set('bizNo', bizNo);
    void exportFile(`/api/v1/accounting-events/${eventId}/records/export?${query.toString()}`, '事件账务导出.xlsx');
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: RecordSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<RecordRow>['onChange'] = (pagination, filters, sorter) => {
    void pagination;
    void filters;
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→传 null 清两参；
    // 页码归 1 由 useUrlQueryState.setSort 内建（§8.7）
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field = active?.column?.key ? SORT_FIELD_BY_COLUMN_KEY[String(active.column.key)] : undefined;
    const order = active?.order === 'ascend' ? 'asc' : active?.order === 'descend' ? 'desc' : null;
    setSort(field ?? '', field && order ? order : null);
  };

  // 空态两态判定（§8.6）：status/bizNo 属业务筛选条件（eventId 为查询前提，page/pageSize/sortField 不算）
  const hasFilter = Boolean(status || bizNo);

  const columns: TableProps<RecordRow>['columns'] = [
    {
      title: '业务单号',
      dataIndex: 'biz_no',
      key: 'biz_no',
      width: 180,
      ...sortProps('bizNo'),
      // 主标识列（§8.4）：可跳记录详情 → 渲染为链接
      render: (v: string | null, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailRecordId(Number(row.id))}>
          {v ?? '—'}
        </Button>
      ),
    },
    { title: '会计日期', dataIndex: 'accounting_date', key: 'accounting_date', width: 110, ...sortProps('accountingDate') },
    {
      title: '账务状态',
      dataIndex: 'accounting_status',
      key: 'accounting_status',
      width: 110,
      align: 'center',
      ...sortProps('status'),
      render: (v: string) => <StatusTag status={v} />,
    },
    {
      title: '冲销状态',
      dataIndex: 'reversal_status',
      key: 'reversal_status',
      width: 100,
      align: 'center',
      render: (v: string | null) => <StatusTag status={v ?? ''} kind="reversal" />,
    },
    {
      title: 'remark（完整）',
      dataIndex: 'remark',
      key: 'remark',
      render: (v: string | null) => (
        <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
          {v == null ? '—' : v}
        </Typography.Paragraph>
      ),
    },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4）：偏好持久化 fmp4-cols.target-records
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={TARGET_RECORD_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      width: 110,
      // 操作列固定右侧（§8.4），配合 scroll.x；常规桌面宽度无横向滚动，主标识列不做 fixed:left
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction onClick={() => setDetailRecordId(Number(row.id))}>
            详情与历史
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="事件账务"
      description="按事件 + 日期范围（默认整月、跨度最多 31 天）+ 状态/业务单号过滤目标记录；remark 完整展示，处理历史与原单穿透见记录详情。"
      fill
    >
      <ListToolbar
        onSearch={handleSearch}
        // 重置口径（§8.3 D-R1）：useUrlQueryState.reset = 清空条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
        onReset={reset}
        onExport={handleExport}
        exportDisabled={eventId == null}
        loading={listQuery.isFetching}
        exporting={exporting}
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
        <DayRangePicker value={[state.dateFrom, state.dateTo]} onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })} />
        <Select
          aria-label="账务状态"
          allowClear
          placeholder="全部"
          style={{ width: 130 }}
          value={drafts.status || undefined}
          onChange={(v) => setDraft('status', v ?? '')}
          options={[
            { value: 'NEW', label: '待生成' },
            { value: 'GENERATED', label: '已记账' },
            { value: 'GENERATED_ERROR', label: '生成失败' },
            { value: 'REV_GENERATED', label: '已红冲' },
            { value: 'NO_POSTING', label: '无需记账' },
          ]}
        />
        <Input
          aria-label="业务单号"
          placeholder="精确匹配"
          allowClear
          style={{ width: 180 }}
          value={drafts.bizNo ?? ''}
          onChange={(e) => setDraft('bizNo', e.target.value)}
        />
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
      <Panel padded={eventId == null}>
        {eventId == null ? (
          <Typography.Text type="secondary">请先选择会计事件。</Typography.Text>
        ) : (
          <>
            <Table<RecordRow>
              size="small"
              rowKey={(row) => String(row.id)}
              columns={tableColumns}
              dataSource={listQuery.data?.list ?? []}
              loading={listQuery.isFetching}
              pagination={false}
              scroll={
                // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
                // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
                { x: 1100, y: 240 }
              }
              onChange={handleTableChange}
              locale={{
                // 空态两态（§8.6）：存在业务筛选条件且结果空 → no-result；无条件空 → no-data
                //（记录经执行批生成，页面无新建引导动作）
                emptyText: hasFilter ? (
                  <ListEmptyState type="no-result" onReset={reset} />
                ) : (
                  <ListEmptyState type="no-data" />
                ),
              }}
            />
            <ServerPagination page={state.page} pageSize={state.pageSize} total={listQuery.data?.total ?? 0} onChange={(page, pageSize) => setPagination({ page, pageSize })} />
          </>
        )}
      </Panel>

      <EventRecordDrawer
        eventId={eventId}
        recordId={detailRecordId}
        onClose={() => setDetailRecordId(undefined)}
      />
    </PageShell>
  );
}

export default EventAccountingPage;
