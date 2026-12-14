import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Input, Select, Table, Tabs, Tooltip, Typography, message } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { httpClient, toApiError } from '@/api/client';
import {
  fetchBatchStatus,
  rerunBatchJob,
  type BatchJobListPage,
  type BatchJobListRow,
  type JobRunPage,
  type JobRunRow,
} from '@/api/jobs';
import BatchStatusPoller from '@/components/BatchStatusPoller';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag from '@/components/StatusTag';
import { STATUS_DICTIONARY } from '@/components/StatusTag/statusDictionary';
import {
  DayRangePicker,
  ListEmptyState,
  ListToolbar,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useUrlQueryState,
} from '@/components/server-list';
import BatchDetailDrawer from '../components/BatchDetailDrawer';
import { JOB_TYPE_OPTIONS, formatDateTime } from '../jobCenterUtils';

/**
 * 运行日志与批次页（P5-10，BR-A5；B3b-2 B 端列表模式接线）：「批次」Tab——批次列表
 * （jobType/状态/四态统计/开始·完成时间，可按 jobType/status 筛选）+ 详情抽屉（params、item 统计、
 * 最近一次运行、错误信息）+「重跑」仅 INTERRUPTED/FAILED 可用（ConfirmDangerModal 二次确认展示
 * 影响范围，成功后轮询）；「运行日志」Tab——运行记录列表（worker/状态/时间/错误信息）。
 * 筛选/排序进 URL search params、服务端分页、默认当月；排序三态走 ADR-0010 白名单
 * （批次 jobType/status/createdAt、运行 batchId/status/createdAt，默认 id 倒序）；两表各自维护
 * 列设置（fmp4-cols.batch-jobs / fmp4-cols.job-runs）与空态两态；页级 Tabs 布局打断 fill flex 链，
 * 不接入固定可视区（scroll.y 仅触发固定表头）。
 */

/** 批次表排序白名单（契约 GET /api/v1/batch-jobs，ADR-0010） */
const BATCH_SORT_FIELDS = new Set<string>(['jobType', 'status', 'createdAt']);
/** 运行日志表排序白名单（契约 GET /api/v1/job-runs，ADR-0010） */
const RUN_SORT_FIELDS = new Set<string>(['batchId', 'status', 'createdAt']);

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 批次表列设置元数据（§8.4）：主标识列（批次 ID）与操作列不可隐藏；pageKey = batch-jobs */
const BATCH_COLUMN_META = [
  { key: 'id', title: '批次 ID', alwaysVisible: true },
  { key: 'jobType', title: '任务类型' },
  { key: 'status', title: '状态' },
  { key: 'itemStatistics', title: 'item 统计' },
  { key: 'retryCount', title: '重跑次数' },
  { key: 'errorMessage', title: '错误信息' },
  { key: 'startedAt', title: '开始时间' },
  { key: 'finishedAt', title: '完成时间' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

/** 运行日志表列设置元数据（§8.4）：主标识列（运行 ID）不可隐藏；pageKey = job-runs；表无操作列，齿轮置于末列表头 */
const RUN_COLUMN_META = [
  { key: 'id', title: '运行 ID', alwaysVisible: true },
  { key: 'batchId', title: '批次 ID' },
  { key: 'workerId', title: 'worker' },
  { key: 'status', title: '状态' },
  { key: 'startedAt', title: '开始时间' },
  { key: 'finishedAt', title: '结束时间' },
  { key: 'errorMessage', title: '错误信息' },
] as const;

/**
 * 批次列表（GET /api/v1/batch-jobs）：api/jobs 的 pageBatchJobs 包装未扩展排序参数（api 层只读边界），
 * 页面改经 httpClient 直连携带 sortField/sortOrder；类型仍取自契约生成。
 */
function fetchBatchJobs(params: {
  jobType?: string;
  status?: string;
  dateFrom?: string;
  dateTo?: string;
  page?: number;
  pageSize?: number;
  sortField?: string;
  sortOrder?: 'asc' | 'desc';
}): Promise<BatchJobListPage> {
  return httpClient.get<BatchJobListPage>('/api/v1/batch-jobs', { query: params });
}

/** 运行日志列表（GET /api/v1/job-runs）：同上，页面直连携带排序参数 */
function fetchJobRuns(params: {
  batchId?: number;
  status?: string;
  dateFrom?: string;
  dateTo?: string;
  page?: number;
  pageSize?: number;
  sortField?: string;
  sortOrder?: 'asc' | 'desc';
}): Promise<JobRunPage> {
  return httpClient.get<JobRunPage>('/api/v1/job-runs', { query: params });
}

/** 批次状态筛选候选（编码走 StatusTag 字典文案） */
const BATCH_STATUS_OPTIONS = ['PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'INTERRUPTED'].map((code) => ({
  value: code,
  label: code,
}));
/** 运行记录状态筛选候选 */
const RUN_STATUS_OPTIONS = ['RUNNING', 'SUCCEEDED', 'FAILED', 'INTERRUPTED'].map((code) => ({
  value: code,
  label: code,
}));

