import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Card, DatePicker, Select, Space, Table, Typography, message } from 'antd';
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
import StatusTag from '@/components/StatusTag';
import { STATUS_DICTIONARY } from '@/components/StatusTag/statusDictionary';
import ListToolbar from '@/components/server-list/ListToolbar';
import MonthRangePicker from '@/components/server-list/MonthRangePicker';
import ServerPagination from '@/components/server-list/ServerPagination';
import { useUrlQueryState } from '@/components/server-list/useUrlQueryState';
import { useSession } from '@/app/session/session-context';
import PeriodCloseDetailDrawer from '../components/PeriodCloseDetailDrawer';

/**
 * 关账检查页（工单 14，BR-D5 / ADR-0007，路由 /reports/period-close）：对指定自然月发起
 * 六类账务完整性检查——发起（月份选择 + 危险确认展示影响范围）→ 202 + batchId →
 * BatchStatusPoller 轮询批次状态（复用任务中心批次详情端点）→ 终态刷新列表；
 * 历史运行列表（期间/结论中文/发起时间/耗时/发起人，期间范围 + 状态筛选、URL 同步、
 * 服务端分页）+ 详情抽屉（快照摘要、六项检查结果表、批次号与轮询状态）。
 *
 * 状态字典（§7）：CHECK_PASSED 检查通过 / HAS_EXCEPTIONS 存在异常（红色）；
 * 提示项命中中性灰、不阻断通过（GLOSSARY「提示项」——运行结论仅由阻断异常决定）。
 */

/** 运行状态筛选候选（编码走 StatusTag 字典文案；PENDING/RUNNING 复用批次态文案） */
const RUN_STATUS_OPTIONS = ['PENDING', 'RUNNING', 'CHECK_PASSED', 'HAS_EXCEPTIONS', 'FAILED'].map((code) => ({
  value: code,
  label: STATUS_DICTIONARY[code]?.label ?? code,
}));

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
  const { state, setConditions, reset } = useUrlQueryState({
    mode: 'month',
    extraKeys: ['status'],
  });
  const runStatus = state.extras.status;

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
    queryKey: ['periodCloseChecks', state.monthFrom, state.monthTo, runStatus, state.page, state.pageSize],
    queryFn: () =>
      pagePeriodCloseChecks({
        periodFrom: state.monthFrom,
        periodTo: state.monthTo,
        status: runStatus || undefined,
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
    { title: '运行 ID', dataIndex: 'id', key: 'id', width: 90, render: (v: number | undefined) => <Typography.Text code>#{v}</Typography.Text> },
    { title: '期间', dataIndex: 'period', key: 'period', width: 100 },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      render: (v: string | undefined) => <StatusTag status={v ?? ''} />,
    },
    { title: '发起时间', dataIndex: 'createdAt', key: 'createdAt', width: 150, render: (v: string | null | undefined) => formatDateTime(v) },
    {
      title: '耗时',
      key: 'duration',
      width: 90,
      render: (_, row) => formatDuration(row.startedAt, row.finishedAt),
    },
    { title: '发起人', dataIndex: 'createdBy', key: 'createdBy', width: 120 },
    {
      title: '操作',
      key: 'actions',
      width: 80,
      render: (_, row) => (
        <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => setDetailRunId(row.id ?? null)}>
          详情
        </Button>
      ),
    },
  ];

  return (
    <Card>
      {messageContextHolder}
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        关账检查
      </Typography.Title>
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message="对指定自然月执行六类账务完整性检查；存在异常即「期间账务尚未闭环」，全部处理后须重新执行检查才可通过（一期只检查、不锁定期间）。"
      />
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
        <div style={{ marginBottom: 16 }}>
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
        </div>
      ) : null}
      <Space style={{ marginBottom: 16 }} wrap>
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
      <ListToolbar
        onSearch={() => queryClient.invalidateQueries({ queryKey: ['periodCloseChecks'] })}
        onReset={() => {
          setActionError(null);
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
      <Table<PeriodCloseCheckRow>
        size="small"
        rowKey={(row) => String(row.id)}
        columns={columns}
        dataSource={listQuery.data?.list ?? []}
        loading={listQuery.isFetching}
        pagination={false}
        locale={{ emptyText: '暂无检查运行' }}
      />
      <ServerPagination
        page={state.page}
        pageSize={state.pageSize}
        total={listQuery.data?.total ?? 0}
        onChange={(page, pageSize) => setConditions({ page, pageSize })}
      />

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
    </Card>
  );
}

export default PeriodClosePage;
