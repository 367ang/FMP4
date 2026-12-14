import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Form, Input, Modal, Select, Space, Switch, Table, Typography, message } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { ApiError, httpClient, toApiError } from '@/api/client';
import { pageAccountingEvents, type AccountingEventRow } from '@/api/accountingBatches';
import {
  createScheduledJob,
  fetchBatchStatus,
  runScheduledJobNow,
  setScheduledJobEnabled,
  updateScheduledJob,
  type ScheduledJobPage,
  type ScheduledJob,
} from '@/api/jobs';
import BatchStatusPoller from '@/components/BatchStatusPoller';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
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
import { JOB_TYPE_OPTIONS, formatDateTime, validateCronFormat, validateParamsJson } from '../jobCenterUtils';

/**
 * 计划任务页（P5-10，BR-A5；B3b-2 B 端列表模式接线）：列表（编码/任务类型/Cron/启停/参数摘要/
 * 下次·最近运行/更新时间）+ 日期范围筛选（默认当月、条件与排序进 URL search params、服务端分页）；
 * 主操作「新建计划任务」置于页头右侧（§8.3 全页唯一）；新建/编辑（Cron 校验提示、任务类型下拉、
 * 参数 JSON 文本）；启停开关走 CAS（409 提示刷新）；「立即执行」二次确认展示影响范围后 run-now，
 * 返回 batchId 轮询至终态并失效列表与运行日志缓存（后端未做 requestId 幂等，提交期间禁用按钮防重）。
 * 排序三态走 ADR-0010 白名单（jobCode/jobType/enabled/updatedAt，默认 id 倒序）；列设置齿轮嵌
 * 操作列表头（fmp4-cols.scheduled-jobs）；空态两态（无数据引导新建）；固定可视区（fill +
 * scroll.y 仅触发固定表头）。
 *
 * 账务日生成结构化表单（P5-11 / ADR-0009）：jobType 为 ACCOUNTING_GENERATION 时改用结构化
 * 字段——会计事件（下拉，仅已冻结）+ 日期窗口（TODAY/YESTERDAY）——提交时生成 params JSON
 * （计划任务本身不持有版本与绝对日期）；其它 jobType 保持 JSON 文本框。
 */

/** 账务生成任务类型（结构化表单开关） */
const ACCOUNTING_JOB_TYPE = 'ACCOUNTING_GENERATION';

/** 排序白名单（契约 GET /api/v1/scheduled-jobs，ADR-0010）：页面仅发送白名单键 */
const SCHEDULED_SORT_FIELDS = new Set<string>(['jobCode', 'jobType', 'enabled', 'updatedAt']);

