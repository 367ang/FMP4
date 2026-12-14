import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, DatePicker, Select, Space, Table, Typography, message } from 'antd';
import type { TableProps } from 'antd';
import type { Dayjs } from 'dayjs';
import { useState } from 'react';

import { toApiError } from '@/api/client';
import { fetchBatchStatus } from '@/api/jobs';
import {
  createPeriodCloseCheck,
  pagePeriodCloseChecks,
  type PeriodCloseCheckRow,
} from '@/api/periodClose';
import BatchStatusPoller from '@/components/BatchStatusPoller';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag from '@/components/StatusTag';
import { STATUS_DICTIONARY } from '@/components/StatusTag/statusDictionary';
import {
  ListEmptyState,
  ListToolbar,
  MonthRangePicker,
  ServerPagination,
  TableColumnSettings,
  useColumnSettings,
  useUrlQueryState,
} from '@/components/server-list';
import { useSession } from '@/app/session/session-context';
import PeriodCloseDetailDrawer from '../components/PeriodCloseDetailDrawer';

/**
 * 关账检查页（工单 14，BR-D5 / ADR-0007，路由 /reports/period-close；B3b-2 B 端列表模式接线）：
 * 对指定自然月发起六类账务完整性检查——主操作「执行检查」（月份选择 + 危险确认展示影响范围）
 * 置于页头右侧（§8.3 全页唯一）→ 202 + batchId → BatchStatusPoller 轮询批次状态（复用任务中心
 * 批次详情端点）→ 终态刷新列表；历史运行列表（期间/结论中文/发起时间/耗时/发起人，期间范围 +
 * 状态筛选、排序与 URL 同步、服务端分页）+ 详情抽屉（快照摘要、六项检查结果表、批次号与轮询状态）。
 * 排序三态走 ADR-0010 白名单（period/status/createdAt，默认发起时间倒序）；列设置齿轮嵌操作列表头
 * （fmp4-cols.period-close-checks）；空态两态（无数据引导执行检查）；固定可视区（fill +
 * scroll.y 仅触发固定表头）。
 *
 * 状态字典（§7）：CHECK_PASSED 检查通过 / HAS_EXCEPTIONS 存在异常（红色）；
 * 提示项命中中性灰、不阻断通过（GLOSSARY「提示项」——运行结论仅由阻断异常决定）。
 */

/** 运行状态筛选候选（编码走 StatusTag 字典文案；PENDING/RUNNING 复用批次态文案） */
const RUN_STATUS_OPTIONS = ['PENDING', 'RUNNING', 'CHECK_PASSED', 'HAS_EXCEPTIONS', 'FAILED'].map((code) => ({
  value: code,
  label: STATUS_DICTIONARY[code]?.label ?? code,
}));

