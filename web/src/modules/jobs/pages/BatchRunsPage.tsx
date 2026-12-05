import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Input, Select, Space, Table, Tabs, Tooltip, Typography, message } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { toApiError } from '@/api/client';
import {
  fetchBatchStatus,
  pageBatchJobs,
  pageJobRuns,
  rerunBatchJob,
  type BatchJobListRow,
  type JobRunRow,
} from '@/api/jobs';
import BatchStatusPoller from '@/components/BatchStatusPoller';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import StatusTag from '@/components/StatusTag';
import { STATUS_DICTIONARY } from '@/components/StatusTag/statusDictionary';
import DayRangePicker from '@/components/server-list/DayRangePicker';
import ListToolbar from '@/components/server-list/ListToolbar';
import ServerPagination from '@/components/server-list/ServerPagination';
import { useUrlQueryState } from '@/components/server-list/useUrlQueryState';
import BatchDetailDrawer from '../components/BatchDetailDrawer';
import { JOB_TYPE_OPTIONS, formatDateTime } from '../jobCenterUtils';

/**
 * 运行日志与批次页（P5-10，BR-A5）：「批次」Tab——批次列表（jobType/状态/四态统计/开始·完成
 * 时间，可按 jobType/status 筛选）+ 详情抽屉（params、item 统计、最近一次运行、错误信息）+
 * 「重跑」仅 INTERRUPTED/FAILED 可用（ConfirmDangerModal 二次确认展示影响范围，成功后轮询）；
 * 「运行日志」Tab——运行记录列表（worker/状态/时间/错误信息）。筛选条件进 URL search params、
 * 服务端分页、默认当月。
 */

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
  const { state, setConditions, setPagination, reset } = useUrlQueryState({
    extraKeys: ['tab', 'jobType', 'status', 'batchId', 'runStatus'],
  });
  const activeTab = state.extras.tab ?? 'batches';
  const jobType = state.extras.jobType;
  const batchStatus = state.extras.status;
  const runBatchIdRaw = state.extras.batchId;
  const runBatchId = runBatchIdRaw && /^\d+$/.test(runBatchIdRaw) ? Number(runBatchIdRaw) : undefined;
  const runStatus = state.extras.runStatus;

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
    queryKey: ['batchJobs', jobType, batchStatus, state.dateFrom, state.dateTo, state.page, state.pageSize],
    queryFn: () =>
      pageBatchJobs({
        jobType: jobType || undefined,
        status: batchStatus || undefined,
        dateFrom: state.dateFrom,
        dateTo: state.dateTo,
        page: state.page,
        pageSize: state.pageSize,
      }),
    placeholderData: keepPreviousData,
    enabled: activeTab === 'batches',
  });

  const runsQuery = useQuery({
    queryKey: ['jobRuns', runBatchId, runStatus, state.dateFrom, state.dateTo, state.page, state.pageSize],
    queryFn: () =>
      pageJobRuns({
        batchId: runBatchId,
        status: runStatus || undefined,
        dateFrom: state.dateFrom,
        dateTo: state.dateTo,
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

  const batchColumns: TableProps<BatchJobListRow>['columns'] = [
    {
      title: '批次 ID',
      dataIndex: 'id',
      key: 'id',
      width: 100,
      render: (v: number | undefined) => <Typography.Text code>#{v}</Typography.Text>,
    },
    {
      title: '任务类型',
      dataIndex: 'jobType',
      key: 'jobType',
      width: 200,
      render: (v: string | undefined) => <Typography.Text code>{v ?? '—'}</Typography.Text>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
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
      title: '操作',
      key: 'actions',
      width: 130,
      render: (_, row) => (
        <Space size={0}>
          <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailBatchId(row.id ?? null)}>
            详情
          </Button>
          {row.status === 'INTERRUPTED' || row.status === 'FAILED' ? (
            <Button
              type="link"
              size="small"
              style={{ paddingInline: 0 }}
              danger
              disabled={rerunMutation.isPending}
              onClick={() => {
                setActionError(null);
                setRerunFor(row);
              }}
            >
              重跑
            </Button>
          ) : null}
        </Space>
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
      render: (v: number | undefined) => <Typography.Text code>#{v}</Typography.Text>,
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
      title: '错误信息',
      dataIndex: 'errorMessage',
      key: 'errorMessage',
      ellipsis: true,
      render: (v: string | null | undefined) => v || '—',
    },
  ];

  /** 当前 Tab 的列表查询错误（工单 09b：归一化一次取变量，不重复调用） */
  const activeListError = activeTab === 'batches' ? batchesQuery.error : runsQuery.error;
  const activeListApiError = activeListError ? toApiError(activeListError) : null;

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
                    columns={batchColumns}
                    dataSource={batchesQuery.data?.list ?? []}
                    loading={batchesQuery.isFetching}
                    pagination={false}
                    locale={{ emptyText: '暂无批次' }}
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
                    columns={runColumns}
                    dataSource={runsQuery.data?.list ?? []}
                    loading={runsQuery.isFetching}
                    pagination={false}
                    locale={{ emptyText: '暂无运行记录' }}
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
