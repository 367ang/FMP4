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
  Table,
  message,
} from 'antd';
import type { TableProps } from 'antd';
import { DatePicker } from 'antd';
import dayjs, { type Dayjs } from 'dayjs';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';
import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import StatusTag from '@/components/StatusTag';
import ServerPagination from '@/components/server-list/ServerPagination';
import ReleaseHistoryDrawer from '../components/ReleaseHistoryDrawer';
import SamplePreviewDrawer from '../components/SamplePreviewDrawer';

type MappingDefRow = components['schemas']['MappingDefResponse'];
type MappingDefPage = components['schemas']['PageResponseMappingDefResponse'];
type MappingItemRow = components['schemas']['MappingItemResponse'];
type MappingDefPayload = components['schemas']['MappingDefCreateRequest'];
type MappingItemPayload = components['schemas']['MappingItemCreateRequest'];
type ValueSetOptionPage = components['schemas']['PageResponseValueSetResponse'];

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

const VALUE_METHOD_OPTIONS = [
  { value: 'SOURCE', label: '来源字段（SOURCE）' },
  { value: 'CONSTANT', label: '常数（CONSTANT）' },
  { value: 'VALUESET', label: '值集映射（VALUESET）' },
  { value: 'CONCAT', label: '拼接（CONCAT）' },
];

const VALUE_METHOD_LABELS: Record<string, string> = {
  SOURCE: '来源字段',
  CONSTANT: '常数',
  VALUESET: '值集映射',
  CONCAT: '拼接',
};

function fetchMappings(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
}): Promise<MappingDefPage> {
  return httpClient.get<MappingDefPage>('/api/v1/mappings', { query: params });
}

function createMapping(payload: MappingDefPayload): Promise<MappingDefRow> {
  return httpClient.post<MappingDefRow>('/api/v1/mappings', { body: payload });
}

function updateMapping(id: number, payload: components['schemas']['MappingDefUpdateRequest']): Promise<MappingDefRow> {
  return httpClient.put<MappingDefRow>(`/api/v1/mappings/${id}`, { body: payload });
}

function deleteMapping(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/mappings/${id}`);
}

function fetchItems(mappingId: number): Promise<MappingItemRow[]> {
  return httpClient.get<MappingItemRow[]>(`/api/v1/mappings/${mappingId}/items`);
}

function addItem(mappingId: number, payload: MappingItemPayload): Promise<MappingItemRow> {
  return httpClient.post<MappingItemRow>(`/api/v1/mappings/${mappingId}/items`, { body: payload });
}

function updateItem(
  mappingId: number,
  itemId: number,
  payload: components['schemas']['MappingItemUpdateRequest'],
): Promise<MappingItemRow> {
  return httpClient.put<MappingItemRow>(`/api/v1/mappings/${mappingId}/items/${itemId}`, { body: payload });
}

function deleteItem(mappingId: number, itemId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/mappings/${mappingId}/items/${itemId}`);
}

