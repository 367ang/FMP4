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
  Upload,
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
import InterfaceVersionDrawer from '../components/InterfaceVersionDrawer';

type InterfaceDefRow = components['schemas']['InterfaceDefResponse'];
type InterfaceDefPage = components['schemas']['PageResponseInterfaceDefResponse'];
type InterfaceFieldDefRow = components['schemas']['InterfaceFieldDefResponse'];
type InterfaceDefPayload = components['schemas']['InterfaceDefCreateRequest'];
type InterfaceFieldDefPayload = components['schemas']['InterfaceFieldDefCreateRequest'];
/** 接口发布版本行（P3-07 生成类型） */
type InterfaceVersionRow = components['schemas']['InterfaceVersionResponse'];
/** 配置模板（导出/导入同构，P3-07 生成类型） */
type InterfaceTemplateData = components['schemas']['InterfaceTemplateResponse'];
type InterfaceTemplatePayload = components['schemas']['InterfaceTemplateImportRequest'];

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

const SCOPE_OPTIONS = [
  { value: 'LINE', label: '行信息（LINE）' },
  { value: 'HEADER', label: '头信息（HEADER）' },
];

const SCOPE_LABELS: Record<string, string> = {
  LINE: '行',
  HEADER: '头',
};

const FIELD_TYPE_OPTIONS = [
  { value: 'CHAR', label: '字符（CHAR）' },
  { value: 'NUMBER', label: '数值（NUMBER）' },
  { value: 'DECIMAL', label: '金额（DECIMAL）' },
  { value: 'DATE', label: '日期（DATE）' },
  { value: 'BOOLEAN', label: '布尔（BOOLEAN）' },
];

const FIELD_TYPE_LABELS: Record<string, string> = {
  CHAR: '字符',
  NUMBER: '数值',
  DECIMAL: '金额',
  DATE: '日期',
  BOOLEAN: '布尔',
};

/** antd Table 排序方向（rc-table SortOrder 的表头激活子集） */
type AntdSortOrder = 'ascend' | 'descend';

/** 排序白名单（契约 GET /api/v1/interfaces，ADR-0010）：页面仅发送白名单键 */
type InterfaceSortField = 'code' | 'name' | 'status' | 'rowVersion' | 'updatedAt';

const INTERFACE_SORT_FIELDS = new Set<string>(['code', 'name', 'status', 'rowVersion', 'updatedAt']);

/** 列设置元数据（《规范》§8.4）：主标识列（编码）与操作列不可隐藏；须与下方 columns 的列集合保持同步 */
const INTERFACE_COLUMN_META = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'status', title: '状态' },
  { key: 'description', title: '描述' },
  { key: 'rowVersion', title: '版本' },
  { key: 'actions', title: '操作', alwaysVisible: true },
] as const;

function fetchInterfaces(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
  sortField?: InterfaceSortField;
  sortOrder?: 'asc' | 'desc';
}): Promise<InterfaceDefPage> {
  return httpClient.get<InterfaceDefPage>('/api/v1/interfaces', { query: params });
}

function createInterface(payload: InterfaceDefPayload): Promise<InterfaceDefRow> {
  return httpClient.post<InterfaceDefRow>('/api/v1/interfaces', { body: payload });
}

function updateInterface(id: number, payload: components['schemas']['InterfaceDefUpdateRequest']): Promise<InterfaceDefRow> {
  return httpClient.put<InterfaceDefRow>(`/api/v1/interfaces/${id}`, { body: payload });
}

function deleteInterface(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/interfaces/${id}`);
}

function fetchFields(interfaceId: number): Promise<InterfaceFieldDefRow[]> {
  return httpClient.get<InterfaceFieldDefRow[]>(`/api/v1/interfaces/${interfaceId}/fields`);
}

function addField(interfaceId: number, payload: InterfaceFieldDefPayload): Promise<InterfaceFieldDefRow> {
  return httpClient.post<InterfaceFieldDefRow>(`/api/v1/interfaces/${interfaceId}/fields`, { body: payload });
}

function updateField(
  interfaceId: number,
  fieldId: number,
  payload: components['schemas']['InterfaceFieldDefUpdateRequest'],
): Promise<InterfaceFieldDefRow> {
  return httpClient.put<InterfaceFieldDefRow>(`/api/v1/interfaces/${interfaceId}/fields/${fieldId}`, { body: payload });
}

function deleteField(interfaceId: number, fieldId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/interfaces/${interfaceId}/fields/${fieldId}`);
}