/** 排序字段（契约白名单子集） */
type ScheduledJobSortField = 'jobCode' | 'jobType' | 'enabled' | 'updatedAt';

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 列设置元数据（《规范》§8.4）：主标识列（任务编码）与操作列不可隐藏；pageKey = scheduled-jobs */
const SCHEDULED_JOB_COLUMN_META = [
  { key: 'jobCode', title: '任务编码', alwaysVisible: true },
  { key: 'jobType', title: '任务类型' },
  { key: 'cron', title: 'Cron' },
  { key: 'enabled', title: '启停' },
  { key: 'params', title: '参数摘要' },
  { key: 'nextRunAt', title: '下次运行' },
  { key: 'lastRunAt', title: '最近运行' },
  { key: 'updatedAt', title: '更新时间' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

/**
 * 计划任务列表（GET /api/v1/scheduled-jobs）：api/jobs 的 pageScheduledJobs 包装未扩展排序参数
 * （api 层只读边界），页面改经 httpClient 直连携带 sortField/sortOrder；类型仍取自契约生成。
 */
function fetchScheduledJobs(params: {
  dateFrom?: string;
  dateTo?: string;
  page?: number;
  pageSize?: number;
  sortField?: string;
  sortOrder?: 'asc' | 'desc';
}): Promise<ScheduledJobPage> {
  return httpClient.get<ScheduledJobPage>('/api/v1/scheduled-jobs', { query: params });
}
/** 日期窗口候选（ADR-0009：仅 TODAY/YESTERDAY 两个窗口，其余不做） */
const DATE_WINDOW_OPTIONS = [
  { value: 'TODAY', label: '当天（TODAY）' },
  { value: 'YESTERDAY', label: '前一天（YESTERDAY）' },
];

interface ScheduledJobFormValues {
  jobCode: string;
  jobType: string;
  cron: string;
  params?: string;
  eventId?: number;
  dateWindow?: string;
  enabled?: boolean;
}

function ScheduledJobsPage() {
  const { state, setConditions, setPagination, setSort, reset } = useUrlQueryState({ extraKeys: [] });
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortField =
    state.sortField && SCHEDULED_SORT_FIELDS.has(state.sortField) ? (state.sortField as ScheduledJobSortField) : undefined;
  const sortOrder = sortField ? state.sortOrder ?? 'asc' : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.scheduled-jobs，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('scheduled-jobs', SCHEDULED_JOB_COLUMN_META);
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
  /** 当前表单任务类型（结构化表单开关） */
  const formJobType = Form.useWatch('jobType', form);
  const isAccountingType = formJobType === ACCOUNTING_JOB_TYPE;
  /** 编辑中的账务生成计划：从 params 还原结构化字段（eventId/dateWindow） */
  const editingWindow = (() => {
    if (!editing || editing.jobType !== ACCOUNTING_JOB_TYPE || !editing.params) return null;
    try {
      const parsed = JSON.parse(editing.params) as { eventId?: number; dateWindow?: string };
      return parsed ?? null;
    } catch {
      return null;
    }
  })();

  // 会计事件下拉数据源（仅账务生成类型的表单打开时请求；只列已冻结事件）
  const eventsQuery = useQuery({
    queryKey: ['accountingEventsForJobForm'],
    queryFn: () => pageAccountingEvents({ page: 1, pageSize: 200 }),
    enabled: formOpen && isAccountingType,
  });
  const eventOptions = (eventsQuery.data?.list ?? [])
    .filter((event: AccountingEventRow) => event.status === 'FROZEN')
    .map((event) => ({ value: event.id as number, label: `${event.code ?? ''} ${event.name ?? ''}`.trim() }));

  const listQuery = useQuery({
    queryKey: ['scheduledJobs', state.dateFrom, state.dateTo, state.page, state.pageSize, sortField, sortOrder],
    queryFn: () =>
      fetchScheduledJobs({
        dateFrom: state.dateFrom,
        dateTo: state.dateTo,
        sortField,
        sortOrder,
        page: state.page,
        pageSize: state.pageSize,
      }),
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

  /**
   * 提交：账务生成类型由结构化字段生成 params JSON（eventId + dateWindow，ADR-0009），
   * 其它类型沿用 JSON 文本框原值。
   */
  const handleFormSubmit = (values: ScheduledJobFormValues) => {
    const params = values.jobType === ACCOUNTING_JOB_TYPE
      ? JSON.stringify({ eventId: values.eventId, dateWindow: values.dateWindow })
      : values.params?.trim() || undefined;
    const next = { ...values, params };
    if (editing) updateMutation.mutate(next);
    else createMutation.mutate(next);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: ScheduledJobSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<ScheduledJob>['onChange'] = (pagination, filters, sorter) => {
    void pagination;
    void filters;
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→传 null 清两参；
    // 页码归 1 由 useUrlQueryState.setSort 内建（§8.7）
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && SCHEDULED_SORT_FIELDS.has(active.field)
        ? (active.field as ScheduledJobSortField)
        : undefined;
    const order = active?.order === 'ascend' ? 'asc' : active?.order === 'descend' ? 'desc' : null;
    setSort(field ?? '', field && order ? order : null);
  };

  const columns: TableProps<ScheduledJob>['columns'] = [
    {
      title: '任务编码',
      dataIndex: 'jobCode',
      key: 'jobCode',
      width: 200,
      ...sortProps('jobCode'),
      // 主标识列（§8.4）：编码类一键复制（§8.4）
      render: (v: string | undefined) => <Typography.Text copyable>{v ?? '—'}</Typography.Text>,
    },
    { title: '任务类型', dataIndex: 'jobType', key: 'jobType', width: 200, ...sortProps('jobType') },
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
      align: 'center',
      ...sortProps('enabled'),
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
      // 长文本单行截断 + 悬浮 Tooltip（§8.4）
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
      ...sortProps('updatedAt'),
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4）：偏好持久化 fmp4-cols.scheduled-jobs
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={SCHEDULED_JOB_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      width: 150,
      // 操作列固定右侧（§8.4），配合 scroll.x；常规桌面宽度无横向滚动，主标识列不做 fixed:left
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction tone="edit" onClick={() => openEdit(row)}>
            编辑
          </RowAction>
          <RowAction
            tone="edit"
            disabled={runNowMutation.isPending}
            onClick={() => {
              setActionError(null);
              setRunNowFor(row);
            }}
          >
            立即执行
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  /** 当前 Tab 的列表查询错误（工单 09b：归一化一次取变量，不重复调用） */
  const listError = listQuery.error ? toApiError(listQuery.error) : null;

  return (
    <PageShell
      title="计划任务"
      description="Cron 配置、启停与立即执行；立即执行返回批次号后轮询状态，终态自动刷新列表与运行日志。"
      fill
      extra={
        // 主操作（§8.3）：新建/导入类主按钮全页唯一，置于页头右侧
        <Button
          type="primary"
          onClick={() => {
            setActionError(null);
            openCreate();
          }}
        >
          新建计划任务
        </Button>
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
      {/* 立即执行返回 batchId 后轮询批次状态（§4.2 第 5 条），终态后失效列表与运行日志缓存 */}
      {polledBatchId ? (
        <Panel>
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
        </Panel>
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
          // 重置口径（§8.3 D-R1）：useUrlQueryState.reset = 清空条件 + 期间恢复默认当月 + 页码归 1 + 自动查询
          reset();
        }}
        loading={listQuery.isFetching}
      >
        <DayRangePicker
          value={[state.dateFrom, state.dateTo]}
          onChange={([from, to]) => setConditions({ dateFrom: from, dateTo: to })}
        />
      </ListToolbar>
      <Panel>
        <Table<ScheduledJob>
          size="small"
          rowKey={(row) => String(row.id)}
          columns={tableColumns}
          dataSource={listQuery.data?.list ?? []}
          loading={listQuery.isFetching}
          pagination={false}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1250, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：无业务筛选条件（仅期间维度）→ 无条件空即 no-data，引导新建
            emptyText: <ListEmptyState type="no-data" actionLabel="新建计划任务" onAction={openCreate} />,
          }}
        />
        <ServerPagination
          page={state.page}
          pageSize={state.pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={(page, pageSize) => setPagination({ page, pageSize })}
        />
      </Panel>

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
                  eventId: editingWindow?.eventId,
                  dateWindow: editingWindow?.dateWindow,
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
            <Select
              options={JOB_TYPE_OPTIONS}
              placeholder="选择任务类型"
              onChange={() => {
                // 切换类型即清空参数残留（结构化字段与 JSON 文本互不复用，避免原样提交上一类型的参数）
                form.setFieldsValue({ eventId: undefined, dateWindow: undefined, params: undefined });
              }}
            />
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
          {isAccountingType ? (
            <>
              <Form.Item
                label="会计事件"
                name="eventId"
                rules={[{ required: true, message: '请选择会计事件' }]}
                extra="仅列出已冻结的会计事件；计划任务不持有版本，批次创建时固定当时最新冻结版本（ADR-0009）"
              >
                <Select
                  showSearch
                  optionFilterProp="label"
                  options={eventOptions}
                  loading={eventsQuery.isFetching}
                  placeholder="选择已冻结的会计事件"
                />
              </Form.Item>
              <Form.Item
                label="日期窗口"
                name="dateWindow"
                rules={[{ required: true, message: '请选择日期窗口' }]}
                extra="批次创建时解析为绝对日期：TODAY = 当天、YESTERDAY = 前一天"
              >
                <Select options={DATE_WINDOW_OPTIONS} placeholder="选择日期窗口" />
              </Form.Item>
            </>
          ) : (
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
              extra="透传 handler 的 JSON 文本"
            >
              <Input.TextArea rows={3} placeholder='{"key":"value"}' />
            </Form.Item>
          )}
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
    </PageShell>
  );
}

export default ScheduledJobsPage;