function fetchValueSetOptions(): Promise<ValueSetOptionPage> {
  return httpClient.get<ValueSetOptionPage>('/api/v1/value-sets', {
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

/** 从统一错误体提取映射行校验明细（details.errors），无明细时退回 message */
function extractItemErrorMessages(error: unknown): string[] {
  if (error instanceof ApiError) {
    const errors = error.details?.errors;
    if (Array.isArray(errors)) {
      return errors.map((item) => {
        if (item && typeof item === 'object') {
          const e = item as { targetField?: string; rule?: string; message?: string };
          const field = e.targetField ? `${e.targetField}` : '';
          const rule = e.rule ? `[${e.rule}]` : '';
          return `${field}${rule}：${e.message ?? ''}`;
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

interface MappingFormValues {
  code: string;
  name: string;
  effectiveRange: [Dayjs, Dayjs] | null;
}

function MappingDefListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const code = searchParams.get('code') ?? '';
  const name = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePage(searchParams);

  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<MappingDefRow | null>(null);
  const [itemsFor, setItemsFor] = useState<MappingDefRow | null>(null);
  const [historyFor, setHistoryFor] = useState<MappingDefRow | null>(null);
  const [previewFor, setPreviewFor] = useState<MappingDefRow | null>(null);
  const [mappingForm] = Form.useForm<MappingFormValues>();
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFor, setDeleteFor] = useState<MappingDefRow | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['mappings', code, name, page, pageSize],
    queryFn: () => fetchMappings({ code: code || undefined, name: name || undefined, page, pageSize }),
    placeholderData: keepPreviousData,
  });

  const createMutation = useMutation({
    mutationFn: createMapping,
    onSuccess: () => {
      messageApi.success('映射定义已创建', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['mappings'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: components['schemas']['MappingDefUpdateRequest']) =>
      updateMapping(editing?.id as number, payload),
    onSuccess: () => {
      messageApi.success('映射定义已更新', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['mappings'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteMapping,
    onSuccess: () => {
      messageApi.success('映射定义已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['mappings'] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const closeForm = () => {
    setFormOpen(false);
    setEditing(null);
    setActionError(null);
    mappingForm.resetFields();
  };

  const openCreate = () => {
    setEditing(null);
    setActionError(null);
    setFormOpen(true);
  };

  const openEdit = (row: MappingDefRow) => {
    setEditing(row);
    setActionError(null);
    setFormOpen(true);
  };

  const handleSubmit = (values: MappingFormValues) => {
    const payload = {
      code: values.code,
      name: values.name,
      effectiveFrom: values.effectiveRange?.[0]?.format('YYYY-MM-DD') ?? '',
      effectiveTo: values.effectiveRange?.[1]?.format('YYYY-MM-DD'),
    };
    if (editing) {
      updateMutation.mutate({ ...payload, rowVersion: editing.rowVersion ?? 0 });
    } else {
      createMutation.mutate({ ...payload, requestId: generateRequestId() });
    }
  };

  const columns: TableProps<MappingDefRow>['columns'] = [
    { title: '编码', dataIndex: 'code', key: 'code', width: 200 },
    { title: '名称', dataIndex: 'name', key: 'name', width: 180 },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      render: (value: string | undefined) =>
        value ? <StatusTag status={value} /> : '—',
    },
    {
      title: '生效区间',
      key: 'period',
      width: 210,
      render: (_, row) => {
        const from = row.effectiveFrom ?? '';
        const to = row.effectiveTo ? `, ${row.effectiveTo})` : ', ∞)';
        return `${from ? `[${from}` : '(—'}${to}`;
      },
    },
    { title: '版本', dataIndex: 'rowVersion', key: 'rowVersion', width: 70 },
    {
      title: '操作',
      key: 'actions',
      width: 350,
      render: (_, row) => (
        <Space size={0}>
          <Button type="link" size="small" onClick={() => openEdit(row)}>
            编辑
          </Button>
          <Button type="link" size="small" onClick={() => setItemsFor(row)}>
            维护映射行
          </Button>
          <Button type="link" size="small" onClick={() => setPreviewFor(row)}>
            样本预览
          </Button>
          <Button type="link" size="small" onClick={() => setHistoryFor(row)}>
            版本历史
          </Button>
          <Button
            type="link"
            size="small"
            danger
            onClick={() => {
              setActionError(null);
              setDeleteFor(row);
            }}
          >
            删除
          </Button>
        </Space>
      ),
    },
  ];

  const handleSearch = (values: { code?: string; name?: string }) => {
    const next = new URLSearchParams();
    const nextCode = values.code?.trim();
    const nextName = values.name?.trim();
    if (nextCode) next.set('code', nextCode);
    if (nextName) next.set('name', nextName);
    setSearchParams(next);
  };

  const handleReset = () => {
    setSearchParams(new URLSearchParams());
  };

  return (
    <PageShell
      title="映射定义"
      description="事件字段映射、组合键、枚举/值集映射；映射行在抽屉内维护，发布后冻结。"
    >
      {messageContextHolder}
      {!formOpen && actionError && (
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
        <Form.Item label="映射编码" name="code">
          <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item label="映射名称" name="name">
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
            <Button type="primary" ghost onClick={openCreate}>
              新建映射
            </Button>
          </Space>
        </Form.Item>
      </Form>
      <Panel>
        <Table<MappingDefRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={columns}
          dataSource={listQuery.data?.list ?? []}
          loading={listQuery.isFetching}
          locale={{ emptyText: <Empty description="暂无映射定义" /> }}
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
        title={editing ? '编辑映射定义' : '新建映射定义'}
        open={formOpen}
        onCancel={closeForm}
        onOk={() => mappingForm.submit()}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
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
        <MappingForm form={mappingForm} editing={editing} onFinish={handleSubmit} />
      </Modal>

      <MappingItemDrawer mapping={itemsFor} onClose={() => setItemsFor(null)} />

      <ReleaseHistoryDrawer
        configType="mapping_def"
        configId={historyFor?.id}
        configLabel={historyFor ? `${historyFor.code ?? ''} ${historyFor.name ?? ''}` : undefined}
        open={historyFor !== null}
        onClose={() => setHistoryFor(null)}
      />

      <SamplePreviewDrawer
        configType="mapping_def"
        configId={previewFor?.id}
        configLabel={previewFor ? `${previewFor.code ?? ''} ${previewFor.name ?? ''}` : undefined}
        open={previewFor !== null}
        onClose={() => setPreviewFor(null)}
      />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={
          deleteFor
            ? `确认删除映射定义「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？`
            : ''
        }
        impact={
          <>
            将同时删除其全部映射行，删除后不可恢复。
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

function MappingForm({
  form,
  editing,
  onFinish,
}: {
  form: ReturnType<typeof Form.useForm<MappingFormValues>>[0];
  editing: MappingDefRow | null;
  onFinish: (values: MappingFormValues) => void;
}) {
  const initialValues = editing
    ? {
        code: editing.code,
        name: editing.name,
        effectiveRange: editing.effectiveFrom
          ? [dayjs(editing.effectiveFrom), editing.effectiveTo ? dayjs(editing.effectiveTo) : null]
          : null,
      }
    : undefined;

  return (
    <Form<MappingFormValues>
      form={form}
      layout="vertical"
      onFinish={onFinish}
      initialValues={initialValues}
      style={{ marginTop: 16 }}
    >
      <Form.Item label="映射编码" name="code" rules={[{ required: true, message: '请输入映射编码' }]}>
        <Input placeholder="如 PAY_ORDER_MAPPING" />
      </Form.Item>
      <Form.Item label="映射名称" name="name" rules={[{ required: true, message: '请输入映射名称' }]}>
        <Input placeholder="如 付款单映射" />
      </Form.Item>
      <Form.Item label="生效区间" name="effectiveRange" rules={[{ required: true, message: '请选择生效日期' }]}>
        <DatePicker.RangePicker format="YYYY-MM-DD" style={{ width: '100%' }} />
      </Form.Item>
    </Form>
  );
}

interface ItemFormValues {
  targetField: string;
  valueMethod: string;
  sourceField?: string;
  constantValue?: string;
  valueSetId?: number;
  symbol?: string;
  concatOrder?: number;
  displayOrder?: number;
}

function MappingItemDrawer({ mapping, onClose }: { mapping: MappingDefRow | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [itemForm] = Form.useForm<ItemFormValues>();
  const [editingId, setEditingId] = useState<number | null>(null);
  const [itemError, setItemError] = useState<ApiError | null>(null);
  const [deleteItemFor, setDeleteItemFor] = useState<MappingItemRow | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [messageApi, messageContextHolder] = message.useMessage();

  const mappingId = mapping?.id;
  const valueMethod = Form.useWatch('valueMethod', itemForm) ?? 'SOURCE';

  const itemsQuery = useQuery({
    queryKey: ['mappingItems', mappingId],
    queryFn: () => fetchItems(mappingId as number),
    enabled: mappingId !== undefined,
  });

  const valueSetsQuery = useQuery({
    queryKey: ['mappingValueSets'],
    queryFn: fetchValueSetOptions,
  });

  const addMutation = useMutation({
    mutationFn: (payload: MappingItemPayload) => addItem(mappingId as number, payload),
    onSuccess: () => {
      messageApi.success('映射行已添加', 1);
      itemForm.resetFields();
      setItemError(null);
      queryClient.invalidateQueries({ queryKey: ['mappingItems', mappingId] });
    },
    onError: (error: unknown) => setItemError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: MappingItemPayload & { rowVersion: number }) =>
      updateItem(mappingId as number, editingId as number, payload),
    onSuccess: () => {
      messageApi.success('映射行已更新', 1);
      itemForm.resetFields();
      setEditingId(null);
      setItemError(null);
      queryClient.invalidateQueries({ queryKey: ['mappingItems', mappingId] });
    },
    onError: (error: unknown) => setItemError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: (itemId: number) => deleteItem(mappingId as number, itemId),
    onSuccess: () => {
      messageApi.success('映射行已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['mappingItems', mappingId] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const buildPayload = (values: ItemFormValues): MappingItemPayload & { rowVersion?: number } => {
    const payload: MappingItemPayload & { rowVersion?: number } = {
      targetField: values.targetField,
      valueMethod: values.valueMethod,
      displayOrder: values.displayOrder ?? 0,
    };
    if (values.valueMethod === 'SOURCE' || values.valueMethod === 'CONCAT') {
      payload.sourceField = values.sourceField?.trim() || undefined;
    }
    if (values.valueMethod === 'CONSTANT') {
      payload.constantValue = values.constantValue?.trim() || undefined;
    }
    if (values.valueMethod === 'VALUESET') {
      payload.valueSetId = values.valueSetId;
    }
    if (values.valueMethod === 'CONCAT') {
      payload.concatOrder = values.concatOrder ?? 0;
    }
    payload.symbol = values.symbol?.trim() || undefined;
    return payload;
  };

  const handleSubmitItem = (values: ItemFormValues) => {
    const payload = buildPayload(values);
    if (editingId !== null) {
      const current = (itemsQuery.data ?? []).find((item) => item.id === editingId);
      updateMutation.mutate({ ...payload, rowVersion: current?.rowVersion ?? 0 });
    } else {
      addMutation.mutate(payload);
    }
  };

  const startEdit = (item: MappingItemRow) => {
    setEditingId(item.id ?? null);
    setItemError(null);
    itemForm.setFieldsValue({
      targetField: item.targetField,
      valueMethod: item.valueMethod ?? 'SOURCE',
      // 契约收紧后响应字段含 null（行未设置），表单值域不含 null——统一归一为 undefined
      sourceField: item.sourceField ?? undefined,
      constantValue: item.constantValue ?? undefined,
      valueSetId: item.valueSetId ?? undefined,
      symbol: item.symbol ?? undefined,
      concatOrder: item.concatOrder ?? undefined,
      displayOrder: item.displayOrder ?? undefined,
    });
  };

  const columns: TableProps<MappingItemRow>['columns'] = [
    { title: '目标字段', dataIndex: 'targetField', key: 'targetField', width: 130 },
    {
      title: '取值方式',
      dataIndex: 'valueMethod',
      key: 'valueMethod',
      width: 100,
      render: (value: string | undefined) => VALUE_METHOD_LABELS[value ?? ''] ?? value ?? '—',
    },
    {
      title: '来源字段 / 常数 / 值集',
      key: 'source',
      width: 220,
      ellipsis: true,
      render: (_, item) => {
        if (item.valueMethod === 'VALUESET') {
          const option = (valueSetsQuery.data?.list ?? []).find((vs) => vs.id === item.valueSetId);
          return option ? `${option.code} ${option.name ?? ''}` : `值集 #${item.valueSetId ?? ''}`;
        }
        return item.sourceField ?? item.constantValue ?? '—';
      },
    },
    { title: '符号', dataIndex: 'symbol', key: 'symbol', width: 70, render: (v: string | undefined) => v ?? '—' },
    { title: '拼接顺序', dataIndex: 'concatOrder', key: 'concatOrder', width: 90, render: (v: number | undefined) => v ?? '—' },
    { title: '顺序', dataIndex: 'displayOrder', key: 'displayOrder', width: 70 },
    {
      title: '操作',
      key: 'actions',
      width: 130,
      render: (_, item) => (
        <Space size={0}>
          <Button type="link" size="small" onClick={() => startEdit(item)}>
            编辑
          </Button>
          <Button
            type="link"
            size="small"
            danger
            onClick={() => {
              setActionError(null);
              setDeleteItemFor(item);
            }}
          >
            删除
          </Button>
        </Space>
      ),
    },
  ];

  return (
    <Drawer
      title={mapping ? `映射行维护 · ${mapping.code ?? ''} ${mapping.name ?? ''}` : '映射行维护'}
      open={mapping !== null}
      onClose={() => {
        setActionError(null);
        onClose();
      }}
      width={1080}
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
      {itemError && (
        <div style={{ marginBottom: 16 }}>
          <ErrorAlert
            code={itemError.code}
            message="映射行保存失败"
            errorMessages={extractItemErrorMessages(itemError)}
            traceId={itemError.traceId ?? undefined}
            closable
            onClose={() => setItemError(null)}
          />
        </div>
      )}
      <Form<ItemFormValues>
        form={itemForm}
        layout="inline"
        onFinish={handleSubmitItem}
        initialValues={{ valueMethod: 'SOURCE' }}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item
          label="目标字段"
          name="targetField"
          rules={[
            { required: true, message: '请输入目标字段' },
            {
              validator: (_, value: string) => {
                const trimmed = value?.trim();
                if (!trimmed) return Promise.resolve();
                const duplicated = (itemsQuery.data ?? []).some(
                  (item) => item.targetField === trimmed && item.id !== editingId,
                );
                return duplicated ? Promise.reject(new Error('目标字段已存在')) : Promise.resolve();
              },
            },
          ]}
        >
          <Input placeholder="如 subject_code" style={{ width: 140 }} />
        </Form.Item>
        <Form.Item label="取值方式" name="valueMethod" rules={[{ required: true }]}>
          <Select options={VALUE_METHOD_OPTIONS} style={{ width: 200 }} />
        </Form.Item>
        {(valueMethod === 'SOURCE' || valueMethod === 'CONCAT') && (
          <Form.Item
            label="来源字段"
            name="sourceField"
            rules={[{ required: true, message: '请输入来源字段' }]}
          >
            <Input placeholder="如 pay_amount" style={{ width: 140 }} />
          </Form.Item>
        )}
        {valueMethod === 'CONSTANT' && (
          <Form.Item
            label="常数值"
            name="constantValue"
            rules={[{ required: true, message: '请输入常数值' }]}
          >
            <Input placeholder="如 CNY" style={{ width: 140 }} />
          </Form.Item>
        )}
        {valueMethod === 'VALUESET' && (
          <Form.Item label="值集" name="valueSetId" rules={[{ required: true, message: '请选择值集' }]}>
            <Select
              placeholder="选择值集"
              style={{ width: 200 }}
              loading={valueSetsQuery.isFetching}
              options={(valueSetsQuery.data?.list ?? []).map((vs) => ({
                value: vs.id,
                label: `${vs.code} ${vs.name ?? ''}`,
              }))}
            />
          </Form.Item>
        )}
        {valueMethod === 'CONCAT' && (
          <Form.Item label="拼接顺序" name="concatOrder" rules={[{ required: true, message: '请输入拼接顺序' }]}>
            <InputNumber min={0} style={{ width: 90 }} />
          </Form.Item>
        )}
        <Form.Item label="符号" name="symbol">
          <Input placeholder="如 +" style={{ width: 90 }} />
        </Form.Item>
        <Form.Item label="顺序" name="displayOrder">
          <InputNumber min={0} style={{ width: 80 }} />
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
        <Table<MappingItemRow>
          rowKey={(row) => row.id ?? row.targetField ?? ''}
          columns={columns}
          dataSource={itemsQuery.data ?? []}
          pagination={false}
          size="small"
          scroll={{ x: 1000 }}
          locale={{ emptyText: <Empty description="暂无映射行" /> }}
        />
      )}

      <ConfirmDangerModal
        open={deleteItemFor !== null}
        title={
          deleteItemFor
            ? `确认删除映射行「${deleteItemFor.targetField ?? ''}」？`
            : ''
        }
        impact={
          <>
            删除后不可恢复；该映射行从当前版本内容中移除。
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

export default MappingDefListPage;
