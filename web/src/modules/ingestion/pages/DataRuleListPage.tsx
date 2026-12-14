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
  Tag,
  Typography,
  message,
} from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import { RowAction, RowActions } from '@/components/RowAction';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import StatusTag from '@/components/StatusTag';
import ServerPagination from '@/components/server-list/ServerPagination';
import { ListEmptyState, TableColumnSettings, useColumnSettings } from '@/components/server-list';
import DataRuleVersionDrawer from '../components/DataRuleVersionDrawer';

type DataRuleRow = components['schemas']['DataRuleResponse'];
type DataRulePage = components['schemas']['PageResponseDataRuleResponse'];
type DataRuleFieldRow = components['schemas']['DataRuleFieldResponse'];
type DataRulePayload = components['schemas']['DataRuleCreateRequest'];
type DataRuleFieldPayload = components['schemas']['DataRuleFieldCreateRequest'];
/** 接口字段行（来源字段候选，生成类型） */
type InterfaceFieldRow = components['schemas']['InterfaceFieldDefResponse'];
/** 目标字段元数据（filter_field_meta 白名单，生成类型） */
type FilterFieldMetaRow = components['schemas']['FilterFieldMetaResponse'];

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

const SOURCE_TYPE_OPTIONS = [
  { value: 'SOURCE_FIELD', label: '来源字段（SOURCE_FIELD）' },
  { value: 'CONSTANT', label: '常数（CONSTANT）' },
  { value: 'MAPPING', label: '映射定义（MAPPING）' },
];

const SOURCE_TYPE_LABELS: Record<string, string> = {
  SOURCE_FIELD: '来源字段',
  CONSTANT: '常数',
  MAPPING: '映射',
};

const TARGET_TYPE_OPTIONS = [{ value: 'PAY_ORDER', label: '支付订单（PAY_ORDER）' }];

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/data-rules，ADR-0010）：页面仅发送白名单键 */
type DataRuleSortField = 'code' | 'name' | 'status' | 'rowVersion' | 'updatedAt';

const DATA_RULE_SORT_FIELDS = new Set<string>(['code', 'name', 'status', 'rowVersion', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const DATA_RULE_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'status', title: '状态' },
  { key: 'interfaceId', title: '绑定接口' },
  { key: 'targetType', title: '目标类型' },
  { key: 'updateExisting', title: '插入/更新' },
  { key: 'description', title: '描述' },
  { key: 'rowVersion', title: '版本' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function fetchRules(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
  sortField?: DataRuleSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<DataRulePage> {
  return httpClient.get<DataRulePage>('/api/v1/data-rules', { query: params });
}

function createRule(payload: DataRulePayload): Promise<DataRuleRow> {
  return httpClient.post<DataRuleRow>('/api/v1/data-rules', { body: payload });
}

function updateRule(id: number, payload: components['schemas']['DataRuleUpdateRequest']): Promise<DataRuleRow> {
  return httpClient.put<DataRuleRow>(`/api/v1/data-rules/${id}`, { body: payload });
}

function deleteRule(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/data-rules/${id}`);
}

function fetchRuleFields(ruleId: number): Promise<DataRuleFieldRow[]> {
  return httpClient.get<DataRuleFieldRow[]>(`/api/v1/data-rules/${ruleId}/fields`);
}

function addRuleField(ruleId: number, payload: DataRuleFieldPayload): Promise<DataRuleFieldRow> {
  return httpClient.post<DataRuleFieldRow>(`/api/v1/data-rules/${ruleId}/fields`, { body: payload });
}

function updateRuleField(
  ruleId: number,
  fieldId: number,
  payload: components['schemas']['DataRuleFieldUpdateRequest'],
): Promise<DataRuleFieldRow> {
  return httpClient.put<DataRuleFieldRow>(`/api/v1/data-rules/${ruleId}/fields/${fieldId}`, { body: payload });
}

function deleteRuleField(ruleId: number, fieldId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/data-rules/${ruleId}/fields/${fieldId}`);
}

/** 发布数据规则（DRAFT→FROZEN，生成不可变快照）；无请求体（操作人走会话缺省） */
function publishRule(id: number): Promise<components['schemas']['DataRuleVersionResponse']> {
  return httpClient.post<components['schemas']['DataRuleVersionResponse']>(`/api/v1/data-rules/${id}/publish`);
}

/** 解冻数据规则回草稿（FROZEN/DISABLED→DRAFT，原地 CAS） */
function unfreezeRule(id: number): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/data-rules/${id}/unfreeze`);
}

/** 停用数据规则（FROZEN→DISABLED） */
function disableRule(id: number): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/data-rules/${id}/disable`);
}