function statusOptionLabel(code: string): string {
  // 文案直接取 StatusTag 字典（工单 09b：批次态/运行态编码一致，不再自写映射），未命中回显原码
  return STATUS_DICTIONARY[code]?.label ?? code;
}

function BatchRunsPage() {
  // tab 与两套业务筛选共用一个 URL 状态（tab 切换回第 1 页）
  const { state, setConditions, setPagination, setSort, reset } = useUrlQueryState({
    extraKeys: ['tab', 'jobType', 'status', 'batchId', 'runStatus'],
  });
  const activeTab = state.extras.tab ?? 'batches';
  const jobType = state.extras.jobType;
  const batchStatus = state.extras.status;
  const runBatchIdRaw = state.extras.batchId;
  const runBatchId = runBatchIdRaw && /^\d+$/.test(runBatchIdRaw) ? Number(runBatchIdRaw) : undefined;
  const runStatus = state.extras.runStatus;
  // 排序状态进 URL（§8.3 / ADR-0010）：两 Tab 白名单不同，仅当前 Tab 白名单内的排序键生效
  //（另一 Tab 的残留键在请求侧忽略，避免跨端点非法字段 400）
  const activeSortFields = activeTab === 'batches' ? BATCH_SORT_FIELDS : RUN_SORT_FIELDS;
  const sortField = state.sortField && activeSortFields.has(state.sortField) ? state.sortField : undefined;
  const sortOrder = sortField ? state.sortOrder ?? 'asc' : undefined;
  // 列设置偏好（§8.4）：两表各自持久化 fmp4-cols.batch-jobs / fmp4-cols.job-runs
  const {
    hiddenKeys: batchHiddenKeys,
    toggleColumn: toggleBatchColumn,
    resetToDefault: resetBatchColumns,
  } = useColumnSettings('batch-jobs', BATCH_COLUMN_META);
  const {
    hiddenKeys: runHiddenKeys,
    toggleColumn: toggleRunColumn,
    resetToDefault: resetRunColumns,
  } = useColumnSettings('job-runs', RUN_COLUMN_META);

  const [detailBatchId, setDetailBatchId] = useState<number | null>(null);
  const [rerunFor, setRerunFor] = useState<BatchJobListRow | null>(null);
  /** 重跑返回的批次号（非空时展示轮询组件） */
  const [polledBatchId, setPolledBatchId] = useState<string | null>(null);
  /** 运行日志 Tab 的批次 ID 输入草稿（回车/失焦才写入 URL，避免逐键触发查询） */
  const [batchIdDraft, setBatchIdDraft] = useState(runBatchIdRaw ?? '');
  const [actionError, setActionError] = useState<ReturnType<typeof toApiError> | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const batchesQuery = useQuery({
    queryKey: ['batchJobs', jobType, batchStatus, state.dateFrom, state.dateTo, state.page, state.pageSize, sortField, sortOrder],
    queryFn: () =>
      fetchBatchJobs({
        jobType: jobType || undefined,
        status: batchStatus || undefined,
        dateFrom: state.dateFrom,
        dateTo: state.dateTo,
        sortField,
        sortOrder,
        page: state.page,
        pageSize: state.pageSize,
      }),
    placeholderData: keepPreviousData,
    enabled: activeTab === 'batches',
  });

  const runsQuery = useQuery({
    queryKey: ['jobRuns', runBatchId, runStatus, state.dateFrom, state.dateTo, state.page, state.pageSize, sortField, sortOrder],
    queryFn: () =>
      fetchJobRuns({
        batchId: runBatchId,
        status: runStatus || undefined,
        dateFrom: state.dateFrom,
        dateTo: state.dateTo,
        sortField,
        sortOrder,
        page: state.page,
        pageSize: state.pageSize,
      }),
    placeholderData: keepPreviousData,
    enabled: activeTab === 'runs',
  });

  // 重跑：仅 INTERRUPTED/FAILED 可触发（批次 CAS 回置，失败明细同事务回置，成功项幂等跳过）
  const rerunMutation = useMutation({
    mutationFn: (id: number) => rerunBatchJob(id),
    onSuccess: (batch) => {
      messageApi.success(`批次 #${batch.id ?? ''} 已重置回等待执行，开始轮询`, 3);
      setPolledBatchId(batch.id != null ? String(batch.id) : null);
      queryClient.invalidateQueries({ queryKey: ['batchJobs'] });
      queryClient.invalidateQueries({ queryKey: ['batchJobDetail'] });
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  const invalidateRunCaches = () => {
    queryClient.invalidateQueries({ queryKey: ['batchJobs'] });
    queryClient.invalidateQueries({ queryKey: ['jobRuns'] });
    queryClient.invalidateQueries({ queryKey: ['batchJobDetail'] });
  };

  /** 批次 ID 输入草稿写入 URL（空串视为清除）；非法数字不落地，保持原条件 */
  const applyBatchIdDraft = () => {
    const trimmed = batchIdDraft.trim();
    if (trimmed && !/^\d+$/.test(trimmed)) return;
    setConditions({ extras: { batchId: trimmed || null } });
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: string) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const batchColumns: TableProps<BatchJobListRow>['columns'] = [
    {
      title: '批次 ID',
      dataIndex: 'id',
      key: 'id',
      width: 100,
      // 主标识列（§8.4）：可跳批次详情 → 渲染为链接
      render: (v: number | undefined) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailBatchId(v ?? null)}>
          #{v}
        </Button>
      ),
    },
    {
      title: '任务类型',
      dataIndex: 'jobType',
      key: 'jobType',
      width: 200,
      ...sortProps('jobType'),
      render: (v: string | undefined) => <Typography.Text code>{v ?? '—'}</Typography.Text>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      align: 'center',
      ...sortProps('status'),
      render: (v: string | undefined) => <StatusTag status={v ?? ''} />,
    },
    {
      title: 'item 统计',
      key: 'itemStatistics',
      width: 220,
      render: (_, row) => (
        <span>
          成功 {row.itemStatistics?.succeeded ?? 0} · 失败 {row.itemStatistics?.failed ?? 0} · 跳过{' '}
          {row.itemStatistics?.skipped ?? 0} · 等待 {row.itemStatistics?.pending ?? 0}
        </span>
      ),
    },
    { title: '重跑次数', dataIndex: 'retryCount', key: 'retryCount', width: 90 },
    {
      // 错误信息摘要（工单 09b）：超长省略，Tooltip 显示全文
      title: '错误信息',
      dataIndex: 'errorMessage',
      key: 'errorMessage',
      ellipsis: { showTitle: false },
      render: (v: string | null | undefined) => (v ? <Tooltip title={v}>{v}</Tooltip> : '—'),
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      key: 'startedAt',
      width: 130,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '完成时间',
      dataIndex: 'finishedAt',
      key: 'finishedAt',
      width: 130,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4）：偏好持久化 fmp4-cols.batch-jobs
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={BATCH_COLUMN_META}
            hiddenKeys={batchHiddenKeys}
            onToggle={toggleBatchColumn}
            onResetToDefault={resetBatchColumns}
          />
        </span>
      ),
      key: 'actions',
      width: 130,
      // 操作列固定右侧（§8.4），配合 scroll.x；常规桌面宽度无横向滚动，主标识列不做 fixed:left
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction onClick={() => setDetailBatchId(row.id ?? null)}>
            详情
          </RowAction>
          {row.status === 'INTERRUPTED' || row.status === 'FAILED' ? (
            <RowAction
              tone="edit"
              disabled={rerunMutation.isPending}
              onClick={() => {
                setActionError(null);
                setRerunFor(row);
              }}
            >
              重跑
            </RowAction>
          ) : null}
        </RowActions>
      ),
    },
  ];

  const runColumns: TableProps<JobRunRow>['columns'] = [
    {
      title: '运行 ID',
      dataIndex: 'id',
      key: 'id',
      width: 100,
      render: (v: number | undefined) => <Typography.Text code>#{v}</Typography.Text>,
    },
    {
      title: '批次 ID',
      dataIndex: 'batchId',
      key: 'batchId',
      width: 100,
      ...sortProps('batchId'),
      // 编码类一键复制（§8.4）：copyable 只复制数字 ID 本身
      render: (v: number | undefined) => <Typography.Text copyable={{ text: v != null ? String(v) : '' }}>#{v}</Typography.Text>,
    },
    {
      title: 'worker',
      dataIndex: 'workerId',
      key: 'workerId',
      width: 180,
      ellipsis: true,
      render: (v: string | undefined) => <Typography.Text code>{v ?? '—'}</Typography.Text>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      align: 'center',
      ...sortProps('status'),
      render: (v: string | undefined) => <StatusTag status={v ?? ''} />,
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      key: 'startedAt',
      width: 130,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '结束时间',
      dataIndex: 'finishedAt',
      key: 'finishedAt',
      width: 130,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      // 运行日志表无操作列：列设置齿轮置于末列表头内居右（§8.4 骨架变体），偏好持久化 fmp4-cols.job-runs
      title: (
        <span className="fmp4-col-head-actions">
          错误信息
          <TableColumnSettings
            options={RUN_COLUMN_META}
            hiddenKeys={runHiddenKeys}
            onToggle={toggleRunColumn}
            onResetToDefault={resetRunColumns}
          />
        </span>
      ),
      dataIndex: 'errorMessage',
      key: 'errorMessage',
      ellipsis: true,
      render: (v: string | null | undefined) => v || '—',
    },
  ];

  /** 当前 Tab 的列表查询错误（工单 09b：归一化一次取变量，不重复调用） */
  const activeListError = activeTab === 'batches' ? batchesQuery.error : runsQuery.error;
  const activeListApiError = activeListError ? toApiError(activeListError) : null;

  /**
   * 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→传 null 清两参；
   * 页码归 1 由 setSort 内建（§8.7）。工厂形式按表注入白名单（两 Tab 白名单不同）。
   */
  const makeSortChangeHandler = <T extends object>(whitelist: ReadonlySet<string>): TableProps<T>['onChange'] =>
    (pagination, filters, sorter) => {
      void pagination;
      void filters;
      const active = Array.isArray(sorter) ? sorter[0] : sorter;
      const field =
        typeof active?.field === 'string' && whitelist.has(active.field) ? active.field : undefined;
      const order = active?.order === 'ascend' ? 'asc' : active?.order === 'descend' ? 'desc' : null;
      setSort(field ?? '', field && order ? order : null);
    };

  // 空态两态判定（§8.6）：批次 Tab 看 jobType/status，运行日志 Tab 看 batchId/runStatus（page/pageSize/sortField 不算）
  const batchesHasFilter = Boolean(jobType || batchStatus);
  const runsHasFilter = Boolean(runBatchIdRaw || runStatus);

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const batchTableColumns = batchColumns.filter((c) => !batchHiddenKeys.has(String(c.key)));
  const runTableColumns = runColumns.filter((c) => !runHiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="运行日志与批次"
      description="批次列表与运行日志；批次详情查看逐条结果，失败批次可重跑（已成功明细按 item_key 幂等跳过）。"
    >
      {messageContextHolder}
      {actionError && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={actionError.code}
            message={actionError.message}
            details={actionError.details ?? undefined}
            traceId={actionError.traceId ?? undefined}
            closable
            onClose={() => setActionError(null)}
          />
        </div>
      )}
      {/* 列表查询错误统一走 ErrorAlert（统一错误体含 traceId） */}
      {activeListApiError && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={activeListApiError.code}
            message={activeListApiError.message}
            traceId={activeListApiError.traceId ?? undefined}
          />
        </div>
      )}
      {/* 重跑后轮询批次状态至终态，完成后失效批次列表与运行日志缓存 */}
      {polledBatchId ? (
        <Panel>
          <BatchStatusPoller
            batchId={polledBatchId}
            fetchStatus={fetchBatchStatus}
            onChange={(result) => {
              if (result.status === 'success') {
                messageApi.success('重跑批次已完成，列表已刷新', 3);
              }
              if (result.status === 'failure') {
                messageApi.error('重跑批次失败，请打开批次详情查看错误信息', 4);
              }
              if (result.status === 'success' || result.status === 'failure') {
                invalidateRunCaches();
                setPolledBatchId(null);
              }
            }}
          />
        </Panel>
      ) : null}
      <Tabs
        activeKey={activeTab}
        onChange={(key) => {
          setActionError(null);
          setConditions({ extras: { tab: key } });
        }}
        items={[
          {
            key: 'batches',
            label: '批次',
            children: (
              <>
                <ListToolbar
                  onSearch={() => queryClient.invalidateQueries({ queryKey: ['batchJobs'] })}
                  onReset={() => {
                    setActionError(null);
                    // 重置口径（§8.3 D-R1）：useUrlQueryState.reset = 清空条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
                    reset();
                  }}
                  loading={batchesQuery.isFetching}
                >
                  <DayRangePicker
                    value={[state.dateFrom, state.dateTo]}
                    onChange={([from, to]) => setConditions({ dateFrom: from, dateTo: to })}
                  />
                  <Select
                    allowClear
                    placeholder="任务类型"
                    style={{ width: 200 }}
                    value={jobType ?? undefined}
                    options={JOB_TYPE_OPTIONS}
                    onChange={(value) => setConditions({ extras: { jobType: value ?? null } })}
                  />
                  <Select
                    allowClear
                    placeholder="状态"
                    style={{ width: 120 }}
                    value={batchStatus ?? undefined}
                    options={BATCH_STATUS_OPTIONS.map((o) => ({ ...o, label: statusOptionLabel(o.value) }))}
                    onChange={(value) => setConditions({ extras: { status: value ?? null } })}
                  />
                </ListToolbar>
                <Panel>
                  <Table<BatchJobListRow>
                    size="small"
                    rowKey={(row) => String(row.id)}
                    columns={batchTableColumns}
                    dataSource={batchesQuery.data?.list ?? []}
                    loading={batchesQuery.isFetching}
                    pagination={false}
                    scroll={
                      // 页级 Tabs 布局不接入 fill（flex 链被打断），scroll.y 触发固定表头、表体在 240px 内滚动
                      { x: 1300, y: 240 }
                    }
                    onChange={makeSortChangeHandler<BatchJobListRow>(activeSortFields)}
                    locale={{
                      emptyText: batchesHasFilter ? (
                        <ListEmptyState type="no-result" onReset={reset} />
                      ) : (
                        <ListEmptyState type="no-data" />
                      ),
                    }}
                  />
                  <ServerPagination
                    page={state.page}
                    pageSize={state.pageSize}
                    total={batchesQuery.data?.total ?? 0}
                    onChange={(page, pageSize) => setPagination({ page, pageSize })}
                  />
                </Panel>
              </>
            ),
          },
          {
            key: 'runs',
            label: '运行日志',
            children: (
              <>
                <ListToolbar
                  onSearch={() => queryClient.invalidateQueries({ queryKey: ['jobRuns'] })}
                  onReset={() => {
                    setActionError(null);
                    setBatchIdDraft('');
                    // 重置口径（§8.3 D-R1）：同上，清空条件 + 恢复默认期间 + 页码归 1 + 自动查询
                    reset();
                  }}
                  loading={runsQuery.isFetching}
                >
                  <DayRangePicker
                    value={[state.dateFrom, state.dateTo]}
                    onChange={([from, to]) => setConditions({ dateFrom: from, dateTo: to })}
                  />
                  <Input
                    placeholder="批次 ID（精确）"
                    style={{ width: 140 }}
                    value={batchIdDraft}
                    onChange={(e) => setBatchIdDraft(e.target.value)}
                    onPressEnter={applyBatchIdDraft}
                    onBlur={applyBatchIdDraft}
                    allowClear
                  />
                  <Select
                    allowClear
                    placeholder="运行状态"
                    style={{ width: 120 }}
                    value={runStatus ?? undefined}
                    options={RUN_STATUS_OPTIONS.map((o) => ({ ...o, label: statusOptionLabel(o.value) }))}
                    onChange={(value) => setConditions({ extras: { runStatus: value ?? null } })}
                  />
                </ListToolbar>
                <Panel>
                  <Table<JobRunRow>
                    size="small"
                    rowKey={(row) => String(row.id)}
                    columns={runTableColumns}
                    dataSource={runsQuery.data?.list ?? []}
                    loading={runsQuery.isFetching}
                    pagination={false}
                    scroll={
                      // 同批次表：不接入 fill，scroll.y 触发固定表头、表体在 240px 内滚动
                      { x: 1050, y: 240 }
                    }
                    onChange={makeSortChangeHandler<JobRunRow>(activeSortFields)}
                    locale={{
                      emptyText: runsHasFilter ? (
                        <ListEmptyState type="no-result" onReset={reset} />
                      ) : (
                        <ListEmptyState type="no-data" />
                      ),
                    }}
                  />
                  <ServerPagination
                    page={state.page}
                    pageSize={state.pageSize}
                    total={runsQuery.data?.total ?? 0}
                    onChange={(page, pageSize) => setPagination({ page, pageSize })}
                  />
                </Panel>
              </>
            ),
          },
        ]}
      />

      <BatchDetailDrawer batchId={detailBatchId} onClose={() => setDetailBatchId(null)} />

      <ConfirmDangerModal
        open={rerunFor !== null}
        title={rerunFor ? `确认重跑批次 #${rerunFor.id ?? ''}？` : ''}
        description="重跑将批次重置回等待执行，由 worker 重新认领处理。"
        impact={
          <>
            影响范围：
            <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
              <li>
                批次：<Typography.Text code>#{rerunFor?.id ?? '—'}</Typography.Text>
                ，任务类型：<Typography.Text code>{rerunFor?.jobType ?? '—'}</Typography.Text>
              </li>
              <li>仅补做仍需处理的明细项，已成功明细靠 item_key 幂等跳过，不会重复执行。</li>
              <li>当前重跑次数 {rerunFor?.retryCount ?? 0}，重跑后加 1。</li>
            </ul>
            {actionError && (
              <ErrorAlert
                code={actionError.code}
                message={actionError.message}
                details={actionError.details ?? undefined}
                traceId={actionError.traceId ?? undefined}
                closable
                onClose={() => setActionError(null)}
              />
            )}
          </>
        }
        confirmText="确认重跑"
        onCancel={() => {
          setRerunFor(null);
          setActionError(null);
        }}
        onConfirm={async () => {
          if (!rerunFor?.id) return;
          try {
            await rerunMutation.mutateAsync(rerunFor.id);
          } catch {
            // 错误已归一化进 actionError（统一错误体含 traceId），确认框关闭
          }
          setRerunFor(null);
        }}
      />
    </PageShell>
  );
}

export default BatchRunsPage;
