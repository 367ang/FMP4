import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Card, Form, Input, Modal, Select, Space, Switch, Table, Typography, message } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { ApiError, toApiError } from '@/api/client';
import {
  createScheduledJob,
  fetchBatchStatus,
  pageScheduledJobs,
  runScheduledJobNow,
  setScheduledJobEnabled,
  updateScheduledJob,
  type ScheduledJob,
} from '@/api/jobs';
import BatchStatusPoller from '@/components/BatchStatusPoller';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import StatusTag from '@/components/StatusTag';
import DayRangePicker from '@/components/server-list/DayRangePicker';
import ListToolbar from '@/components/server-list/ListToolbar';
import ServerPagination from '@/components/server-list/ServerPagination';
import { useUrlQueryState } from '@/components/server-list/useUrlQueryState';
import { JOB_TYPE_OPTIONS, formatDateTime, validateCronFormat, validateParamsJson } from '../jobCenterUtils';

/**
 * 计划任务页（P5-10，BR-A5）：列表（编码/任务类型/Cron/启停/参数摘要/下次·最近运行/更新时间）
 * + 日期范围筛选（默认当月、条件进 URL search params、服务端分页）；新建/编辑（Cron 校验提示、
 * 任务类型下拉、参数 JSON 文本）；启停开关走 CAS（409 提示刷新）；「立即执行」二次确认展示影响
 * 范围后 run-now，返回 batchId 轮询至终态并失效列表与运行日志缓存（后端未做 requestId 幂等，
 * 提交期间禁用按钮防重）。
 */

interface ScheduledJobFormValues {
  jobCode: string;
  jobType: string;
  cron: string;
  params?: string;
  enabled?: boolean;
}

