import { useMutation, useQuery, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import {
  Button,
  Descriptions,
  Drawer,
  Empty,
  Form,
  Input,
  Modal,
  Radio,
  Select,
  Space,
  Spin,
  Table,
  Typography,
  message,
} from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import ServerPagination from '@/components/server-list/ServerPagination';
import { parsePagination } from '@/components/server-list/queryParams';
import { ListEmptyState, TableColumnSettings, useColumnSettings } from '@/components/server-list';
import StatusTag from '@/components/StatusTag';
import EventSourcePreviewDrawer from '../components/EventSourcePreviewDrawer';
import ReleaseHistoryDrawer from '../components/ReleaseHistoryDrawer';

type EventSourceRow = components['schemas']['EventSourceResponse'];
type EventSourcePage = components['schemas']['PageResponseEventSourceResponse'];
type FilterFieldMetaRow = components['schemas']['FilterFieldMetaResponse'];

/**
 * 事件来源配置页（P4·01FE，概要设计 §4.1「会计引擎·事件来源」、§4.3 配置器、§5.4 条件与 SQL 安全）。
 *
 * 来源两模式（§5.4，契约 EventSourceCreateRequest.sourceMode）：
 * - TARGET_TABLE（模式一）：绑定 v_tgt_<business> 逻辑视图 + 可选筛选条件组
 *   （filterGroupId 软引用 rule.filter_group，空 = 全部记录；条件树编辑在「条件组」页完成）；
 * - SQL_VIEW（模式二）：基准目标表 + 受限 SQL（后端 SqlGuard 安全框架 8 项校验）。
 *
 * 绑定身份（sourceMode/targetType/baseView）创建后不可变；冻结写不可变快照 rule_release，
 * 解冻原地回 DRAFT，历史版本经版本历史抽屉可查。
 */

/** 一期基准目标类型选项（契约描述：targetType 一期仅 PAY_ORDER） */
const TARGET_TYPE_OPTIONS = [{ value: 'PAY_ORDER', label: 'PAY_ORDER（付款单）' }];

/** 基准目标类型 → 可绑定逻辑视图（契约：baseView 须与 targetType 匹配） */
const BASE_VIEW_OPTIONS: Record<string, string[]> = {
  PAY_ORDER: ['v_tgt_pay_order'],
};

/** 来源模式文案（契约 sourceMode：TARGET_TABLE/SQL_VIEW） */
const MODE_LABELS: Record<string, string> = { TARGET_TABLE: '目标表', SQL_VIEW: 'SQL 视图' };

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/event-sources，ADR-0010）：页面仅发送白名单键；rowVersion/updatedAt 无对应列，仅兜底脏 URL */
type EventSourceSortField = 'code' | 'name' | 'status' | 'rowVersion' | 'updatedAt';

const EVENT_SOURCE_SORT_FIELDS = new Set<string>(['code', 'name', 'status', 'rowVersion', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const EVENT_SOURCE_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'sourceMode', title: '来源模式' },
  { key: 'targetType', title: '基准目标' },
  { key: 'baseView', title: '逻辑视图' },
  { key: 'status', title: '状态' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

/** 统一错误体 → 页面级 ApiError（非 ApiError 的异常兜底包装） */
function toApiError(error: Error): ApiError {
  return error instanceof ApiError
    ? error
    : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message });
}

function pageEventSources(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
  sortField?: EventSourceSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<EventSourcePage> {
  return httpClient.get<EventSourcePage>('/api/v1/event-sources', { query: params });
}

function createEventSource(payload: components['schemas']['EventSourceCreateRequest']): Promise<EventSourceRow> {
  return httpClient.post<EventSourceRow>('/api/v1/event-sources', { body: payload });
}

function updateEventSource(id: number, payload: components['schemas']['EventSourceUpdateRequest']): Promise<EventSourceRow> {
  return httpClient.put<EventSourceRow>(`/api/v1/event-sources/${id}`, { body: payload });
}

function deleteEventSource(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/event-sources/${id}`);
}

/** 冻结前校验（无副作用；POST /validate 无请求体） */
function validateEventSource(id: number): Promise<components['schemas']['EventSourceValidationResponse']> {
  return httpClient.post<components['schemas']['EventSourceValidationResponse']>(`/api/v1/event-sources/${id}/validate`);
}

function freezeEventSource(id: number): Promise<components['schemas']['ReleaseResponse']> {
  return httpClient.post<components['schemas']['ReleaseResponse']>(`/api/v1/event-sources/${id}/freeze`, {
    body: {} satisfies components['schemas']['EventSourceActionRequest'],
  });
}

function unfreezeEventSource(id: number): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/event-sources/${id}/unfreeze`, {
    body: {} satisfies components['schemas']['EventSourceActionRequest'],
  });
}

/** 条件组列表（模式一筛选条件组选项；单页上限 200，足够配置期使用） */
function fetchFilterGroups(): Promise<components['schemas']['PageResponseFilterGroupResponse']> {
  return httpClient.get<components['schemas']['PageResponseFilterGroupResponse']>('/api/v1/filter-groups', {
    query: { page: 1, pageSize: 200 },
  });
}

/** 字段元数据（模式一字段解析展示；一期单视图全量即所选视图字段） */
function fetchFilterFields(): Promise<FilterFieldMetaRow[]> {
  return httpClient.get<FilterFieldMetaRow[]>('/api/v1/filter-fields');
}

interface CreateFormValues {
  code: string;
  name: string;
  description?: string;
  sourceMode: string;
  targetType: string;
  baseView: string;
  customSql?: string;
}

interface HeadFormValues {
  name: string;
  description?: string;
  filterGroupId?: number;
  customSql?: string;
}

/** 行操作列按状态渲染：DRAFT 可编辑/校验/冻结/删除，FROZEN 仅解冻，预览与历史全状态可用 */
function actionsForRow(
  row: EventSourceRow,
  handlers: {
    onEdit: () => void;
    onValidate: () => void;
    onFreeze: () => void;
    onUnfreeze: () => void;
    onPreview: () => void;
    onHistory: () => void;
    onDelete: () => void;
  },
) {
  return (
    <RowActions>
      {row.status === 'DRAFT' && (
        <RowAction tone="edit" onClick={handlers.onEdit}>
          编辑
        </RowAction>
      )}
      {row.status === 'DRAFT' && (
        <RowAction onClick={handlers.onValidate}>
          校验
        </RowAction>
      )}
      {row.status === 'DRAFT' && (
        <RowAction tone="danger" onClick={handlers.onFreeze}>
          冻结
        </RowAction>
      )}
      {row.status === 'FROZEN' && (
        <RowAction tone="danger" onClick={handlers.onUnfreeze}>
          解冻
        </RowAction>
      )}
      <RowAction onClick={handlers.onPreview}>
        样本预览
      </RowAction>
      <RowAction onClick={handlers.onHistory}>
        版本历史
      </RowAction>
      {row.status === 'DRAFT' && (
        <RowAction tone="danger" onClick={handlers.onDelete}>
          删除
        </RowAction>
      )}
    </RowActions>
  );
}

function EventSourceListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const codeLike = searchParams.get('code') ?? '';
  const nameLike = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePagination(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && EVENT_SOURCE_SORT_FIELDS.has(sortFieldParam)
      ? (sortFieldParam as EventSourceSortField)
      : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.event-sources，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('event-sources', EVENT_SOURCE_COLUMN_META);

  const [createOpen, setCreateOpen] = useState(false);
  const [editorState, setEditorState] = useState<EventSourceRow | null>(null);
  const [previewFor, setPreviewFor] = useState<EventSourceRow | null>(null);
  const [historyFor, setHistoryFor] = useState<EventSourceRow | null>(null);
  const [freezeFor, setFreezeFor] = useState<EventSourceRow | null>(null);
  const [unfreezeFor, setUnfreezeFor] = useState<EventSourceRow | null>(null);
  const [deleteFor, setDeleteFor] = useState<EventSourceRow | null>(null);
  const [validation, setValidation] = useState<{ label: string; errors: string[] } | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [createForm] = Form.useForm<CreateFormValues>();
  const [headForm] = Form.useForm<HeadFormValues>();
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['eventSources', codeLike, nameLike, page, pageSize, sortField, sortOrder],
    queryFn: () =>
      pageEventSources({
        code: codeLike || undefined,
        name: nameLike || undefined,
        page,
        pageSize,
        sortField,
        sortOrder,
      }),
    placeholderData: keepPreviousData,
  });

  const listRows = listQuery.data?.list ?? [];
  // 空态两态判定（§8.6）：仅 code/name 属筛选条件（page/pageSize/sortField 不算）
  const hasFilter = codeLike !== '' || nameLike !== '';

  // 模式一筛选条件组选项 + 字段解析展示（编辑抽屉打开时启用）
  const filterGroupsQuery = useQuery({
    queryKey: ['filterGroups', 'all-options'],
    queryFn: fetchFilterGroups,
    enabled: editorState !== null,
  });
  const filterFieldsQuery = useQuery({
    queryKey: ['filterFields'],
    queryFn: fetchFilterFields,
    staleTime: 5 * 60_000,
  });

  const createMutation = useMutation({
    mutationFn: createEventSource,
    onSuccess: (created) => {
      messageApi.success('事件来源已创建，请继续配置来源内容', 2);
      setCreateOpen(false);
      setActionError(null);
      createForm.resetFields();
      queryClient.invalidateQueries({ queryKey: ['eventSources'] });
      setEditorState(created);
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const saveMutation = useMutation({
    mutationFn: saveEditor,
    onSuccess: () => {
      messageApi.success('事件来源已保存', 1);
      setEditorState(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['eventSources'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteEventSource,
    onSuccess: () => {
      messageApi.success('事件来源已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['eventSources'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const validateMutation = useMutation({
    mutationFn: (row: EventSourceRow) => validateEventSource(row.id as number),
    onSuccess: (result, row) => {
      if (result.valid) {
        setValidation(null);
        messageApi.success('冻结前校验通过', 2);
      } else {
        setValidation({ label: row.code ?? '', errors: result.errors ?? [] });
      }
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const freezeMutation = useMutation({
    mutationFn: (row: EventSourceRow) => freezeEventSource(row.id as number),
    onSuccess: (release) => {
      messageApi.success(`冻结成功，快照 v${release.versionNo ?? '—'} 已写入 rule_release`, 3);
      setFreezeFor(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['eventSources'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  const unfreezeMutation = useMutation({
    mutationFn: (row: EventSourceRow) => unfreezeEventSource(row.id as number),
    onSuccess: () => {
      messageApi.success('解冻成功，已回到可编辑草稿（冻结快照保留可查）', 3);
      setUnfreezeFor(null);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['eventSources'] });
    },
    onError: (error: Error) => setActionError(toApiError(error)),
  });

  /** 保存编辑：仅名称/描述/筛选条件组/SQL（绑定身份不可变），携带 rowVersion 乐观锁 */
  async function saveEditor(head: HeadFormValues): Promise<void> {
    const row = editorState;
    if (!row) return;
    await updateEventSource(row.id as number, {
      name: head.name,
      description: head.description,
      filterGroupId: head.filterGroupId ?? undefined,
      customSql: head.customSql,
      rowVersion: row.rowVersion ?? 0,
    });
  }

  // 编辑抽屉打开后回填表单（Drawer 内容随 open 挂载，须在挂载后回填）
  useEffect(() => {
    if (editorState) {
      headForm.setFieldsValue({
        name: editorState.name,
        // 契约收紧后响应字段含 null（未设置），表单值域不含 null——统一归一为 undefined
        description: editorState.description ?? undefined,
        filterGroupId: editorState.filterGroupId ?? undefined,
        customSql: editorState.customSql ?? undefined,
      });
    }
  }, [editorState, headForm]);

  const openCreate = () => {
    setActionError(null);
    setCreateOpen(true);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: EventSourceSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<EventSourceRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && EVENT_SOURCE_SORT_FIELDS.has(active.field) ? active.field : undefined;
    if (field && active?.order === 'ascend') {
      next.set('sortField', field);
      next.set('sortOrder', 'asc');
    } else if (field && active?.order === 'descend') {
      next.set('sortField', field);
      next.set('sortOrder', 'desc');
    } else {
      next.delete('sortField');
      next.delete('sortOrder');
    }
    next.delete('page');
    setSearchParams(next);
  };

  const handleSearch = (values: { code?: string; name?: string }) => {
    // 查询按表单条件重算：排序上下文保留、页码归 1（§8.7）
    const next = new URLSearchParams(searchParams);
    const code = (values.code ?? '').trim();
    const name = (values.name ?? '').trim();
    if (code) next.set('code', code);
    else next.delete('code');
    if (name) next.set('name', name);
    else next.delete('name');
    next.delete('page');
    setSearchParams(next);
  };

  // 重置口径（§8.3 D-R1，无期间配置页）：清空全部条件 + 页码归 1 + 自动查询——
  // 条件/排序/分页全部由 URL 驱动，setSearchParams 置空即触发 useQuery 重查
  const handleReset = () => {
    setSearchParams(new URLSearchParams());
  };

  const handlePageChange = (nextPage: number, nextPageSize: number) => {
    const next = new URLSearchParams(searchParams);
    if (nextPage > 1) next.set('page', String(nextPage));
    else next.delete('page');
    if (nextPageSize !== 20) next.set('pageSize', String(nextPageSize));
    else next.delete('pageSize');
    setSearchParams(next);
  };

  const handleCreate = (values: CreateFormValues) => {
    createMutation.mutate({
      code: values.code,
      name: values.name,
      description: values.description,
      sourceMode: values.sourceMode,
      targetType: values.targetType,
      baseView: values.baseView,
      customSql: values.sourceMode === 'SQL_VIEW' ? values.customSql : undefined,
      requestId: generateRequestId(),
    });
  };

  const handleSave = async () => {
    try {
      const head = await headForm.validateFields();
      saveMutation.mutate(head);
    } catch {
      // 表单校验失败时 AntD 已在表单内展示错误
    }
  };

  const columns: TableProps<EventSourceRow>['columns'] = [
    {
      title: '编码',
      dataIndex: 'code',
      key: 'code',
      width: 200,
      ...sortProps('code'),
      // 编码类一键复制（§8.4）
      render: (value: string | undefined) => <Typography.Text copyable>{value}</Typography.Text>,
    },
    { title: '名称', dataIndex: 'name', key: 'name', width: 180, ...sortProps('name') },
    {
      title: '来源模式',
      dataIndex: 'sourceMode',
      key: 'sourceMode',
      width: 110,
      render: (value: string | undefined) => MODE_LABELS[value ?? ''] ?? value ?? '—',
    },
    { title: '基准目标', dataIndex: 'targetType', key: 'targetType', width: 110 },
    { title: '逻辑视图', dataIndex: 'baseView', key: 'baseView', width: 170 },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 90,
      // 状态列居中对齐（§8.4）
      align: 'center',
      ...sortProps('status'),
      render: (status: string | undefined) => <StatusTag status={status ?? ''} />,
    },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.event-sources
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={EVENT_SOURCE_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补）：按 4 个行按钮估宽 */
      width: 300,
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      render: (_, row) =>
        actionsForRow(row, {
          onEdit: () => {
            setActionError(null);
            setEditorState(row);
          },
          onValidate: () => validateMutation.mutate(row),
          onFreeze: () => {
            setActionError(null);
            setFreezeFor(row);
          },
          onUnfreeze: () => {
            setActionError(null);
            setUnfreezeFor(row);
          },
          onPreview: () => {
            setActionError(null);
            setPreviewFor(row);
          },
          onHistory: () => setHistoryFor(row),
          onDelete: () => {
            setActionError(null);
            setDeleteFor(row);
          },
        }),
    },
  ];

  /** 模式一字段解析表（filter-fields 元数据） */
  const fieldColumns: TableProps<FilterFieldMetaRow>['columns'] = [
    { title: '字段名', dataIndex: 'fieldName', key: 'fieldName', width: 160 },
    { title: '类型', dataIndex: 'fieldType', key: 'fieldType', width: 90 },
    {
      title: '长度',
      dataIndex: 'length',
      key: 'length',
      width: 70,
      render: (value: number | undefined) => value ?? '—',
    },
    {
      title: '精度',
      dataIndex: 'precision',
      key: 'precision',
      width: 70,
      render: (value: number | undefined) => value ?? '—',
    },
    {
      title: '说明',
      dataIndex: 'description',
      key: 'description',
      // 长文本单行截断 + 悬浮 Tooltip（§8.4）：Typography.Text ellipsis 取代裸 column.ellipsis
      render: (value: string | undefined) =>
        value ? (
          <Typography.Text ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  return (
    <PageShell
      title="事件来源配置"
      description="目标表或受限 SQL 两种模式、筛选条件、字段解析与冻结；冻结前可用样本记录校验。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
      // 主操作全页唯一置于页头右侧（§8.3）
      extra={
        <Button type="primary" ghost onClick={openCreate}>
          新建事件来源
        </Button>
      }
    >
      {messageContextHolder}
      {!createOpen && !editorState && actionError && (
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
      {validation && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            message={`冻结前校验未通过 · ${validation.label}`}
            errorMessages={validation.errors}
            closable
            onClose={() => setValidation(null)}
          />
        </div>
      )}
      <Form
        layout="inline"
        onFinish={handleSearch}
        initialValues={{ code: codeLike, name: nameLike }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="编码" name="code">
          <Input placeholder="模糊查询" allowClear style={{ width: 160 }} />
        </Form.Item>
        <Form.Item label="名称" name="name">
          <Input placeholder="模糊查询" allowClear style={{ width: 160 }} />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" loading={listQuery.isFetching}>
              查询
            </Button>
            <Button htmlType="button" onClick={handleReset} disabled={listQuery.isFetching}>
              重置
            </Button>
          </Space>
        </Form.Item>
      </Form>
      <Panel>
        <Table<EventSourceRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={tableColumns}
          dataSource={listRows}
          loading={listQuery.isFetching}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1160, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新建
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={handleReset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="新建事件来源" onAction={openCreate} />
            ),
          }}
          pagination={false}
        />
        <ServerPagination
          page={page}
          pageSize={pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={handlePageChange}
        />
      </Panel>

      <Modal
        title="新建事件来源"
        open={createOpen}
        onCancel={() => {
          setCreateOpen(false);
          setActionError(null);
        }}
        onOk={() => createForm.submit()}
        confirmLoading={createMutation.isPending}
        okText="创建"
        destroyOnHidden
      >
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
        <Form<CreateFormValues>
          form={createForm}
          layout="vertical"
          onFinish={handleCreate}
          initialValues={{ sourceMode: 'TARGET_TABLE' }}
          style={{ marginTop: 16 }}
        >
          <Form.Item
            label="编码"
            name="code"
            rules={[{ required: true, message: '请输入事件来源编码' }]}
            extra="全局唯一，创建后不可修改"
          >
            <Input placeholder="如 ES-PAY-ORDER-DEFAULT" />
          </Form.Item>
          <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入事件来源名称' }]}>
            <Input placeholder="如 付款单成交来源" />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea rows={2} placeholder="选填" />
          </Form.Item>
          <Form.Item
            label="来源模式"
            name="sourceMode"
            rules={[{ required: true, message: '请选择来源模式' }]}
            extra="绑定身份（来源模式/基准目标/逻辑视图）创建后不可变"
          >
            <Radio.Group
              optionType="button"
              buttonStyle="solid"
              options={[
                { value: 'TARGET_TABLE', label: '目标表' },
                { value: 'SQL_VIEW', label: 'SQL 视图' },
              ]}
            />
          </Form.Item>
          <Form.Item
            label="基准目标类型"
            name="targetType"
            rules={[{ required: true, message: '请选择基准目标类型' }]}
          >
            <Select
              options={TARGET_TYPE_OPTIONS}
              placeholder="一期仅 PAY_ORDER"
              onChange={() => createForm.setFieldValue('baseView', undefined)}
            />
          </Form.Item>
          <Form.Item
            noStyle
            shouldUpdate={(prev, next) => prev.targetType !== next.targetType || prev.sourceMode !== next.sourceMode}
          >
            {({ getFieldValue }) => (
              <>
                <Form.Item
                  label="逻辑视图"
                  name="baseView"
                  rules={[{ required: true, message: '请选择逻辑视图' }]}
                  extra="须与基准目标类型匹配的 v_tgt_* 逻辑视图"
                >
                  <Select
                    options={(BASE_VIEW_OPTIONS[getFieldValue('targetType')] ?? []).map((view) => ({
                      value: view,
                      label: view,
                    }))}
                    placeholder="先选择基准目标类型"
                    disabled={!getFieldValue('targetType')}
                  />
                </Form.Item>
                {getFieldValue('sourceMode') === 'SQL_VIEW' && (
                  <Form.Item
                    label="受限 SQL"
                    name="customSql"
                    extra="仅单条 SELECT；表白名单 = v_tgt_* 视图；参数仅绑定变量；须含基准表主键且与基准表行 1:1。创建与保存时由后端 SqlGuard 校验。"
                  >
                    <Input.TextArea
                      rows={4}
                      placeholder="SELECT a.*, b.xxx FROM v_tgt_pay_order a JOIN v_tgt_xxx b ON ..."
                      style={{ fontFamily: 'ui-monospace, "SF Mono", Menlo, monospace', fontSize: 12 }}
                    />
                  </Form.Item>
                )}
              </>
            )}
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={editorState ? `事件来源编辑 · ${editorState.code ?? ''}` : '事件来源编辑'}
        open={editorState !== null}
        onClose={() => {
          setEditorState(null);
          setActionError(null);
        }}
        width={880}
        destroyOnHidden
      >
        {editorState && (
          <Spin spinning={saveMutation.isPending}>
            {/* 绑定身份只读展示（契约：sourceMode/targetType/baseView 创建后不可变） */}
            <Descriptions
              size="small"
              column={3}
              bordered
              style={{ marginBottom: 16 }}
              items={[
                { key: 'code', label: '编码', children: editorState.code ?? '—' },
                {
                  key: 'sourceMode',
                  label: '来源模式',
                  children: MODE_LABELS[editorState.sourceMode ?? ''] ?? editorState.sourceMode ?? '—',
                },
                {
                  key: 'status',
                  label: '状态',
                  children: <StatusTag status={editorState.status ?? ''} />,
                },
                { key: 'targetType', label: '基准目标', children: editorState.targetType ?? '—' },
                { key: 'baseView', label: '逻辑视图', children: editorState.baseView ?? '—' },
                {
                  key: 'modeNote',
                  label: '说明',
                  children:
                    editorState.sourceMode === 'SQL_VIEW'
                      ? '受限 SQL 模式（筛选条件组必须为空）'
                      : '目标表模式（可选筛选条件组，空 = 全部记录）',
                },
              ]}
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
            <Form<HeadFormValues> form={headForm} layout="vertical">
              <Form.Item label="名称" name="name" rules={[{ required: true, message: '请输入事件来源名称' }]}>
                <Input placeholder="如 付款单成交来源" />
              </Form.Item>
              <Form.Item label="描述" name="description">
                <Input.TextArea rows={2} placeholder="选填" />
              </Form.Item>
              {editorState.sourceMode === 'TARGET_TABLE' && (
                <>
                  <Form.Item
                    label="筛选条件组（可选）"
                    name="filterGroupId"
                    extra="软引用条件组（在「条件组」页维护条件树）；不选 = 该视图全部记录；逆向账务不经来源条件表达，由冲销事件承载"
                  >
                    <Select
                      showSearch
                      optionFilterProp="label"
                      allowClear
                      placeholder="选择条件组，或留空表示全部记录"
                      style={{ minWidth: 280 }}
                      loading={filterGroupsQuery.isLoading}
                      options={(filterGroupsQuery.data?.list ?? []).map((group) => ({
                        value: group.id as number,
                        label: `${group.code ?? ''} ${group.name ?? ''}`,
                      }))}
                    />
                  </Form.Item>
                  <Panel title={`字段解析 · ${editorState.baseView ?? ''}（只读）`} padded>
                    <Table<FilterFieldMetaRow>
                      rowKey={(row) => row.fieldName ?? String(row.id ?? '')}
                      size="small"
                      columns={fieldColumns}
                      dataSource={filterFieldsQuery.data ?? []}
                      loading={filterFieldsQuery.isLoading}
                      pagination={false}
                      scroll={{ y: 240 }}
                      locale={{ emptyText: <Empty description="暂无字段元数据" /> }}
                    />
                  </Panel>
                </>
              )}
              {editorState.sourceMode === 'SQL_VIEW' && (
                <>
                  <Form.Item
                    label="受限 SQL"
                    name="customSql"
                    extra="仅单条 SELECT；表白名单 = v_tgt_* 视图；参数仅绑定变量；须含基准表主键且与基准表行 1:1。保存时由后端重新校验；冻结前校验覆盖全链（EXPLAIN 代价/扇出探测）。"
                  >
                    <Input.TextArea
                      rows={8}
                      placeholder="SELECT a.*, b.xxx FROM v_tgt_pay_order a JOIN v_tgt_xxx b ON ..."
                      style={{ fontFamily: 'ui-monospace, "SF Mono", Menlo, monospace', fontSize: 12 }}
                    />
                  </Form.Item>
                  <Panel title="字段解析" padded>
                    <Empty
                      image={Empty.PRESENTED_IMAGE_SIMPLE}
                      description="SQL 保存并校验通过后，经行操作「样本预览」查看解析字段与样本行"
                    />
                  </Panel>
                </>
              )}
              <Space>
                <Button type="primary" loading={saveMutation.isPending} onClick={handleSave}>
                  保存
                </Button>
                <Button
                  onClick={() => {
                    setEditorState(null);
                    setActionError(null);
                  }}
                >
                  取消
                </Button>
              </Space>
            </Form>
          </Spin>
        )}
      </Drawer>

      <EventSourcePreviewDrawer
        open={previewFor !== null}
        onClose={() => setPreviewFor(null)}
        sourceId={previewFor?.id}
        sourceMode={previewFor?.sourceMode}
        configLabel={previewFor ? `${previewFor.code ?? ''} ${previewFor.name ?? ''}` : undefined}
      />

      <ReleaseHistoryDrawer
        configType="event_source"
        configId={historyFor?.id}
        configLabel={historyFor ? `${historyFor.code ?? ''} ${historyFor.name ?? ''}` : undefined}
        open={historyFor !== null}
        onClose={() => setHistoryFor(null)}
      />

      <ConfirmDangerModal
        open={freezeFor !== null}
        title={freezeFor ? `确认冻结事件来源「${freezeFor.code ?? ''} ${freezeFor.name ?? ''}」？` : ''}
        description="冻结后配置内容只读，内容与哈希写入不可变快照；修正规则须先解冻并重新冻结。"
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>来源内容（模式二含 SQL 文本与 SHA-256 哈希）内联写入 rule_release 快照，不可修改；</li>
              <li>状态 DRAFT → FROZEN，执行批将按该快照生成凭证；</li>
              <li>冻结前完整性校验未通过时返回 422（错误明细就地展示）。</li>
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
        confirmText="确认冻结"
        onCancel={() => {
          setFreezeFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          freezeMutation.mutate(freezeFor as EventSourceRow);
        }}
      />

      <ConfirmDangerModal
        open={unfreezeFor !== null}
        title={unfreezeFor ? `确认解冻事件来源「${unfreezeFor.code ?? ''} ${unfreezeFor.name ?? ''}」？` : ''}
        description="解冻实际回到可编辑草稿；冻结内容已由快照保留，历史版本可查。"
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>状态 FROZEN → DRAFT（原地解冻），配置恢复可编辑；</li>
              <li>已冻结快照不可变，历史执行批与凭证引用不受影响。</li>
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
        confirmText="确认解冻"
        onCancel={() => {
          setUnfreezeFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          unfreezeMutation.mutate(unfreezeFor as EventSourceRow);
        }}
      />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={deleteFor ? `确认删除事件来源「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？` : ''}
        impact={
          <>
            <ul style={{ margin: 0, paddingLeft: 20 }}>
              <li>物理删除，删除后不可恢复；仅 DRAFT 可删（FROZEN 后端返回 409）；</li>
              <li>被会计事件一对一引用时后端拒绝删除。</li>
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
        confirmText="确认删除"
        onCancel={() => {
          setDeleteFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          deleteMutation.mutate(deleteFor?.id as number);
          setDeleteFor(null);
        }}
      />
    </PageShell>
  );
}

export default EventSourceListPage;