/** 发布接口（DRAFT→FROZEN，生成不可变发布版本）；无请求体（操作人走会话缺省） */
function publishInterface(id: number): Promise<InterfaceVersionRow> {
  return httpClient.post<InterfaceVersionRow>(`/api/v1/interfaces/${id}/publish`);
}

/** 解冻接口回草稿（FROZEN/DISABLED→DRAFT，原地 CAS） */
function unfreezeInterface(id: number): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/interfaces/${id}/unfreeze`);
}

/** 停用接口（FROZEN→DISABLED） */
function disableInterface(id: number): Promise<undefined> {
  return httpClient.post<undefined>(`/api/v1/interfaces/${id}/disable`);
}

/** 导出配置模板（头行 + 校验哈希） */
function fetchTemplate(id: number): Promise<InterfaceTemplateData> {
  return httpClient.get<InterfaceTemplateData>(`/api/v1/interfaces/${id}/template`);
}

/** 导入配置模板为新草稿（code 冲突 409 不覆盖） */
function importTemplate(payload: InterfaceTemplatePayload): Promise<InterfaceDefRow> {
  return httpClient.post<InterfaceDefRow>('/api/v1/interfaces/import', { body: payload });
}

/**
 * 业务唯一键组合预览：参与唯一键的字段按序号升序以固定分隔符拼接 fieldCode，
 * 与后端 domain 层 SourceRecordKeyBuilder 生成 source_record_key 的顺序一致。
 */
function previewSourceRecordKey(fields: InterfaceFieldDefRow[]): string {
  return fields
    .filter((field) => field.uniqueKeyFlag)
    .sort((a, b) => (a.uniqueKeyOrder ?? 0) - (b.uniqueKeyOrder ?? 0))
    .map((field) => field.fieldCode)
    .join('|');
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
          const e = item as { fieldCode?: string; message?: string };
          return e.fieldCode ? `${e.fieldCode}：${e.message ?? ''}` : (e.message ?? '');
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

interface InterfaceFormValues {
  code: string;
  name: string;
  description?: string;
}

function InterfaceDefinitionListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const code = searchParams.get('code') ?? '';
  const name = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePage(searchParams);
  // 排序状态进 URL（§8.3 / ADR-0010）：非法值视为未排序（页面只发白名单键，此处兜底脏 URL）
  const sortFieldParam = searchParams.get('sortField');
  const sortField =
    sortFieldParam && INTERFACE_SORT_FIELDS.has(sortFieldParam) ? (sortFieldParam as InterfaceSortField) : undefined;
  const sortOrderParam = searchParams.get('sortOrder');
  const sortOrder = sortOrderParam === 'asc' || sortOrderParam === 'desc' ? sortOrderParam : undefined;
  // 列设置偏好（§8.4）：localStorage 键 fmp4-cols.interfaces，脏数据/超集安全回退全显
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings('interfaces', INTERFACE_COLUMN_META);

  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<InterfaceDefRow | null>(null);
  const [fieldsFor, setFieldsFor] = useState<InterfaceDefRow | null>(null);
  const [interfaceForm] = Form.useForm<InterfaceFormValues>();
  const [interfaceError, setInterfaceError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFor, setDeleteFor] = useState<InterfaceDefRow | null>(null);
  // P3-07 发布生命周期与模板导入导出
  const [publishFor, setPublishFor] = useState<InterfaceDefRow | null>(null);
  const [unfreezeFor, setUnfreezeFor] = useState<InterfaceDefRow | null>(null);
  const [disableFor, setDisableFor] = useState<InterfaceDefRow | null>(null);
  const [versionsFor, setVersionsFor] = useState<InterfaceDefRow | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['interfaceDefs', code, name, page, pageSize, sortField, sortOrder],
    queryFn: () =>
      fetchInterfaces({ code: code || undefined, name: name || undefined, page, pageSize, sortField, sortOrder }),
    placeholderData: keepPreviousData,
  });

  const listRows = listQuery.data?.list ?? [];
  // 空态两态判定（§8.6）：仅 code/name 属筛选条件（page/pageSize/sortField 不算）
  const hasFilter = code !== '' || name !== '';

  const createMutation = useMutation({
    mutationFn: createInterface,
    onSuccess: () => {
      messageApi.success('接口已创建', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
    },
    onError: (error: unknown) => setInterfaceError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: components['schemas']['InterfaceDefUpdateRequest']) =>
      updateInterface(editing?.id as number, payload),
    onSuccess: () => {
      messageApi.success('接口已更新', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
    },
    onError: (error: unknown) => setInterfaceError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteInterface,
    onSuccess: () => {
      messageApi.success('接口已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
    },
    onError: (error: unknown) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (error as Error).message }),
      ),
  });

  // P3-07：发布（DRAFT→FROZEN，生成不可变发布版本）；校验失败 422 由统一错误体展示明细
  const publishMutation = useMutation({
    mutationFn: publishInterface,
    onSuccess: (version) => {
      messageApi.success(`接口已发布（v${version.versionNo ?? '—'}）`, 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
      queryClient.invalidateQueries({ queryKey: ['interfaceVersions'] });
    },
    onError: (error: unknown) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (error as Error).message }),
      ),
  });

  // P3-07：解冻（FROZEN/DISABLED→DRAFT，原地 CAS 回草稿，历史版本保留）
  const unfreezeMutation = useMutation({
    mutationFn: unfreezeInterface,
    onSuccess: () => {
      messageApi.success('接口已解冻回草稿', 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
    },
    onError: (error: unknown) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (error as Error).message }),
      ),
  });

  // P3-07：停用（FROZEN→DISABLED，停用后上游不再接收）
  const disableMutation = useMutation({
    mutationFn: disableInterface,
    onSuccess: () => {
      messageApi.success('接口已停用', 2);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
    },
    onError: (error: unknown) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (error as Error).message }),
      ),
  });

  // P3-07：导入模板为新草稿（code 冲突 409 不覆盖；哈希不一致/校验失败 422 展示明细）
  const importMutation = useMutation({
    mutationFn: importTemplate,
    onSuccess: (created) => {
      messageApi.success(`模板导入成功，已生成新草稿：${created.code ?? ''}`, 3);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceDefs'] });
    },
    onError: (error: unknown) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (error as Error).message }),
      ),
  });

  // P3-07：导出配置模板为 JSON 文件（interface-<编码>-template.json）
  const handleExportTemplate = async (row: InterfaceDefRow) => {
    try {
      const template = await fetchTemplate(row.id as number);
      const blob = new Blob([JSON.stringify(template, null, 2)], { type: 'application/json' });
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement('a');
      anchor.href = url;
      anchor.download = `interface-${row.code ?? row.id}-template.json`;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
      messageApi.success('配置模板已导出', 2);
    } catch (error) {
      setActionError(toApiError(error));
    }
  };

  // P3-07：导入模板（FileReader 读取本地 JSON 为导入命令，不走默认上传行为；
  // FileReader 在浏览器与 jsdom 测试环境均可用，File.text() 在 jsdom 未实现）
  const handleImportFile = (file: File) => {
    const reader = new FileReader();
    reader.onload = () => {
      try {
        importMutation.mutate(JSON.parse(String(reader.result ?? '')) as InterfaceTemplatePayload);
      } catch {
        messageApi.error('模板文件不是合法 JSON，无法导入');
      }
    };
    reader.onerror = () => messageApi.error('模板文件读取失败');
    reader.readAsText(file);
    return false;
  };

  const closeForm = () => {
    setFormOpen(false);
    setEditing(null);
    setInterfaceError(null);
    interfaceForm.resetFields();
  };

  const openCreate = () => {
    setEditing(null);
    setFormOpen(true);
  };

  const openEdit = (row: InterfaceDefRow) => {
    setEditing(row);
    setFormOpen(true);
  };

  /** 白名单列的排序三态配置（§8.4 / ADR-0010）：受控 sortOrder 由 URL 反推，刷新后排序态完整恢复 */
  const sortProps = (field: InterfaceSortField) => ({
    sorter: true as const,
    sortDirections: ['ascend', 'descend'] as AntdSortOrder[],
    sortOrder: (sortField === field ? (sortOrder === 'desc' ? 'descend' : 'ascend') : null) as AntdSortOrder | null,
  });

  const handleTableChange: TableProps<InterfaceDefRow>['onChange'] = (pagination, filters, sorter) => {
    // 排序三态写入 URL（§8.4 / ADR-0010）：ascend→asc、descend→desc、取消→清两参；排序变更页码归 1（§8.7）
    void pagination;
    void filters;
    const next = new URLSearchParams(searchParams);
    const active = Array.isArray(sorter) ? sorter[0] : sorter;
    const field =
      typeof active?.field === 'string' && INTERFACE_SORT_FIELDS.has(active.field) ? active.field : undefined;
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

  const handleSubmit = (values: InterfaceFormValues) => {
    const payload = {
      code: values.code,
      name: values.name,
      description: values.description?.trim() || undefined,
    };
    if (editing) {
      updateMutation.mutate({ ...payload, rowVersion: editing.rowVersion ?? 0 });
    } else {
      createMutation.mutate({ ...payload, requestId: generateRequestId() });
    }
  };

  const columns: TableProps<InterfaceDefRow>['columns'] = [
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
      render: (value: string | undefined) =>
        value ? <StatusTag status={value} /> : '—',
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
      // 列设置齿轮置于操作列表头内居右（§8.4，2026-12-13 用户验收修订）：偏好持久化 fmp4-cols.interfaces
      title: (
        <span className="fmp4-col-head-actions">
          操作
          <TableColumnSettings
            options={INTERFACE_COLUMN_META}
            hiddenKeys={hiddenKeys}
            onToggle={toggleColumn}
            onResetToDefault={resetToDefault}
          />
        </span>
      ),
      key: 'actions',
      /* 操作列固定宽度防换行（§8.4 增补）：按 6 个行按钮估宽 */
      width: 320,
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
          <RowAction onClick={() => handleExportTemplate(row)}>
            导出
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
      title="接口定义"
      description="头行字段定义、唯一键、发布与配置模板导入导出；发布后冻结，修改须解冻回草稿。"
      // 固定可视区（§8.4 增补）：页面占满视口剩余高度，表格体在面板内滚动
      fill
      // 主操作全页唯一置于页头右侧（§8.3）：新建与模板导入同属主操作
      extra={
        <>
          <Button type="primary" ghost onClick={openCreate}>
            新建接口
          </Button>
          {/* 导入配置模板（P3-07）：读取本地 JSON 为导入命令，不走默认上传行为 */}
          <Upload
            accept=".json,application/json"
            showUploadList={false}
            maxCount={1}
            beforeUpload={(file) => handleImportFile(file)}
          >
            <Button loading={importMutation.isPending}>导入模板</Button>
          </Upload>
        </>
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
        <Form.Item label="接口编码" name="code">
          <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item label="接口名称" name="name">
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
        <Table<InterfaceDefRow>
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
              <ListEmptyState type="no-data" actionLabel="新建接口" onAction={openCreate} />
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
        title={editing ? '编辑接口' : '新建接口'}
        open={formOpen}
        onCancel={closeForm}
        onOk={() => interfaceForm.submit()}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
        destroyOnHidden
      >
        {interfaceError && (
          <div style={{ marginTop: 16 }}>
            <ErrorAlert
              code={interfaceError.code}
              message="接口保存失败"
              errorMessages={extractErrorMessages(interfaceError)}
              traceId={interfaceError.traceId ?? undefined}
              closable
              onClose={() => setInterfaceError(null)}
            />
          </div>
        )}
        <InterfaceForm form={interfaceForm} editing={editing} onFinish={handleSubmit} />
      </Modal>

      <InterfaceFieldDrawer interfaceDef={fieldsFor} onClose={() => setFieldsFor(null)} />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={
          deleteFor
            ? `确认删除接口「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？`
            : ''
        }
        impact={
          <>
            将同时删除其全部字段行，删除后不可恢复。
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

      {/* P3-07：发布（冻结语义，危险动作二次确认）——生成不可变发布版本并迁移 FROZEN */}
      <ConfirmDangerModal
        open={publishFor !== null}
        title={publishFor ? `确认发布接口「${publishFor.code ?? ''} ${publishFor.name ?? ''}」？` : ''}
        description="发布将执行全量校验并生成不可变发布版本。"
        impact={
          <>
            发布后接口内容只读：修改须先解冻回草稿（历史内容由发布版本保留）；校验失败
            （字段完整性、业务唯一键、值集引用）将以 422 返回完整明细。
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

      {/* P3-07：解冻（原地 CAS 回草稿，历史版本保留） */}
      <ConfirmDangerModal
        open={unfreezeFor !== null}
        title={unfreezeFor ? `确认解冻接口「${unfreezeFor.code ?? ''} ${unfreezeFor.name ?? ''}」？` : ''}
        description="解冻为原地迁移（FROZEN/DISABLED→DRAFT），不新建行。"
        impact={
          <>
            解冻后接口回到可编辑草稿；已发布版本内容由版本快照保留，上游接收方将按最新发布版本执行。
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

      {/* P3-07：停用（FROZEN→DISABLED，停用后上游不再接收） */}
      <ConfirmDangerModal
        open={disableFor !== null}
        title={disableFor ? `确认停用接口「${disableFor.code ?? ''} ${disableFor.name ?? ''}」？` : ''}
        description="停用后接口不再被上游接收选择。"
        impact={
          <>
            停用后须重新发布才可恢复接收；重新编辑须经解冻回草稿（历史版本保留）。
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

      {/* P3-07：发布版本历史（version_no 倒序，只读内容快照） */}
      <InterfaceVersionDrawer
        interfaceId={versionsFor?.id}
        interfaceLabel={versionsFor ? `${versionsFor.code ?? ''} ${versionsFor.name ?? ''}` : undefined}
        open={versionsFor !== null}
        onClose={() => setVersionsFor(null)}
      />
    </PageShell>
  );
}

function InterfaceForm({
  form,
  editing,
  onFinish,
}: {
  form: ReturnType<typeof Form.useForm<InterfaceFormValues>>[0];
  editing: InterfaceDefRow | null;
  onFinish: (values: InterfaceFormValues) => void;
}) {
  const initialValues = editing
    ? {
        code: editing.code,
        name: editing.name,
        description: editing.description,
      }
    : undefined;

  return (
    <Form<InterfaceFormValues>
      form={form}
      layout="vertical"
      onFinish={onFinish}
      initialValues={initialValues}
      style={{ marginTop: 16 }}
    >
      <Form.Item
        label="接口编码"
        name="code"
        rules={[{ required: true, message: '请输入接口编码' }]}
        extra="大写字母开头，字母/数字/下划线，全局唯一；上游通用接口按此编码接入"
      >
        <Input placeholder="如 PAY_ORDER" />
      </Form.Item>
      <Form.Item label="接口名称" name="name" rules={[{ required: true, message: '请输入接口名称' }]}>
        <Input placeholder="如 付款单接口" />
      </Form.Item>
      <Form.Item label="描述" name="description">
        <Input.TextArea rows={2} maxLength={512} />
      </Form.Item>
    </Form>
  );
}

interface FieldFormValues {
  fieldCode: string;
  fieldName: string;
  scope: string;
  fieldType: string;
  required?: boolean;
  length?: number;
  precision?: number;
  valueSetCode?: string;
  uniqueKeyFlag?: boolean;
  uniqueKeyOrder?: number;
  displayOrder?: number;
}

function InterfaceFieldDrawer({
  interfaceDef,
  onClose,
}: {
  interfaceDef: InterfaceDefRow | null;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const [fieldForm] = Form.useForm<FieldFormValues>();
  const [editingId, setEditingId] = useState<number | null>(null);
  const [fieldError, setFieldError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFieldFor, setDeleteFieldFor] = useState<InterfaceFieldDefRow | null>(null);
  const [messageApi, messageContextHolder] = message.useMessage();
  const fieldType = Form.useWatch('fieldType', fieldForm) as string | undefined;
  const uniqueKeyFlag = Form.useWatch('uniqueKeyFlag', fieldForm) as boolean | undefined;

  const interfaceId = interfaceDef?.id;

  const fieldsQuery = useQuery({
    queryKey: ['interfaceFieldDefs', interfaceId],
    queryFn: () => fetchFields(interfaceId as number),
    enabled: interfaceId !== undefined,
  });

  const addMutation = useMutation({
    mutationFn: (payload: InterfaceFieldDefPayload) => addField(interfaceId as number, payload),
    onSuccess: () => {
      messageApi.success('字段行已添加', 1);
      fieldForm.resetFields();
      setFieldError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceFieldDefs', interfaceId] });
    },
    onError: (error: unknown) => setFieldError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: components['schemas']['InterfaceFieldDefUpdateRequest']) =>
      updateField(interfaceId as number, editingId as number, payload),
    onSuccess: () => {
      messageApi.success('字段行已更新', 1);
      fieldForm.resetFields();
      setEditingId(null);
      setFieldError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceFieldDefs', interfaceId] });
    },
    onError: (error: unknown) => setFieldError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: (fieldId: number) => deleteField(interfaceId as number, fieldId),
    onSuccess: () => {
      messageApi.success('字段行已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['interfaceFieldDefs', interfaceId] });
    },
    onError: (error: unknown) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (error as Error).message }),
      ),
  });

  const fields = fieldsQuery.data ?? [];
  const sourceRecordKey = previewSourceRecordKey(fields);

  const handleSubmitField = (values: FieldFormValues) => {
    const payload = {
      fieldCode: values.fieldCode,
      fieldName: values.fieldName,
      scope: values.scope,
      fieldType: values.fieldType,
      required: values.required ?? false,
      length: values.length,
      precision: values.precision,
      valueSetCode: values.valueSetCode?.trim() || undefined,
      uniqueKeyFlag: values.uniqueKeyFlag ?? false,
      // 不参与唯一键时不携带序号（后端归一为空）；参与时必填
      uniqueKeyOrder: values.uniqueKeyFlag ? values.uniqueKeyOrder : undefined,
      displayOrder: values.displayOrder ?? 0,
    };
    if (editingId !== null) {
      const current = fields.find((field) => field.id === editingId);
      updateMutation.mutate({ ...payload, rowVersion: current?.rowVersion ?? 0 });
    } else {
      addMutation.mutate({ ...payload, requestId: generateRequestId() });
    }
  };

  const startEdit = (field: InterfaceFieldDefRow) => {
    setEditingId(field.id ?? null);
    setFieldError(null);
    fieldForm.setFieldsValue({
      fieldCode: field.fieldCode,
      fieldName: field.fieldName,
      scope: field.scope,
      fieldType: field.fieldType,
      required: field.required,
      // 契约收紧后响应字段含 null（未设置），表单值域不含 null——统一归一为 undefined
      length: field.length ?? undefined,
      precision: field.precision ?? undefined,
      valueSetCode: field.valueSetCode ?? undefined,
      uniqueKeyFlag: field.uniqueKeyFlag,
      uniqueKeyOrder: field.uniqueKeyOrder ?? undefined,
      displayOrder: field.displayOrder ?? undefined,
    });
  };

  const columns: TableProps<InterfaceFieldDefRow>['columns'] = [
    { title: '字段编码', dataIndex: 'fieldCode', key: 'fieldCode', width: 120 },
    { title: '字段名称', dataIndex: 'fieldName', key: 'fieldName', width: 130 },
    {
      title: '范围',
      dataIndex: 'scope',
      key: 'scope',
      width: 70,
      render: (value: string | undefined) => SCOPE_LABELS[value ?? ''] ?? value ?? '—',
    },
    {
      title: '值类型',
      dataIndex: 'fieldType',
      key: 'fieldType',
      width: 90,
      render: (value: string | undefined) => FIELD_TYPE_LABELS[value ?? ''] ?? value ?? '—',
    },
    {
      title: '必输',
      dataIndex: 'required',
      key: 'required',
      width: 60,
      render: (required: boolean | undefined) => (required ? '是' : '否'),
    },
    { title: '长度', dataIndex: 'length', key: 'length', width: 65 },
    { title: '精度', dataIndex: 'precision', key: 'precision', width: 65 },
    {
      title: '枚举值集',
      dataIndex: 'valueSetCode',
      key: 'valueSetCode',
      width: 110,
      render: (value: string | undefined) => value ?? '—',
    },
    {
      title: '唯一键',
      key: 'uniqueKey',
      width: 80,
      render: (_, field) =>
        field.uniqueKeyFlag ? <Tag color="processing">#{field.uniqueKeyOrder}</Tag> : '—',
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
      title={interfaceDef ? `字段行维护 · ${interfaceDef.code ?? ''} ${interfaceDef.name ?? ''}` : '字段行维护'}
      open={interfaceDef !== null}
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
      {/* 业务唯一键组合预览：与 domain 层 SourceRecordKeyBuilder 的拼接顺序一致 */}
      <Typography.Paragraph style={{ marginBottom: 16 }}>
        <Typography.Text type="secondary">业务唯一键组合：</Typography.Text>
        {sourceRecordKey ? (
          <Typography.Text code>{sourceRecordKey}</Typography.Text>
        ) : (
          <Typography.Text type="secondary">未配置（勾选「参与唯一键」并按序号确定拼接顺序）</Typography.Text>
        )}
      </Typography.Paragraph>
      <Form<FieldFormValues>
        form={fieldForm}
        layout="inline"
        onFinish={handleSubmitField}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="字段编码" name="fieldCode" rules={[{ required: true, message: '请输入字段编码' }]}>
          <Input placeholder="如 bizNo" style={{ width: 110 }} />
        </Form.Item>
        <Form.Item label="字段名称" name="fieldName" rules={[{ required: true, message: '请输入字段名称' }]}>
          <Input placeholder="如 业务单号" style={{ width: 110 }} />
        </Form.Item>
        <Form.Item label="范围" name="scope" rules={[{ required: true, message: '请选择范围' }]} initialValue="LINE">
          <Select options={SCOPE_OPTIONS} style={{ width: 160 }} />
        </Form.Item>
        <Form.Item label="值类型" name="fieldType" rules={[{ required: true, message: '请选择值类型' }]} initialValue="CHAR">
          <Select options={FIELD_TYPE_OPTIONS} style={{ width: 170 }} />
        </Form.Item>
        <Form.Item label="必输" name="required" valuePropName="checked" initialValue={false}>
          <Switch />
        </Form.Item>
        <Form.Item
          label="长度"
          name="length"
          rules={
            fieldType === 'CHAR' || fieldType === 'NUMBER'
              ? [{ required: true, message: `${FIELD_TYPE_LABELS[fieldType]} 类型须配置长度` }]
              : undefined
          }
        >
          <InputNumber min={1} style={{ width: 70 }} />
        </Form.Item>
        <Form.Item
          label="精度"
          name="precision"
          rules={fieldType === 'DECIMAL' ? [{ required: true, message: 'DECIMAL 类型须配置精度' }] : undefined}
        >
          <InputNumber min={0} style={{ width: 70 }} />
        </Form.Item>
        <Form.Item label="枚举值集" name="valueSetCode">
          <Input placeholder="value_set 编码" style={{ width: 130 }} />
        </Form.Item>
        <Form.Item label="参与唯一键" name="uniqueKeyFlag" valuePropName="checked" initialValue={false}>
          <Switch />
        </Form.Item>
        <Form.Item
          label="键序号"
          name="uniqueKeyOrder"
          rules={uniqueKeyFlag ? [{ required: true, message: '参与唯一键须配置序号' }] : undefined}
        >
          <InputNumber min={1} style={{ width: 70 }} />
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
        <Table<InterfaceFieldDefRow>
          rowKey={(row) => row.id ?? row.fieldCode ?? ''}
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
          deleteFieldFor
            ? `确认删除字段行「${deleteFieldFor.fieldCode ?? ''} ${deleteFieldFor.fieldName ?? ''}」？`
            : ''
        }
        impact={
          <>
            删除后不可恢复；该字段行从当前接口草稿中移除。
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

export default InterfaceDefinitionListPage;
