import { useQuery, useMutation, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import {
  Button,
  Drawer,
  Empty,
  Form,
  Input,
  InputNumber,
  Modal,
  Select,
  Space,
  Spin,
  Switch,
  Table,
  Typography,
  message,
} from 'antd';
import type { TableProps } from 'antd';
import { DatePicker } from 'antd';
import dayjs from 'dayjs';
import type { Dayjs } from 'dayjs';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import ServerPagination from '@/components/server-list/ServerPagination';
import { ListEmptyState, TableColumnSettings, useColumnSettings } from '@/components/server-list';

type ValueSetRow = components['schemas']['ValueSetResponse'];
type ValueSetPage = components['schemas']['PageResponseValueSetResponse'];
type ValueSetItemRow = components['schemas']['ValueSetItemResponse'];
type ValueSetReferenceRow = components['schemas']['ValueSetReferenceResponse'];
type ValueSetCreatePayload = components['schemas']['ValueSetCreateRequest'];
type ValueSetItemPayload = components['schemas']['ValueSetItemCreateRequest'];

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

const DEFINITION_TYPES = [
  { value: 'FREE', label: '自由（FREE）' },
  { value: 'SIMILAR', label: '类似（SIMILAR）' },
  { value: 'STRUCTURED', label: '结构（STRUCTURED）' },
];

const DEFINITION_TYPE_LABELS: Record<string, string> = {
  FREE: '自由',
  SIMILAR: '类似',
  STRUCTURED: '结构',
};

type ValueSetSortField = 'code' | 'name' | 'definitionType' | 'status' | 'version' | 'updatedAt';

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/value-sets，ADR-0010）：页面仅发送白名单键 */
const VALUE_SET_SORT_FIELDS = new Set<string>(['code', 'name', 'definitionType', 'status', 'version', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const VALUE_SET_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'definitionType', title: '定义类型' },
  { key: 'description', title: '描述' },
  { key: 'period', title: '生效区间' },
  { key: 'version', title: '版本' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function fetchValueSets(params: {
  codeLike?: string;
  page?: number;
  pageSize?: number;
  sortField?: ValueSetSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<ValueSetPage> {
  return httpClient.get<ValueSetPage>('/api/v1/value-sets', { query: params });
}

function createValueSet(payload: ValueSetCreatePayload): Promise<ValueSetRow> {
  return httpClient.post<ValueSetRow>('/api/v1/value-sets', { body: payload });
}

function fetchItems(valueSetId: number): Promise<ValueSetItemRow[]> {
  return httpClient.get<ValueSetItemRow[]>(`/api/v1/value-sets/${valueSetId}/items`);
}

function addItem(valueSetId: number, payload: ValueSetItemPayload): Promise<ValueSetItemRow> {
  return httpClient.post<ValueSetItemRow>(`/api/v1/value-sets/${valueSetId}/items`, { body: payload });
}

function updateItem(valueSetId: number, itemId: number, payload: ValueSetItemPayload & { version?: number }): Promise<ValueSetItemRow> {
  return httpClient.put<ValueSetItemRow>(`/api/v1/value-sets/${valueSetId}/items/${itemId}`, { body: payload });
}

function deleteItem(valueSetId: number, itemId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/value-sets/${valueSetId}/items/${itemId}`);
}

function fetchReferences(valueSetId: number): Promise<ValueSetReferenceRow[]> {
  return httpClient.get<ValueSetReferenceRow[]>(`/api/v1/value-sets/${valueSetId}/references`);
}

function disableValueSet(valueSetId: number, version: number): Promise<ValueSetRow> {
  return httpClient.put<ValueSetRow>(`/api/v1/value-sets/${valueSetId}/disable`, { body: { version } });
}

function enableValueSet(valueSetId: number, version: number): Promise<ValueSetRow> {
  return httpClient.put<ValueSetRow>(`/api/v1/value-sets/${valueSetId}/enable`, { body: { version } });
}

function deleteValueSet(valueSetId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/value-sets/${valueSetId}`);
}

/** 停用状态：有截止日期且已到当日（PRD §4.4「截止日期，即值集在当日及之后不可用」） */
function isValueSetDisabled(row: ValueSetRow): boolean {
  if (!row.effectiveTo) return false;
  return !dayjs(row.effectiveTo).isAfter(dayjs(), 'day');
}

function parsePage(search: URLSearchParams): { page: number; pageSize: number } {
  const page = Number.parseInt(search.get('page') ?? '', 10);
  const pageSize = Number.parseInt(search.get('pageSize') ?? '', 10);
  return {
    page: Number.isFinite(page) && page > 0 ? page : 1,
    pageSize: Number.isFinite(pageSize) && pageSize > 0 ? pageSize : 20,
  };
}

interface CreateFormValues {
  code: string;
  name: string;
  definitionType?: string;
  description?: string;
  effectiveRange?: [Dayjs, Dayjs];
}

function ValueSetListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const codeLike = searchParams.get('codeLike') ?? '';
  const { page, pageSize } = parsePage(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && VALUE_SET_SORT_FIELDS.has(sortFieldParam) ? (sortFieldParam as ValueSetSortField) : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.value-sets，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('value-sets', VALUE_SET_COLUMN_META);

  const [createOpen, setCreateOpen] = useState(false);
  const [itemsFor, setItemsFor] = useState<ValueSetRow | null>(null);
  const [referencesFor, setReferencesFor] = useState<ValueSetRow | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [disableFor, setDisableFor] = useState<ValueSetRow | null>(null);
  const [deleteFor, setDeleteFor] = useState<ValueSetRow | null>(null);
  const [createForm] = Form.useForm<CreateFormValues>();
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['valueSets', codeLike, page, pageSize, sortField, sortOrder],
    queryFn: () => fetchValueSets({ codeLike: codeLike || undefined, page, pageSize, sortField, sortOrder }),
    placeholderData: keepPreviousData,
  });

  const listRows = listQuery.data?.list ?? [];
  // 空态两态判定（§8.6）：仅 codeLike 属筛选条件（page/pageSize/sortField 不算）
  const hasFilter = codeLike !== '';

  const createMutation = useMutation({
    mutationFn: createValueSet,
    onSuccess: () => {
      messageApi.success('值集已创建', 1);
      setCreateOpen(false);
      setActionError(null);
      createForm.resetFields();
      queryClient.invalidateQueries({ queryKey: ['valueSets'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const disableMutation = useMutation({
    mutationFn: ({ id, version }: { id: number; version: number }) => disableValueSet(id, version),
    onSuccess: () => {
      messageApi.success('值集已停用', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['valueSets'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const enableMutation = useMutation({
    mutationFn: ({ id, version }: { id: number; version: number }) => enableValueSet(id, version),
    onSuccess: () => {
      messageApi.success('值集已启用', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['valueSets'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteValueSet,
    onSuccess: () => {
      messageApi.success('值集已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['valueSets'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const openCreate = () => {
    setActionError(null);
    setCreateOpen(true);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复；URL 仅传 sortField 时按后端口径显示升序 */
  const sortProps = (field: ValueSetSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<ValueSetRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && VALUE_SET_SORT_FIELDS.has(active.field) ? active.field : undefined;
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

  const columns: TableProps<ValueSetRow>['columns'] = [
    {
      title: '编码',
      dataIndex: 'code',
      key: 'code',
      width: 200,
      ...sortProps('code'),
      // 编码类一键复制（§8.4）
      render: (value: string | undefined) => <Typography.Text copyable>{value}</Typography.Text>,
    },
    { title: '名称', dataIndex: 'name', key: 'name', width: 200, ...sortProps('name') },
    {
      title: '定义类型',
      dataIndex: 'definitionType',
      key: 'definitionType',
      width: 120,
      ...sortProps('definitionType'),
      render: (value: string | undefined) => DEFINITION_TYPE_LABELS[value ?? ''] ?? value ?? '—',
    },
    {
      title: '描述',
      dataIndex: 'description',
      key: 'description',
      // 长文本单行截断 + 悬浮 Tooltip（§8.4）：Typography.Text ellipsis 取代裸 column.ellipsis
      render: (value: string | null | undefined) =>
        value ? (
          <Typography.Text ellipsis={{ tooltip: true }} style={{ maxWidth: '100%' }}>
            {value}
          </Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '生效区间',
      key: 'period',
      width: 220,
      render: (_, row) => {
        const from = row.effectiveFrom ?? '';
        const to = row.effectiveTo ? `, ${row.effectiveTo})` : ', ∞)';
        return `${from ? `[${from}` : '(—'}${to}`;
      },
    },
    { title: '版本', dataIndex: 'version', key: 'version', width: 80, ...sortProps('version') },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.value-sets
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={VALUE_SET_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补，B2 修订轮）：按 4 个行按钮估宽 */
      width: 190,
      // 操作列固定右侧（§8.4），配合 scroll.x；主标识列不做 fixed:left——常规桌面宽度无横向滚动时该条件未触发
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          <RowAction tone="edit" onClick={() => setItemsFor(row)}>
            维护值项
          </RowAction>
          <RowAction onClick={() => setReferencesFor(row)}>
            引用查询
          </RowAction>
          {isValueSetDisabled(row) ? (
            <RowAction tone="edit" onClick={() => enableMutation.mutate({ id: row.id as number, version: row.version ?? 0 })}>
              启用
            </RowAction>
          ) : (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setDisableFor(row);
              }}
            >
              停用
            </RowAction>
          )}
          <RowAction
            tone="danger"
            onClick={() => {
              setActionError(null);
              setDeleteFor(row);
            }}
          >
            删除
          </RowAction>
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  const handleSearch = (formCodeLike: string) => {
    // 查询按表单条件重算：排序上下文保留、页码归 1（§8.7）
    const next = new URLSearchParams(searchParams);
    const trimmed = formCodeLike.trim();
    if (trimmed) next.set('codeLike', trimmed);
    else next.delete('codeLike');
    next.delete('page');
    setSearchParams(next);
  };

  // 重置口径（§8.3 D-R1，无期间配置页）：清空全部条件 + 页码归 1 + 自动查询——
  // 条件/排序/分页全部由 URL 驱动，setSearchParams 置空即触发 useQuery 重查
  const handleReset = () => {
    setSearchParams(new URLSearchParams());
  };

  const handleCreate = (values: CreateFormValues) => {
    createMutation.mutate({
      code: values.code,
      name: values.name,
      definitionType: values.definitionType ?? 'FREE',
      description: values.description?.trim() || undefined,
      effectiveFrom: values.effectiveRange?.[0]?.format('YYYY-MM-DD'),
      effectiveTo: values.effectiveRange?.[1]?.format('YYYY-MM-DD'),
      requestId: generateRequestId(),
    });
  };

  return (
    <PageShell
      title="值集字典"
      description="值集与值项维护：新建、维护值项、停用、引用查看；删除/停用前确认影响范围。"
      fill
      extra={
        // 主操作（§8.3）：全页唯一，置于页头右侧（B3b 收口，与铺开页对齐）
        <Button type="primary" ghost onClick={openCreate}>
          新建值集
        </Button>
      }
    >
      {messageContextHolder}
      {!createOpen && actionError && (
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
      <Form
        layout="inline"
        onFinish={(values: { codeLike?: string }) => handleSearch(values.codeLike ?? '')}
        initialValues={{ codeLike }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="值集编码" name="codeLike">
          <Input placeholder="模糊查询" allowClear style={{ width: 200 }} />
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
        <Table<ValueSetRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={tableColumns}
          dataSource={listRows}
          loading={listQuery.isFetching}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1200, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新建
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={handleReset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="新建值集" onAction={openCreate} />
            ),
          }}
          pagination={false}
        />
        <ServerPagination
          page={page}
          pageSize={pageSize}
          total={listQuery.data?.total ?? 0}
          onChange={(nextPage, nextPageSize) => {
            const next = new URLSearchParams(searchParams);
            if (nextPage > 1) next.set('page', String(nextPage));
            else next.delete('page');
            if (nextPageSize !== 20) next.set('pageSize', String(nextPageSize));
            else next.delete('pageSize');
            setSearchParams(next);
          }}
        />
      </Panel>

      <Modal
        title="新建值集"
        open={createOpen}
        onCancel={() => {
          setCreateOpen(false);
          setActionError(null);
        }}
        onOk={() => createForm.submit()}
        confirmLoading={createMutation.isPending}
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
          initialValues={{ definitionType: 'FREE' }}
          style={{ marginTop: 16 }}
        >
          <Form.Item label="值集编码" name="code" rules={[{ required: true, message: '请输入值集编码' }]}>
            <Input placeholder="如 PAY_DIRECTION" />
          </Form.Item>
          <Form.Item label="值集名称" name="name" rules={[{ required: true, message: '请输入值集名称' }]}>
            <Input placeholder="如 收付方向" />
          </Form.Item>
          <Form.Item label="定义类型" name="definitionType" rules={[{ required: true }]}>
            <Select options={DEFINITION_TYPES} />
          </Form.Item>
          <Form.Item label="描述" name="description">
            <Input.TextArea rows={2} maxLength={512} />
          </Form.Item>
          <Form.Item label="生效区间" name="effectiveRange">
            <DatePicker.RangePicker format="YYYY-MM-DD" style={{ width: '100%' }} />
          </Form.Item>
        </Form>
      </Modal>

      <ValueSetItemDrawer valueSet={itemsFor} onClose={() => setItemsFor(null)} />
      <ValueSetReferenceDrawer valueSet={referencesFor} onClose={() => setReferencesFor(null)} />

      <ConfirmDangerModal
        open={disableFor !== null}
        title={
          disableFor
            ? `确认停用值集「${disableFor.code ?? ''} ${disableFor.name ?? ''}」？`
            : ''
        }
        impact={
          <>
            停用后不再被新配置引用，历史引用仍可读。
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
        confirmText="确认停用"
        onCancel={() => {
          setDisableFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          disableMutation.mutate({
            id: disableFor?.id as number,
            version: disableFor?.version ?? 0,
          });
          setDisableFor(null);
        }}
      />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={
          deleteFor
            ? `确认删除值集「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？`
            : ''
        }
        impact={
          <>
            删除将级联删除其全部值项；被引用的值集不可删除，删除后不可恢复。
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

interface ItemFormValues {
  itemCode: string;
  itemLabel: string;
  displayOrder?: number;
  enabled?: boolean;
}

function ValueSetItemDrawer({ valueSet, onClose }: { valueSet: ValueSetRow | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [itemForm] = Form.useForm<ItemFormValues>();
  const [editingId, setEditingId] = useState<number | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteItemFor, setDeleteItemFor] = useState<ValueSetItemRow | null>(null);
  const [messageApi, messageContextHolder] = message.useMessage();

  const valueSetId = valueSet?.id;

  const itemsQuery = useQuery({
    queryKey: ['valueSetItems', valueSetId],
    queryFn: () => fetchItems(valueSetId as number),
    enabled: valueSetId !== undefined,
  });

  const addMutation = useMutation({
    mutationFn: (payload: ValueSetItemPayload) => addItem(valueSetId as number, payload),
    onSuccess: () => {
      messageApi.success('值项已添加', 1);
      setActionError(null);
      itemForm.resetFields();
      queryClient.invalidateQueries({ queryKey: ['valueSetItems', valueSetId] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: ValueSetItemPayload & { version?: number }) =>
      updateItem(valueSetId as number, editingId as number, payload),
    onSuccess: () => {
      messageApi.success('值项已更新', 1);
      setActionError(null);
      itemForm.resetFields();
      setEditingId(null);
      queryClient.invalidateQueries({ queryKey: ['valueSetItems', valueSetId] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const deleteMutation = useMutation({
    mutationFn: (itemId: number) => deleteItem(valueSetId as number, itemId),
    onSuccess: () => {
      messageApi.success('值项已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['valueSetItems', valueSetId] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const handleSubmitItem = (values: ItemFormValues) => {
    const payload: ValueSetItemPayload & { version?: number } = {
      itemCode: values.itemCode,
      itemLabel: values.itemLabel,
      displayOrder: values.displayOrder ?? 0,
      enabled: values.enabled ?? true,
    };
    if (editingId !== null) {
      const current = (itemsQuery.data ?? []).find((item) => item.id === editingId);
      payload.version = current?.version ?? 0;
      updateMutation.mutate(payload);
    } else {
      addMutation.mutate(payload);
    }
  };

  const startEdit = (item: ValueSetItemRow) => {
    setEditingId(item.id ?? null);
    setActionError(null);
    itemForm.setFieldsValue({
      itemCode: item.itemCode,
      itemLabel: item.itemLabel,
      displayOrder: item.displayOrder,
      enabled: item.enabled,
    });
  };

  const columns: TableProps<ValueSetItemRow>['columns'] = [
    { title: '值项编码', dataIndex: 'itemCode', key: 'itemCode', width: 160 },
    { title: '显示名', dataIndex: 'itemLabel', key: 'itemLabel', width: 200 },
    { title: '顺序', dataIndex: 'displayOrder', key: 'displayOrder', width: 80 },
    {
      title: '显示',
      dataIndex: 'enabled',
      key: 'enabled',
      width: 80,
      render: (enabled: boolean | undefined) => (enabled ? '是' : '否'),
    },
    {
      title: '操作',
      key: 'actions',
      width: 140,
      render: (_, item) => (
        <RowActions>
          <RowAction tone="edit" onClick={() => startEdit(item)}>
            编辑
          </RowAction>
          <RowAction
            tone="danger"
            onClick={() => {
              setActionError(null);
              setDeleteItemFor(item);
            }}
          >
            删除
          </RowAction>
        </RowActions>
      ),
    },
  ];

  return (
    <Drawer
      title={valueSet ? `值项维护 · ${valueSet.code ?? ''} ${valueSet.name ?? ''}` : '值项维护'}
      open={valueSet !== null}
      onClose={() => {
        setActionError(null);
        onClose();
      }}
      width={720}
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
      <Form<ItemFormValues>
        form={itemForm}
        layout="inline"
        onFinish={handleSubmitItem}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="值项编码" name="itemCode" rules={[{ required: true, message: '请输入值项编码' }]}>
          <Input placeholder="如 PAY" style={{ width: 140 }} />
        </Form.Item>
        <Form.Item label="显示名" name="itemLabel" rules={[{ required: true, message: '请输入显示名' }]}>
          <Input placeholder="如 支付" style={{ width: 140 }} />
        </Form.Item>
        <Form.Item label="顺序" name="displayOrder">
          <InputNumber min={0} style={{ width: 90 }} />
        </Form.Item>
        <Form.Item label="显示" name="enabled" valuePropName="checked" initialValue={true}>
          <Switch />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit" loading={addMutation.isPending || updateMutation.isPending}>
              {editingId !== null ? '保存修改' : '添加'}
            </Button>
            {editingId !== null && (
              <Button
                htmlType="button"
                onClick={() => {
                  setEditingId(null);
                  setActionError(null);
                  itemForm.resetFields();
                }}
              >
                取消编辑
              </Button>
            )}
          </Space>
        </Form.Item>
      </Form>
      {itemsQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : (
        <Table<ValueSetItemRow>
          rowKey={(row) => row.id ?? row.itemCode ?? ''}
          columns={columns}
          dataSource={itemsQuery.data ?? []}
          pagination={false}
          size="small"
          locale={{ emptyText: <Empty description="暂无值项" /> }}
        />
      )}

      <ConfirmDangerModal
        open={deleteItemFor !== null}
        title={
          deleteItemFor
            ? `确认删除值项「${deleteItemFor.itemCode ?? ''} ${deleteItemFor.itemLabel ?? ''}」？`
            : ''
        }
        impact={
          <>
            删除后不可恢复；被映射定义引用的值项后端将拒绝删除。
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
          setDeleteItemFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          deleteMutation.mutate(deleteItemFor?.id as number);
          setDeleteItemFor(null);
        }}
      />
    </Drawer>
  );
}

const REFERENCE_TYPE_LABELS: Record<string, string> = {
  data_rule: '数据规则',
  mapping_def: '映射定义',
};

/** 引用查询抽屉（P2-08）：展示引用该值集的配置对象清单，当前版本暂无引用方。 */
function ValueSetReferenceDrawer({ valueSet, onClose }: { valueSet: ValueSetRow | null; onClose: () => void }) {
  const valueSetId = valueSet?.id;

  const referencesQuery = useQuery({
    queryKey: ['valueSetReferences', valueSetId],
    queryFn: () => fetchReferences(valueSetId as number),
    enabled: valueSetId !== undefined,
  });

  const columns: TableProps<ValueSetReferenceRow>['columns'] = [
    {
      title: '引用方类型',
      dataIndex: 'objectType',
      key: 'objectType',
      width: 140,
      render: (value: string | undefined) => REFERENCE_TYPE_LABELS[value ?? ''] ?? value ?? '—',
    },
    { title: '对象编码', dataIndex: 'objectCode', key: 'objectCode', width: 200 },
    { title: '对象名称', dataIndex: 'objectName', key: 'objectName', width: 200 },
    { title: '版本', dataIndex: 'version', key: 'version', width: 80 },
  ];

  return (
    <Drawer
      title={valueSet ? `引用查询 · ${valueSet.code ?? ''} ${valueSet.name ?? ''}` : '引用查询'}
      open={valueSet !== null}
      onClose={onClose}
      width={720}
    >
      {referencesQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : (
        <Table<ValueSetReferenceRow>
          rowKey={(row) => `${row.objectType ?? ''}-${row.objectCode ?? ''}-${row.version ?? ''}`}
          columns={columns}
          dataSource={referencesQuery.data ?? []}
          pagination={false}
          size="small"
          locale={{ emptyText: <Empty description="暂无引用方" /> }}
        />
      )}
    </Drawer>
  );
}

export default ValueSetListPage;
