import { useQuery, useMutation, useQueryClient, keepPreviousData } from '@tanstack/react-query';
import {
  Button,
  Card,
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
import ConfirmDangerModal from '@/components/ConfirmDangerModal/ConfirmDangerModal';
import StatusTag from '@/components/StatusTag';
import ServerPagination from '@/components/server-list/ServerPagination';

type InterfaceDefRow = components['schemas']['InterfaceDefResponse'];
type InterfaceDefPage = components['schemas']['PageResponseInterfaceDefResponse'];
type InterfaceFieldDefRow = components['schemas']['InterfaceFieldDefResponse'];
type InterfaceDefPayload = components['schemas']['InterfaceDefCreateRequest'];
type InterfaceFieldDefPayload = components['schemas']['InterfaceFieldDefCreateRequest'];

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

function fetchInterfaces(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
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

  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<InterfaceDefRow | null>(null);
  const [fieldsFor, setFieldsFor] = useState<InterfaceDefRow | null>(null);
  const [interfaceForm] = Form.useForm<InterfaceFormValues>();
  const [interfaceError, setInterfaceError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFor, setDeleteFor] = useState<InterfaceDefRow | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['interfaceDefs', code, name, page, pageSize],
    queryFn: () => fetchInterfaces({ code: code || undefined, name: name || undefined, page, pageSize }),
    placeholderData: keepPreviousData,
  });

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
    { title: '编码', dataIndex: 'code', key: 'code', width: 180 },
    { title: '名称', dataIndex: 'name', key: 'name', width: 180 },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      render: (value: string | undefined) =>
        value ? <StatusTag status={value} /> : '—',
    },
    { title: '描述', dataIndex: 'description', key: 'description', ellipsis: true },
    { title: '版本', dataIndex: 'rowVersion', key: 'rowVersion', width: 70 },
    {
      title: '操作',
      key: 'actions',
      width: 200,
      render: (_, row) => (
        <Space size={0}>
          <Button type="link" size="small" onClick={() => openEdit(row)}>
            编辑
          </Button>
          <Button type="link" size="small" onClick={() => setFieldsFor(row)}>
            维护字段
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
    <Card>
      {messageContextHolder}
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        接口定义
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
            <Button type="primary" ghost onClick={openCreate}>
              新建接口
            </Button>
          </Space>
        </Form.Item>
      </Form>
      <Table<InterfaceDefRow>
        size="small"
        rowKey={(row) => row.id ?? row.code ?? ''}
        columns={columns}
        dataSource={listQuery.data?.list ?? []}
        loading={listQuery.isFetching}
        locale={{ emptyText: <Empty description="暂无接口" /> }}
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
    </Card>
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
      length: field.length,
      precision: field.precision,
      valueSetCode: field.valueSetCode,
      uniqueKeyFlag: field.uniqueKeyFlag,
      uniqueKeyOrder: field.uniqueKeyOrder,
      displayOrder: field.displayOrder,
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
        <Space size={0}>
          <Button type="link" size="small" onClick={() => startEdit(field)}>
            编辑
          </Button>
          <Button
            type="link"
            size="small"
            danger
            onClick={() => {
              setActionError(null);
              setDeleteFieldFor(field);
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