/** 排序白名单（契约 GET /api/v1/period-close-checks，ADR-0010）：页面仅发送白名单键 */
const CLOSE_CHECK_SORT_FIELDS = new Set<string>(['period', 'status', 'createdAt']);

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 列设置元数据（《规范》§8.4）：主标识列（运行 ID）与操作列不可隐藏；pageKey = period-close-checks */
const CLOSE_CHECK_COLUMN_META = [
  { key: 'id', title: '运行 ID', alwaysVisible: true },
  { key: 'period', title: '期间' },
  { key: 'status', title: '状态' },
  { key: 'createdAt', title: '发起时间' },
  { key: 'duration', title: '耗时' },
  { key: 'createdBy', title: '发起人' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function statusOptionLabel(code: string): string {
  return STATUS_DICTIONARY[code]?.label ?? code;
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '—';
  return new Date(value).toLocaleString('zh-CN', { hour12: false });
}

function formatDuration(startedAt: string | null | undefined, finishedAt: string | null | undefined): string {
  if (!startedAt || !finishedAt) return '—';
  const ms = new Date(finishedAt).getTime() - new Date(startedAt).getTime();
  if (!Number.isFinite(ms) || ms < 0) return '—';
  return ms < 1000 ? '<1 秒' : `${Math.round(ms / 1000)} 秒`;
}

function PeriodClosePage() {
  // 月模式 URL 状态（列表期间范围默认当月）；发起检查的月份独立于列表筛选
  const { state, setConditions, setSort, reset } = useUrlQueryState({
    mode: 'month',
    extraKeys: ['status'],
  });
  const runStatus = state.extras.status;
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortField =
    state.sortField && CLOSE_CHECK_SORT_FIELDS.has(state.sortField) ? state.sortField : undefined;
  const sortOrder = sortField ? state.sortOrder ?? 'asc' : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.period-close-checks，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('period-close-checks', CLOSE_CHECK_COLUMN_META);

  const currentMonth = state.monthFrom;
  /** 发起检查的月份草稿（默认当月） */
  const [checkPeriod, setCheckPeriod] = useState<string>(currentMonth);
  const [confirmOpen, setConfirmOpen] = useState(false);
  /** 发起后返回的批次号（非空时展示轮询组件） */
  const [polledBatchId, setPolledBatchId] = useState<string | null>(null);
  const [detailRunId, setDetailRunId] = useState<number | null>(null);
  const [actionError, setActionError] = useState<ReturnType<typeof toApiError> | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();
  // 发起人 = 当前登录用户（会话上下文；RequireAuth 保证页面内已登录）
  const { user } = useSession();

  const listQuery = useQuery({
    queryKey: ['periodCloseChecks', state.monthFrom, state.monthTo, runStatus, state.page, state.pageSize, sortField, sortOrder],
    queryFn: () =>
      pagePeriodCloseChecks({
        periodFrom: state.monthFrom,
        periodTo: state.monthTo,
        status: runStatus || undefined,
        sortField: sortField as 'period' | 'status' | 'createdAt' | undefined,
        sortOrder,
        page: state.page,
        pageSize: state.pageSize,
      }),
    placeholderData: keepPreviousData,
  });

  const invalidateList = () => {
    queryClient.invalidateQueries({ queryKey: ['periodCloseChecks'] });
    queryClient.invalidateQueries({ queryKey: ['periodCloseCheckDetail'] });
    queryClient.invalidateQueries({ queryKey: ['periodCloseCheckItems'] });
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: 'period' | 'status' | 'createdAt') => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<PeriodCloseCheckRow>['onChange'] = (pagination, filters, sorter) => {
    void pagination;
    void filters;
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→传 null 清两参；
    // 页码归 1 由 useUrlQueryState.setSort 内建（§8.7）
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && CLOSE_CHECK_SORT_FIELDS.has(active.field)
        ? (active.field as 'period' | 'status' | 'createdAt')
        : undefined;
    const order = active?.order === 'ascend' ? 'asc' : active?.order === 'descend' ? 'desc' : null;
    setSort(field ?? '', field && order ? order : null);
  };

  // 发起检查（异步批次，202 + {id, batchId}）；requestId 幂等由后端承载（重复提交返回原运行）
  const createMutation = useMutation({
    mutationFn: (period: string) =>
      createPeriodCloseCheck({ period, createdBy: user?.username ?? 'unknown' }),
    onSuccess: (resp) => {
      messageApi.success(`检查已发起（运行 #${resp.id ?? ''}），开始轮询批次状态`, 3);
      setPolledBatchId(resp.batchId != null ? String(resp.batchId) : null);
      invalidateList();
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  const columns: TableProps<PeriodCloseCheckRow>['columns'] = [
    {
      title: '运行 ID',
      dataIndex: 'id',
      key: 'id',
      width: 90,
      // 主标识列（§8.4）：可跳检查详情 → 渲染为链接
      render: (v: number | undefined) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailRunId(v ?? null)}>
          <Typography.Text code>#{v}</Typography.Text>
        </Button>
      ),
    },
    { title: '期间', dataIndex: 'period', key: 'period', width: 100, ...sortProps('period') },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      align: 'center',
      ...sortProps('status'),
      render: (v: string | undefined) => <StatusTag status={v ?? ''} />,
    },
    {
      title: '发起时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 150,
      ...sortProps('createdAt'),
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '耗时',
      key: 'duration',
      width: 90,
      render: (_, row) => formatDuration(row.startedAt, row.finishedAt),
    },
    { title: '发起人', dataIndex: 'createdBy', key: 'createdBy', width: 120 },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4）：偏好持久化 fmp4-cols.period-close-checks
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={CLOSE_CHECK_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      width: 80,
      // 操作列固定右侧（§8.4），配合 scroll.x；常规桌面宽度无横向滚动，主标识列不做 fixed:left
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction onClick={() => setDetailRunId(row.id ?? null)}>
            详情
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  // 空态两态判定（§8.6）：status 属业务筛选条件（page/pageSize/sortField 不算）
  const hasFilter = Boolean(runStatus);

  return (
    <PageShell
      title="关账检查"
      description="对指定自然月执行六类账务完整性检查；存在异常即「期间账务尚未闭环」，全部处理后须重新执行检查才可通过（一期只检查、不锁定期间）。"
      fill
      extra={
        // 主操作（§8.3）：发起检查（月份选择 + 危险确认）全页唯一，置于页头右侧
        <Space wrap>
          <DatePicker
            picker="month"
            format="yyyy-MM"
            allowClear={false}
            value={undefined}
            placeholder={checkPeriod || '选择检查期间'}
            onChange={(date: Dayjs | null) => {
              if (date) {
                setCheckPeriod(date.format('yyyy-MM'));
              }
            }}
          />
          <Button type="primary" danger onClick={() => setConfirmOpen(true)}>
            执行检查
          </Button>
        </Space>
      }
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
      {polledBatchId ? (
        <Panel>
          <BatchStatusPoller
            batchId={polledBatchId}
            fetchStatus={fetchBatchStatus}
            onChange={(result) => {
              if (result.status === 'success') {
                messageApi.success('检查批次已完成，列表已刷新；打开详情查看检查结论', 4);
              }
              if (result.status === 'failure') {
                messageApi.error('检查批次执行失败，请打开详情查看错误信息', 4);
              }
              if (result.status === 'success' || result.status === 'failure') {
                invalidateList();
                setPolledBatchId(null);
              }
            }}
          />
        </Panel>
      ) : null}
      <ListToolbar
        onSearch={() => queryClient.invalidateQueries({ queryKey: ['periodCloseChecks'] })}
        onReset={() => {
          setActionError(null);
          // 重置口径（§8.3 D-R1）：useUrlQueryState.reset = 清空条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
          reset();
        }}
        loading={listQuery.isFetching}
      >
        <MonthRangePicker
          maxMonths={2}
          value={[state.monthFrom, state.monthTo]}
          onChange={([from, to]) => setConditions({ monthFrom: from, monthTo: to })}
        />
        <Select
          allowClear
          placeholder="状态"
          style={{ width: 130 }}
          value={runStatus ?? undefined}
          options={RUN_STATUS_OPTIONS.map((o) => ({ ...o, label: statusOptionLabel(o.value) }))}
          onChange={(value) => setConditions({ extras: { status: value ?? null } })}
        />
      </ListToolbar>
      <Panel>
        <Table<PeriodCloseCheckRow>
          size="small"
          rowKey={(row) => String(row.id)}
          columns={tableColumns}
          dataSource={listQuery.data?.list ?? []}
          loading={listQuery.isFetching}
          pagination={false}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 900, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：有状态筛选空 → no-result；无条件空 → no-data 引导执行检查
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={reset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="执行检查" onAction={() => setConfirmOpen(true)} />
            ),
          }}
        />
        <ServerPagination
          page={state.page}
          pageSize={state.pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={(page, pageSize) => setConditions({ page, pageSize })}
        />
      </Panel>

      <PeriodCloseDetailDrawer runId={detailRunId} onClose={() => setDetailRunId(null)} />

      <ConfirmDangerModal
        open={confirmOpen}
        title={`确认对期间 ${checkPeriod} 执行关账检查？`}
        description="检查异步执行（六类检查逐类一个批次项），完成后可打开详情查看检查结论与异常清单。"
        impact={
          <>
            影响范围：
            <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
              <li>
                检查期间：<Typography.Text code>{checkPeriod}</Typography.Text>
                ，将执行 <Typography.Text code>6</Typography.Text> 项检查
                （未复核手工凭证 / 借贷不平凭证 / 回滚投影不一致 / 生成失败记录 / 接口失败行 / 未生成记录）。
              </li>
              <li>每次检查产生新的运行与不可变检查快照，不影响账务数据（模块整体只读）。</li>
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
        confirmText="确认执行检查"
        onCancel={() => {
          setConfirmOpen(false);
          setActionError(null);
        }}
        onConfirm={async () => {
          try {
            await createMutation.mutateAsync(checkPeriod);
          } catch {
            // 错误已归一化进 actionError（统一错误体含 traceId），确认框关闭
          }
          setConfirmOpen(false);
        }}
      />
    </PageShell>
  );
}

export default PeriodClosePage;