/** 目标字段候选（filter_field_meta 白名单，v_tgt_pay_order 暴露字段） */
function fetchFilterFields(): Promise<FilterFieldMetaRow[]> {
  return httpClient.get<FilterFieldMetaRow[]>('/api/v1/filter-fields');
}

/** 来源字段候选（绑定接口的字段定义） */
function fetchInterfaceFields(interfaceId: number): Promise<InterfaceFieldRow[]> {
  return httpClient.get<InterfaceFieldRow[]>(`/api/v1/interfaces/${interfaceId}/fields`);
}

/** 条件组候选（记录级筛选门控） */
function fetchFilterGroups(): Promise<components['schemas']['PageResponseFilterGroupResponse']> {
  return httpClient.get<components['schemas']['PageResponseFilterGroupResponse']>('/api/v1/filter-groups', {
    query: { page: 1, pageSize: 200 },
  });
}

/** 映射定义候选（MAPPING 取值） */
function fetchMappings(): Promise<components['schemas']['PageResponseMappingDefResponse']> {
  return httpClient.get<components['schemas']['PageResponseMappingDefResponse']>('/api/v1/mappings', {
    query: { page: 1, pageSize: 200 },
  });
}

function parsePage(search: URLSearchParams): { page: number; pageSize: number } {
  const page = Number.parseInt(search.get('page') ?? '', 10);
  const pageSize = Number.parseInt(search.get('pageSize') ?? '', 10);
  return {
    page: Number.isFinite(page) && page > 0 ? page : 1,
    pageSize: Number.isFinite(pageSize) && pageSize > 0 ? pageSize : 20,
  };
}

/** 从统一错误体提取校验明细（details.errors），无明细时退回 message */
function extractErrorMessages(error: unknown): string[] {
  if (error instanceof ApiError) {
    const errors = error.details?.errors;
    if (Array.isArray(errors)) {
      return errors.map((item) => {
        if (item && typeof item === 'object') {
          const e = item as { targetField?: string; message?: string };
          return e.targetField ? `${e.targetField}：${e.message ?? ''}` : (e.message ?? '');
        }
        return String(item);
      });
    }
    return [error.message];
  }
  return [error instanceof Error ? error.message : String(error)];
}

/** 归一化为 ApiError：保留统一错误体 code/details/traceId，普通 Error 包装为内部错误 */
function toApiError(error: unknown): ApiError {
  if (error instanceof ApiError) {
    return error;
  }
  return new ApiError(0, {
    code: 'COMMON_INTERNAL_ERROR',
    message: error instanceof Error ? error.message : String(error),
  });
}

interface DataRuleFormValues {
  code: string;
  name: string;
  description?: string;
  targetType: string;
  interfaceId?: number;
  filterGroupId?: number;
  updateExisting?: boolean;
}

function DataRuleListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const code = searchParams.get('code') ?? '';
  const name = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePage(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && DATA_RULE_SORT_FIELDS.has(sortFieldParam) ? (sortFieldParam as DataRuleSortField) : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.data-rules，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('data-rules', DATA_RULE_COLUMN_META);

  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<DataRuleRow | null>(null);
  const [fieldsFor, setFieldsFor] = useState<DataRuleRow | null>(null);
  const [ruleForm] = Form.useForm<DataRuleFormValues>();
  const [ruleError, setRuleError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFor, setDeleteFor] = useState<DataRuleRow | null>(null);
  const [publishFor, setPublishFor] = useState<DataRuleRow | null>(null);
  const [unfreezeFor, setUnfreezeFor] = useState<DataRuleRow | null>(null);
  const [disableFor, setDisableFor] = useState<DataRuleRow | null>(null);
  const [versionsFor, setVersionsFor] = useState<DataRuleRow | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['dataRules', code, name, page, pageSize, sortField, sortOrder],
    queryFn: () =>
      fetchRules({ code: code || undefined, name: name || undefined, page, pageSize, sortField, sortOrder }),
    placeholderData: keepPreviousData,
  });

  const listRows = listQuery.data?.list ?? [];
  // 空态两态判定（§8.6）：仅 code/name 属筛选条件（page/pageSize/sortField 不算）
  const hasFilter = code !== '' || name !== '';

  const createMutation = useMutation({
    mutationFn: createRule,
    onSuccess: () => {
      messageApi.success('数据规则已创建', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['dataRules'] });
    },
    onError: (error: unknown) => setRuleError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: components['schemas']['DataRuleUpdateRequest']) =>
      updateRule(editing?.id as number, payload),
    onSuccess: () => {
      messageApi.success('数据规则已更新', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['dataRules'] });
    },
    onError: (error: unknown) => setRuleError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteRule,
    onSuccess: () => {
      messageApi.success('数据规则已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRules'] });
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  // 发布（DRAFT→FROZEN，生成不可变发布快照）；校验失败 422 由统一错误体展示明细
  const publishMutation = useMutation({
    mutationFn: publishRule,
    onSuccess: (version) => {
      messageApi.success(`数据规则已发布（v${version.versionNo ?? '—'}）`, 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRules'] });
      queryClient.invalidateQueries({ queryKey: ['dataRuleVersions'] });
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  // 解冻（FROZEN/DISABLED→DRAFT，原地 CAS 回草稿，历史版本保留）
  const unfreezeMutation = useMutation({
    mutationFn: unfreezeRule,
    onSuccess: () => {
      messageApi.success('数据规则已解冻回草稿', 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRules'] });
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  // 停用（FROZEN→DISABLED，停用后不再被执行批次选择）
  const disableMutation = useMutation({
    mutationFn: disableRule,
    onSuccess: () => {
      messageApi.success('数据规则已停用', 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRules'] });
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  const closeForm = () => {
    setFormOpen(false);
    setEditing(null);
    setRuleError(null);
    ruleForm.resetFields();
  };

  const openCreate = () => {
    setEditing(null);
    setFormOpen(true);
  };

  const openEdit = (row: DataRuleRow) => {
    setEditing(row);
    setFormOpen(true);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: DataRuleSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<DataRuleRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && DATA_RULE_SORT_FIELDS.has(active.field) ? active.field : undefined;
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

  const handleSubmit = (values: DataRuleFormValues) => {
    const payload = {
      code: values.code,
      name: values.name,
      description: values.description?.trim() || undefined,
      filterGroupId: values.filterGroupId,
      updateExisting: values.updateExisting ?? false,
    };
    if (editing) {
      updateMutation.mutate({ ...payload, rowVersion: editing.rowVersion ?? 0 });
    } else {
      createMutation.mutate({
        ...payload,
        interfaceId: values.interfaceId as number,
        targetType: values.targetType,
        requestId: generateRequestId(),
      });
    }
  };

  const columns: TableProps<DataRuleRow>['columns'] = [
    {
      title: '编码',
      dataIndex: 'code',
      key: 'code',
      width: 180,
      ...sortProps('code'),
      // 编码类一键复制（§8.4）
      render: (value: string | undefined) => <Typography.Text copyable>{value}</Typography.Text>,
    },
    { title: '名称', dataIndex: 'name', key: 'name', width: 180, ...sortProps('name') },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      // 状态列居中对齐（§8.4）
      align: 'center',
      ...sortProps('status'),
      render: (value: string | undefined) => (value ? <StatusTag status={value} /> : '—'),
    },
    { title: '绑定接口', dataIndex: 'interfaceId', key: 'interfaceId', width: 90 },
    { title: '目标类型', dataIndex: 'targetType', key: 'targetType', width: 110 },
    {
      title: '插入/更新',
      dataIndex: 'updateExisting',
      key: 'updateExisting',
      width: 90,
      render: (value: boolean | undefined) => (value ? '可更新' : '仅插入'),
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
    { title: '版本', dataIndex: 'rowVersion', key: 'rowVersion', width: 70, ...sortProps('rowVersion') },
    {
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.data-rules
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={DATA_RULE_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补）：按 5 个行按钮估宽 */
      width: 300,
      // 操作列固定右侧（§8.4），配合 scroll.x
      fixed: 'right',
      render: (_, row) => (
        <RowActions>
          {row.status === 'DRAFT' && (
            <RowAction tone="edit" onClick={() => openEdit(row)}>
              编辑
            </RowAction>
          )}
          <RowAction tone="edit" onClick={() => setFieldsFor(row)}>
            维护字段
          </RowAction>
          {row.status === 'DRAFT' && (
            <RowAction
              tone="edit"
              onClick={() => {
                setActionError(null);
                setPublishFor(row);
              }}
            >
              发布
            </RowAction>
          )}
          {(row.status === 'FROZEN' || row.status === 'DISABLED') && (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setUnfreezeFor(row);
              }}
            >
              解冻
            </RowAction>
          )}
          {row.status === 'FROZEN' && (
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
          <RowAction onClick={() => setVersionsFor(row)}>
            版本
          </RowAction>
          {row.status === 'DRAFT' && (
            <RowAction
              tone="danger"
              onClick={() => {
                setActionError(null);
                setDeleteFor(row);
              }}
            >
              删除
            </RowAction>
          )}
        </RowActions>
      ),
    },
  ];

  // 列设置过滤（§8.4）：以 hiddenKeys 过滤传入 Table 的 columns
  const tableColumns = columns.filter((c) => !hiddenKeys.has(String(c.key)));

  const handleSearch = (values: { code?: string; name?: string }) => {
    // 查询按表单条件重算：排序上下文保留、页码归 1（§8.7）
    const next = new URLSearchParams(searchParams);
    const nextCode = values.code?.trim();
    const nextName = values.name?.trim();
    if (nextCode) next.set('code', nextCode);
    else next.delete('code');
    if (nextName) next.set('name', nextName);
    else next.delete('name');
    next.delete('page');
    setSearchParams(next);
  };

  // 重置口径（§8.3 D-R1，无期间配置页）：清空全部条件 + 页码归 1 + 自动查询——
  // 条件/排序/分页全部由 URL 驱动，setSearchParams 置空即触发 useQuery 重查
  const handleReset = () => {
    setSearchParams(new URLSearchParams());
  };

  return (
    <PageShell
      title="数据规则"
      description="字段传递、取值、符号、插入/更新方式与绑定目标表；发布后冻结，修改须解冻回草稿。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
      // 主操作全页唯一置于页头右侧（§8.3）
      extra={
        <Button type="primary" ghost onClick={openCreate}>
          新建数据规则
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
      <Form
        layout="inline"
        onFinish={handleSearch}
        initialValues={{ code, name }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="规则编码" name="code">
          <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item label="规则名称" name="name">
          <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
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
        <Table<DataRuleRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={tableColumns}
          dataSource={listRows}
          loading={listQuery.isFetching}
          scroll={
            // 固定可视区（§8.4 增补）：scroll.y 仅用于触发 rc-table 固定表头模式，
            // 表格体实际高度由 skin `.fmp4-page-shell--fill` 的 flex 链接管
            { x: 1300, y: 240 }
          }
          onChange={handleTableChange}
          locale={{
            // 空态两态（§8.6）：URL 存在任一筛选条件且结果空 → no-result；无条件且空 → no-data 引导新建
            emptyText: hasFilter ? (
              <ListEmptyState type="no-result" onReset={handleReset} />
            ) : (
              <ListEmptyState type="no-data" actionLabel="新建数据规则" onAction={openCreate} />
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
        title={editing ? '编辑数据规则' : '新建数据规则'}
        open={formOpen}
        onCancel={closeForm}
        onOk={() => ruleForm.submit()}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
        destroyOnHidden
      >
        {ruleError && (
          <div style={{ marginTop: 16 }}>
            <ErrorAlert
              code={ruleError.code}
              message="数据规则保存失败"
              errorMessages={extractErrorMessages(ruleError)}
              traceId={ruleError.traceId ?? undefined}
              closable
              onClose={() => setRuleError(null)}
            />
          </div>
        )}
        <DataRuleForm form={ruleForm} editing={editing} onFinish={handleSubmit} />
      </Modal>

      <DataRuleFieldDrawer dataRule={fieldsFor} onClose={() => setFieldsFor(null)} />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={deleteFor ? `确认删除数据规则「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？` : ''}
        impact={
          <>
            将同时删除其全部字段传递行，删除后不可恢复；已有发布版本历史的规则不可删除。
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

      {/* 发布（冻结语义，危险动作二次确认）——生成不可变发布快照并迁移 FROZEN */}
      <ConfirmDangerModal
        open={publishFor !== null}
        title={publishFor ? `确认发布数据规则「${publishFor.code ?? ''} ${publishFor.name ?? ''}」？` : ''}
        description="发布将执行全量校验并生成不可变发布版本。"
        impact={
          <>
            发布后规则内容只读：修改须先解冻回草稿（历史内容由发布版本保留）；校验失败
            （字段完整性、目标必输字段、引用有效性）将以 422 返回完整明细。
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
        confirmText="确认发布"
        onCancel={() => {
          setPublishFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          publishMutation.mutate(publishFor?.id as number);
          setPublishFor(null);
        }}
      />

      {/* 解冻（原地 CAS 回草稿，历史版本保留） */}
      <ConfirmDangerModal
        open={unfreezeFor !== null}
        title={unfreezeFor ? `确认解冻数据规则「${unfreezeFor.code ?? ''} ${unfreezeFor.name ?? ''}」？` : ''}
        description="解冻为原地迁移（FROZEN/DISABLED→DRAFT），不新建行。"
        impact={
          <>
            解冻后规则回到可编辑草稿；已发布版本内容由版本快照保留，执行方将按最新发布版本执行。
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
          unfreezeMutation.mutate(unfreezeFor?.id as number);
          setUnfreezeFor(null);
        }}
      />

      {/* 停用（FROZEN→DISABLED，停用后不再被执行批次选择） */}
      <ConfirmDangerModal
        open={disableFor !== null}
        title={disableFor ? `确认停用数据规则「${disableFor.code ?? ''} ${disableFor.name ?? ''}」？` : ''}
        description="停用后数据规则不再被执行批次选择。"
        impact={
          <>
            停用后须重新发布才可恢复执行；重新编辑须经解冻回草稿（历史版本保留）。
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
          disableMutation.mutate(disableFor?.id as number);
          setDisableFor(null);
        }}
      />

      {/* 发布版本历史（version_no 倒序，只读内容快照） */}
      <DataRuleVersionDrawer
        dataRuleId={versionsFor?.id}
        dataRuleLabel={versionsFor ? `${versionsFor.code ?? ''} ${versionsFor.name ?? ''}` : undefined}
        open={versionsFor !== null}
        onClose={() => setVersionsFor(null)}
      />
    </PageShell>
  );
}

function DataRuleForm({
  form,
  editing,
  onFinish,
}: {
  form: ReturnType<typeof Form.useForm<DataRuleFormValues>>[0];
  editing: DataRuleRow | null;
  onFinish: (values: DataRuleFormValues) => void;
}) {
  // 绑定接口候选与条件组候选（创建时选择；编辑时绑定身份只读展示）
  const interfacesQuery = useQuery({
    queryKey: ['interfaceDefOptions'],
    queryFn: () =>
      httpClient.get<components['schemas']['PageResponseInterfaceDefResponse']>('/api/v1/interfaces', {
        query: { page: 1, pageSize: 200 },
      }),
    enabled: editing === null,
  });
  const filterGroupsQuery = useQuery({
    queryKey: ['filterGroupOptions'],
    queryFn: fetchFilterGroups,
  });

  const initialValues = editing
    ? {
        code: editing.code,
        name: editing.name,
        description: editing.description,
        filterGroupId: editing.filterGroupId ?? undefined,
        updateExisting: editing.updateExisting,
      }
    : { targetType: 'PAY_ORDER', updateExisting: false };

  return (
    <Form<DataRuleFormValues>
      form={form}
      layout="vertical"
      onFinish={onFinish}
      initialValues={initialValues}
      style={{ marginTop: 16 }}
    >
      <Form.Item
        label="规则编码"
        name="code"
        rules={[{ required: true, message: '请输入规则编码' }]}
        extra="大写字母开头，字母/数字/下划线，全局唯一"
      >
        <Input placeholder="如 PAY_ORDER_RULE" />
      </Form.Item>
      <Form.Item label="规则名称" name="name" rules={[{ required: true, message: '请输入规则名称' }]}>
        <Input placeholder="如 付款单数据规则" />
      </Form.Item>
      {editing ? (
        <>
          <Form.Item label="绑定接口（不可变）">
            <Input value={`#${editing.interfaceId}`} disabled />
          </Form.Item>
          <Form.Item label="目标类型（不可变）">
            <Input value={editing.targetType ?? ''} disabled />
          </Form.Item>
        </>
      ) : (
        <>
          <Form.Item
            label="绑定接口"
            name="interfaceId"
            rules={[{ required: true, message: '请选择绑定接口' }]}
            extra="绑定身份：创建后不可变；字段候选与来源校验以该接口的字段定义为准"
          >
            <Select
              placeholder="选择接口"
              options={(interfacesQuery.data?.list ?? []).map((item) => ({
                value: item.id as number,
                label: `${item.code ?? ''} ${item.name ?? ''}`,
              }))}
              loading={interfacesQuery.isLoading}
            />
          </Form.Item>
          <Form.Item
            label="目标类型"
            name="targetType"
            rules={[{ required: true, message: '请选择目标类型' }]}
            extra="绑定身份：创建后不可变；一期仅支持支付订单目标表"
          >
            <Select options={TARGET_TYPE_OPTIONS} />
          </Form.Item>
        </>
      )}
      <Form.Item
        label="记录级筛选门控"
        name="filterGroupId"
        extra="可空=不过滤；执行时条件不满足的记录不写目标（可经发布新版本调整）"
      >
        <Select
          placeholder="不筛选"
          allowClear
          options={(filterGroupsQuery.data?.list ?? []).map((group) => ({
            value: group.id as number,
            label: `${group.code ?? ''} ${group.name ?? ''}`,
          }))}
          loading={filterGroupsQuery.isLoading}
        />
      </Form.Item>
      <Form.Item
        label="插入/更新方式"
        name="updateExisting"
        valuePropName="checked"
        extra="目标已有同键记录且状态为 NEW 时是否按规则更新（可经发布新版本调整）"
      >
        <Switch />
      </Form.Item>
      <Form.Item label="描述" name="description">
        <Input.TextArea rows={2} maxLength={512} />
      </Form.Item>
    </Form>
  );
}

interface FieldFormValues {
  targetField: string;
  sourceType: string;
  sourceFieldCode?: string;
  constantValue?: string;
  mappingDefId?: number;
  symbol?: string;
  updateFlag?: boolean;
  displayOrder?: number;
}

function DataRuleFieldDrawer({ dataRule, onClose }: { dataRule: DataRuleRow | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [fieldForm] = Form.useForm<FieldFormValues>();
  const [editingId, setEditingId] = useState<number | null>(null);
  const [fieldError, setFieldError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFieldFor, setDeleteFieldFor] = useState<DataRuleFieldRow | null>(null);
  const [messageApi, messageContextHolder] = message.useMessage();
  const sourceType = Form.useWatch('sourceType', fieldForm) as string | undefined;

  const ruleId = dataRule?.id;

  const fieldsQuery = useQuery({
    queryKey: ['dataRuleFields', ruleId],
    queryFn: () => fetchRuleFields(ruleId as number),
    enabled: ruleId !== undefined,
  });
  // 目标字段候选（filter_field_meta 白名单）与来源字段候选（绑定接口字段定义）
  const filterFieldsQuery = useQuery({
    queryKey: ['filterFieldMetas'],
    queryFn: fetchFilterFields,
    enabled: ruleId !== undefined,
  });
  const interfaceFieldsQuery = useQuery({
    queryKey: ['interfaceFieldOptions', dataRule?.interfaceId],
    queryFn: () => fetchInterfaceFields(dataRule?.interfaceId as number),
    enabled: ruleId !== undefined && dataRule?.interfaceId !== undefined,
  });
  const mappingsQuery = useQuery({
    queryKey: ['mappingDefOptions'],
    queryFn: fetchMappings,
    enabled: ruleId !== undefined,
  });

  const addMutation = useMutation({
    mutationFn: (payload: DataRuleFieldPayload) => addRuleField(ruleId as number, payload),
    onSuccess: () => {
      messageApi.success('字段行已添加', 1);
      fieldForm.resetFields();
      setFieldError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRuleFields', ruleId] });
    },
    onError: (error: unknown) => setFieldError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: components['schemas']['DataRuleFieldUpdateRequest']) =>
      updateRuleField(ruleId as number, editingId as number, payload),
    onSuccess: () => {
      messageApi.success('字段行已更新', 1);
      fieldForm.resetFields();
      setEditingId(null);
      setFieldError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRuleFields', ruleId] });
    },
    onError: (error: unknown) => setFieldError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: (fieldId: number) => deleteRuleField(ruleId as number, fieldId),
    onSuccess: () => {
      messageApi.success('字段行已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['dataRuleFields', ruleId] });
    },
    onError: (error: unknown) => setActionError(toApiError(error)),
  });

  const fields = fieldsQuery.data ?? [];
  const requiredTargets = new Set(['biz_no', 'accounting_date', 'trans_date', 'amount']);
  const missingRequired = [...requiredTargets].filter(
    (target) => !fields.some((field) => field.targetField === target),
  );

  const handleSubmitField = (values: FieldFormValues) => {
    const payload = {
      targetField: values.targetField,
      sourceType: values.sourceType,
      sourceFieldCode: values.sourceType === 'SOURCE_FIELD' ? values.sourceFieldCode : undefined,
      constantValue: values.sourceType === 'CONSTANT' ? values.constantValue?.trim() : undefined,
      mappingDefId: values.sourceType === 'MAPPING' ? values.mappingDefId : undefined,
      symbol: values.symbol ?? '+1',
      updateFlag: values.updateFlag ?? false,
      displayOrder: values.displayOrder ?? 0,
    };
    if (editingId !== null) {
      const current = fields.find((field) => field.id === editingId);
      updateMutation.mutate({ ...payload, rowVersion: current?.rowVersion ?? 0 });
    } else {
      addMutation.mutate({ ...payload, requestId: generateRequestId() });
    }
  };

  const startEdit = (field: DataRuleFieldRow) => {
    setEditingId(field.id ?? null);
    setFieldError(null);
    fieldForm.setFieldsValue({
      targetField: field.targetField,
      sourceType: field.sourceType,
      sourceFieldCode: field.sourceFieldCode ?? undefined,
      constantValue: field.constantValue ?? undefined,
      mappingDefId: field.mappingDefId ?? undefined,
      symbol: field.symbol,
      updateFlag: field.updateFlag,
      displayOrder: field.displayOrder,
    });
  };

  const columns: TableProps<DataRuleFieldRow>['columns'] = [
    { title: '目标字段', dataIndex: 'targetField', key: 'targetField', width: 130 },
    {
      title: '目标类型',
      key: 'targetType',
      width: 80,
      render: (_, field) =>
        filterFieldsQuery.data?.find((meta) => meta.fieldName === field.targetField)?.fieldType ?? '—',
    },
    {
      title: '取值方式',
      dataIndex: 'sourceType',
      key: 'sourceType',
      width: 90,
      render: (value: string | undefined) => SOURCE_TYPE_LABELS[value ?? ''] ?? value ?? '—',
    },
    {
      title: '取值来源',
      key: 'source',
      width: 160,
      render: (_, field) =>
        field.sourceType === 'SOURCE_FIELD'
          ? (field.sourceFieldCode ?? '—')
          : field.sourceType === 'CONSTANT'
            ? (field.constantValue ?? '—')
            : `映射 #${field.mappingDefId ?? '—'}`,
    },
    {
      title: '符号',
      dataIndex: 'symbol',
      key: 'symbol',
      width: 60,
      render: (value: string | undefined) => (value === '-1' ? <Tag color="red">-1</Tag> : '+1'),
    },
    {
      title: '参与更新',
      dataIndex: 'updateFlag',
      key: 'updateFlag',
      width: 80,
      render: (value: boolean | undefined) => (value ? '是' : '否'),
    },
    { title: '顺序', dataIndex: 'displayOrder', key: 'displayOrder', width: 65 },
    {
      title: '操作',
      key: 'actions',
      width: 130,
      render: (_, field) => (
        <RowActions>
          <RowAction tone="edit" onClick={() => startEdit(field)}>
            编辑
          </RowAction>
          <RowAction
            tone="danger"
            onClick={() => {
              setActionError(null);
              setDeleteFieldFor(field);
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
      title={dataRule ? `字段传递维护 · ${dataRule.code ?? ''} ${dataRule.name ?? ''}` : '字段传递维护'}
      open={dataRule !== null}
      onClose={() => {
        setActionError(null);
        onClose();
      }}
      width={1160}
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
      {fieldError && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={fieldError.code}
            message="字段行保存失败"
            errorMessages={extractErrorMessages(fieldError)}
            traceId={fieldError.traceId ?? undefined}
            closable
            onClose={() => setFieldError(null)}
          />
        </div>
      )}
      {/* 目标必输字段完整性提示：与后端发布校验 TARGET_FIELD_REQUIRED 同口径 */}
      <Typography.Paragraph style={{ marginBottom: 16 }}>
        <Typography.Text type="secondary">目标必输字段：</Typography.Text>
        {missingRequired.length === 0 ? (
          <Typography.Text type="secondary">已全部配置（biz_no / accounting_date / trans_date / amount）</Typography.Text>
        ) : (
          <Typography.Text type="danger">
            尚未配置：{missingRequired.join('、')}（发布校验将拦截）
          </Typography.Text>
        )}
      </Typography.Paragraph>
      <Form<FieldFormValues>
        form={fieldForm}
        layout="inline"
        onFinish={handleSubmitField}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="目标字段" name="targetField" rules={[{ required: true, message: '请选择目标字段' }]}>
          <Select
            placeholder="白名单选择"
            style={{ width: 170 }}
            showSearch
            optionFilterProp="label"
            options={(filterFieldsQuery.data ?? []).map((meta) => ({
              value: meta.fieldName as string,
              // 候选展示带目标长度/精度（V18 元数据，与后端 LENGTH/PRECISION_EXCEEDED 校验同口径）
              label: `${meta.fieldName}（${meta.fieldType ?? ''}${meta.length ? `，L${meta.length}` : ''}${meta.precision ? `，P${meta.precision}` : ''}）`,
            }))}
            loading={filterFieldsQuery.isLoading}
          />
        </Form.Item>
        <Form.Item label="取值方式" name="sourceType" rules={[{ required: true, message: '请选择取值方式' }]} initialValue="SOURCE_FIELD">
          <Select options={SOURCE_TYPE_OPTIONS} style={{ width: 220 }} />
        </Form.Item>
        {sourceType === 'SOURCE_FIELD' && (
          <Form.Item label="来源字段" name="sourceFieldCode" rules={[{ required: true, message: '请选择来源字段' }]}>
            <Select
              placeholder="接口字段"
              style={{ width: 150 }}
              showSearch
              optionFilterProp="label"
              options={(interfaceFieldsQuery.data ?? []).map((field) => ({
                value: field.fieldCode as string,
                label: `${field.fieldCode}（${field.fieldType ?? ''}）`,
              }))}
              loading={interfaceFieldsQuery.isLoading}
            />
          </Form.Item>
        )}
        {sourceType === 'CONSTANT' && (
          <Form.Item label="常数值" name="constantValue" rules={[{ required: true, message: '请输入常数值' }]}>
            <Input placeholder="按目标类型解析" style={{ width: 150 }} />
          </Form.Item>
        )}
        {sourceType === 'MAPPING' && (
          <Form.Item label="映射定义" name="mappingDefId" rules={[{ required: true, message: '请选择映射定义' }]}>
            <Select
              placeholder="选择映射"
              style={{ width: 180 }}
              showSearch
              optionFilterProp="label"
              options={(mappingsQuery.data?.list ?? []).map((def) => ({
                value: def.id as number,
                label: `${def.code ?? ''} ${def.name ?? ''}`,
              }))}
              loading={mappingsQuery.isLoading}
            />
          </Form.Item>
        )}
        <Form.Item label="符号" name="symbol" initialValue="+1" extra="仅 DECIMAL 目标可 -1">
          <Select
            style={{ width: 80 }}
            options={[
              { value: '+1', label: '+1' },
              { value: '-1', label: '-1' },
            ]}
          />
        </Form.Item>
        <Form.Item label="参与更新" name="updateFlag" valuePropName="checked" initialValue={false}>
          <Switch />
        </Form.Item>
        <Form.Item label="顺序" name="displayOrder">
          <InputNumber min={0} style={{ width: 70 }} />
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
                  setFieldError(null);
                  fieldForm.resetFields();
                }}
              >
                取消编辑
              </Button>
            )}
          </Space>
        </Form.Item>
      </Form>
      {fieldsQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : (
        <Table<DataRuleFieldRow>
          rowKey={(row) => row.id ?? row.targetField ?? ''}
          columns={columns}
          dataSource={fields}
          pagination={false}
          size="small"
          scroll={{ x: 1000 }}
          locale={{ emptyText: <Empty description="暂无字段行" /> }}
        />
      )}

      <ConfirmDangerModal
        open={deleteFieldFor !== null}
        title={
          deleteFieldFor ? `确认删除字段行「${deleteFieldFor.targetField ?? ''}」？` : ''
        }
        impact={
          <>
            删除后不可恢复；该字段行从当前规则草稿中移除，目标必输字段缺失将被发布校验拦截。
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
          setDeleteFieldFor(null);
          setActionError(null);
        }}
        onConfirm={() => {
          deleteMutation.mutate(deleteFieldFor?.id as number);
          setDeleteFieldFor(null);
        }}
      />
    </Drawer>
  );
}

export default DataRuleListPage;