function ScheduledJobsPage() {
  const { state, setConditions, setPagination, reset } = useUrlQueryState({ extraKeys: [] });
  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<ScheduledJob | null>(null);
  const [runNowFor, setRunNowFor] = useState<ScheduledJob | null>(null);
  /** 正在切换启停的行（仅该行开关 loading，防重复提交） */
  const [switchingId, setSwitchingId] = useState<number | null>(null);
  /** 立即执行返回的批次号（非空时展示轮询组件） */
  const [polledBatchId, setPolledBatchId] = useState<string | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [formError, setFormError] = useState<ApiError | null>(null);
  const [form] = Form.useForm<ScheduledJobFormValues>();
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['scheduledJobs', state.dateFrom, state.dateTo, state.page, state.pageSize],
    queryFn: () =>
      pageScheduledJobs({ dateFrom: state.dateFrom, dateTo: state.dateTo, page: state.page, pageSize: state.pageSize }),
    placeholderData: keepPreviousData,
  });

  const closeForm = () => {
    setFormOpen(false);
    setEditing(null);
    setFormError(null);
    form.resetFields();
  };

  const openCreate = () => {
    setEditing(null);
    setFormOpen(true);
  };

  const openEdit = (row: ScheduledJob) => {
    setEditing(row);
    setFormOpen(true);
  };

  const createMutation = useMutation({
    mutationFn: (values: ScheduledJobFormValues) =>
      createScheduledJob({
        jobCode: values.jobCode.trim(),
        jobType: values.jobType,
        cron: values.cron.trim(),
        params: values.params?.trim() || undefined,
        enabled: values.enabled ?? true,
      }),
    onSuccess: () => {
      messageApi.success('计划任务已创建', 2);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['scheduledJobs'] });
    },
    onError: (error: unknown) => setFormError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (values: ScheduledJobFormValues) =>
      updateScheduledJob(editing?.id as number, {
        jobCode: values.jobCode.trim(),
        jobType: values.jobType,
        cron: values.cron.trim(),
        params: values.params?.trim() || undefined,
        enabled: values.enabled ?? true,
        rowVersion: editing?.rowVersion ?? 0,
      }),
    onSuccess: () => {
      messageApi.success('计划任务已更新', 2);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['scheduledJobs'] });
    },
    onError: (error: unknown) => setFormError(toApiError(error)),
  });

  // 启停（CAS，携带 rowVersion）：409 提示刷新并立即拉新列表，避免界面停留过期版本
  const enableMutation = useMutation({
    mutationFn: ({ row, enabled }: { row: ScheduledJob; enabled: boolean }) =>
      setScheduledJobEnabled(row.id as number, { enabled, rowVersion: row.rowVersion ?? 0 }),
    onSuccess: (_data, variables) => {
      messageApi.success(`任务「${variables.row.jobCode ?? ''}」已${variables.enabled ? '启用' : '停用'}`, 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['scheduledJobs'] });
    },
    onError: (error: unknown, variables) => {
      const apiError = toApiError(error);
      setActionError(
        apiError.status === 409
          ? new ApiError(409, {
              code: apiError.code,
              message: `任务「${variables.row.jobCode ?? ''}」已被他人修改，请刷新后重试`,
              traceId: apiError.traceId ?? undefined,
            })
          : apiError,
      );
      if (apiError.status === 409) {
        queryClient.invalidateQueries({ queryKey: ['scheduledJobs'] });
      }
    },
    onSettled: () => setSwitchingId(null),
  });

  // 立即执行：后端未做 requestId 幂等，提交期间全部「立即执行」按钮禁用防重
  const runNowMutation = useMutation({
    mutationFn: (id: number) => runScheduledJobNow(id),
    onSuccess: (resp) => {
      setPolledBatchId(resp.batchId != null ? String(resp.batchId) : null);
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  const handleFormSubmit = (values: ScheduledJobFormValues) => {
    if (editing) updateMutation.mutate(values);
    else createMutation.mutate(values);
  };

  const columns: TableProps<ScheduledJob>['columns'] = [
    { title: '任务编码', dataIndex: 'jobCode', key: 'jobCode', width: 200 },
    { title: '任务类型', dataIndex: 'jobType', key: 'jobType', width: 200 },
    {
      title: 'Cron',
      dataIndex: 'cron',
      key: 'cron',
      width: 150,
      render: (v: string | undefined) => <Typography.Text code>{v ?? '—'}</Typography.Text>,
    },
    {
      title: '启停',
      dataIndex: 'enabled',
      key: 'enabled',
      width: 90,
      render: (v: boolean | undefined, row) => (
        <Space size={6}>
          <Switch
            size="small"
            checked={v ?? false}
            loading={switchingId === row.id}
            onChange={(checked) => {
              setActionError(null);
              setSwitchingId(row.id as number);
              enableMutation.mutate({ row, enabled: checked });
            }}
            aria-label={`启停 ${row.jobCode ?? ''}`}
          />
          <StatusTag status={v ? 'ENABLED' : 'DISABLED'} />
        </Space>
      ),
    },
    {
      title: '参数摘要',
      dataIndex: 'params',
      key: 'params',
      ellipsis: true,
      render: (v: string | null | undefined) => v || '—',
    },
    {
      title: '下次运行',
      dataIndex: 'nextRunAt',
      key: 'nextRunAt',
      width: 140,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '最近运行',
      dataIndex: 'lastRunAt',
      key: 'lastRunAt',
      width: 140,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      key: 'updatedAt',
      width: 140,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '操作',
      key: 'actions',
      width: 150,
      render: (_, row) => (
        <Space size={0}>
          <Button type="link" size="small" style={{ paddingInline: 0 }} onClick={() => openEdit(row)}>
            编辑
          </Button>
          <Button
            type="link"
            size="small"
            style={{ paddingInline: 0 }}
            danger
            disabled={runNowMutation.isPending}
            onClick={() => {
              setActionError(null);
              setRunNowFor(row);
            }}
          >
            立即执行
          </Button>
        </Space>
      ),
    },
  ];

  /** 当前 Tab 的列表查询错误（工单 09b：归一化一次取变量，不重复调用） */
  const listError = listQuery.error ? toApiError(listQuery.error) : null;

  return (
    <Card>
      {messageContextHolder}
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        计划任务
      </Typography.Title>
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
      {/* 立即执行返回 batchId 后轮询批次状态（§4.2 第 5 条），终态后失效列表与运行日志缓存 */}
      {polledBatchId ? (
        <div style={{ marginBottom: 16 }}>
          <BatchStatusPoller
            batchId={polledBatchId}
            fetchStatus={fetchBatchStatus}
            onChange={(result) => {
              if (result.status === 'success') {
                messageApi.success('立即执行批次已完成，列表已刷新', 3);
              }
              if (result.status === 'failure') {
                messageApi.error('立即执行批次失败，详见「运行日志与批次」页', 4);
              }
              if (result.status === 'success' || result.status === 'failure') {
                queryClient.invalidateQueries({ queryKey: ['scheduledJobs'] });
                queryClient.invalidateQueries({ queryKey: ['batchJobs'] });
                queryClient.invalidateQueries({ queryKey: ['jobRuns'] });
                setPolledBatchId(null);
              }
            }}
          />
        </div>
      ) : null}
      {/* 列表查询错误统一走 ErrorAlert（统一错误体含 traceId） */}
      {listError && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={listError.code}
            message={listError.message}
            traceId={listError.traceId ?? undefined}
          />
        </div>
      )}
      <ListToolbar
        onSearch={() => queryClient.invalidateQueries({ queryKey: ['scheduledJobs'] })}
        onReset={() => {
          setActionError(null);
          reset();
        }}
        loading={listQuery.isFetching}
      >
        <DayRangePicker
          value={[state.dateFrom, state.dateTo]}
          onChange={([from, to]) => setConditions({ dateFrom: from, dateTo: to })}
        />
        <Button
          type="primary"
          ghost
          onClick={() => {
            setActionError(null);
            openCreate();
          }}
        >
          新建计划任务
        </Button>
      </ListToolbar>
      <Table<ScheduledJob>
        size="small"
        rowKey={(row) => String(row.id)}
        columns={columns}
        dataSource={listQuery.data?.list ?? []}
        loading={listQuery.isFetching}
        pagination={false}
        locale={{ emptyText: '暂无计划任务' }}
      />
      <ServerPagination
        page={state.page}
        pageSize={state.pageSize}
        total={listQuery.data?.total ?? 0}
        onChange={(page, pageSize) => setPagination({ page, pageSize })}
      />

      <Modal
        title={editing ? '编辑计划任务' : '新建计划任务'}
        open={formOpen}
        onCancel={closeForm}
        onOk={() => form.submit()}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
        destroyOnHidden
      >
        {formError && (
          <div style={{ marginTop: 16 }}>
            <ErrorAlert
              code={formError.code}
              message={formError.message}
              details={formError.details ?? undefined}
              traceId={formError.traceId ?? undefined}
              closable
              onClose={() => setFormError(null)}
            />
          </div>
        )}
        <Form<ScheduledJobFormValues>
          form={form}
          layout="vertical"
          onFinish={handleFormSubmit}
          initialValues={
            editing
              ? {
                  jobCode: editing.jobCode,
                  jobType: editing.jobType,
                  cron: editing.cron,
                  params: editing.params ?? undefined,
                  enabled: editing.enabled ?? true,
                }
              : { enabled: true }
          }
          style={{ marginTop: 16 }}
        >
          <Form.Item
            label="任务编码"
            name="jobCode"
            rules={[{ required: true, message: '请输入任务编码' }]}
            extra="全局唯一，重复返回 409"
          >
            <Input placeholder="如 ACCOUNTING_DAILY" />
          </Form.Item>
          <Form.Item
            label="任务类型"
            name="jobType"
            rules={[{ required: true, message: '请选择任务类型' }]}
            extra="须有已注册 BatchHandler，否则批次无人认领"
          >
            <Select options={JOB_TYPE_OPTIONS} placeholder="选择任务类型" />
          </Form.Item>
          <Form.Item
            label="Cron 表达式"
            name="cron"
            rules={[
              { required: true, message: '请输入 Cron 表达式' },
              {
                validator: (_, value?: string) => {
                  const error = validateCronFormat(value);
                  return error ? Promise.reject(new Error(error)) : Promise.resolve();
                },
              },
            ]}
            extra="Spring 6 字段格式：秒 分 时 日 月 周，如 0 0 1 * * *"
          >
            <Input placeholder="0 0 1 * * *" />
          </Form.Item>
          <Form.Item
            label="批次参数（JSON 文本）"
            name="params"
            rules={[
              {
                validator: (_, value?: string) => {
                  const error = validateParamsJson(value);
                  return error ? Promise.reject(new Error(error)) : Promise.resolve();
                },
              },
            ]}
            extra='透传 handler 的 JSON 文本，可为相对窗口，如 {"dateFrom":"TODAY"}'
          >
            <Input.TextArea rows={3} placeholder='{"dateFrom":"TODAY"}' />
          </Form.Item>
          <Form.Item label="是否启用" name="enabled" valuePropName="checked" extra="停用后不再按 Cron 排期，仍可立即执行">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>

      <ConfirmDangerModal
        open={runNowFor !== null}
        title={runNowFor ? `确认立即执行任务「${runNowFor.jobCode ?? ''}」？` : ''}
        description="立即执行将新建一个等待执行的批次，由 worker 认领处理；不影响 Cron 调度排期。"
        impact={
          <>
            影响范围：
            <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
              <li>
                任务编码：<Typography.Text code>{runNowFor?.jobCode ?? '—'}</Typography.Text>
              </li>
              <li>
                任务类型：<Typography.Text code>{runNowFor?.jobType ?? '—'}</Typography.Text>
              </li>
              <li>将按当前参数新建一个批次并立即执行（停用任务也可立即执行）。</li>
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
        confirmText="确认立即执行"
        onCancel={() => {
          setRunNowFor(null);
          setActionError(null);
        }}
        onConfirm={async () => {
          if (!runNowFor?.id) return;
          try {
            await runNowMutation.mutateAsync(runNowFor.id);
          } catch {
            // 错误已归一化进 actionError（统一错误体含 traceId），确认框关闭
          }
          setRunNowFor(null);
        }}
      />
    </Card>
  );
}

export default ScheduledJobsPage;
