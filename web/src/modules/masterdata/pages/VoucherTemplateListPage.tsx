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

type VoucherTemplateRow = components['schemas']['VoucherTemplateResponse'];
type VoucherTemplatePage = components['schemas']['PageResponseVoucherTemplateResponse'];
type VoucherTemplateFieldRow = components['schemas']['VoucherTemplateFieldResponse'];
type VoucherTemplatePayload = components['schemas']['VoucherTemplateCreateRequest'];
type VoucherTemplateFieldPayload = components['schemas']['VoucherTemplateFieldCreateRequest'];

/** 创建命令的 requestId 幂等键：优先 crypto.randomUUID，旧环境回退时间戳 + 随机串 */
function generateRequestId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `req-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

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

const SUMMARY_METHOD_OPTIONS = [
  { value: 'NONE', label: '分组（NONE）' },
  { value: 'SUM', label: '累加（SUM）' },
];

const SUMMARY_METHOD_LABELS: Record<string, string> = {
  NONE: '分组',
  SUM: '累加',
};

function fetchVoucherTemplates(params: {
  code?: string;
  name?: string;
  page?: number;
  pageSize?: number;
}): Promise<VoucherTemplatePage> {
  return httpClient.get<VoucherTemplatePage>('/api/v1/voucher-templates', { query: params });
}

function createVoucherTemplate(payload: VoucherTemplatePayload): Promise<VoucherTemplateRow> {
  return httpClient.post<VoucherTemplateRow>('/api/v1/voucher-templates', { body: payload });
}

function updateVoucherTemplate(id: number, payload: components['schemas']['VoucherTemplateUpdateRequest']): Promise<VoucherTemplateRow> {
  return httpClient.put<VoucherTemplateRow>(`/api/v1/voucher-templates/${id}`, { body: payload });
}

function deleteVoucherTemplate(id: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/voucher-templates/${id}`);
}

function fetchFields(templateId: number): Promise<VoucherTemplateFieldRow[]> {
  return httpClient.get<VoucherTemplateFieldRow[]>(`/api/v1/voucher-templates/${templateId}/fields`);
}

function addField(templateId: number, payload: VoucherTemplateFieldPayload): Promise<VoucherTemplateFieldRow> {
  return httpClient.post<VoucherTemplateFieldRow>(`/api/v1/voucher-templates/${templateId}/fields`, { body: payload });
}

function updateField(
  templateId: number,
  fieldId: number,
  payload: VoucherTemplateFieldPayload & { rowVersion: number },
): Promise<VoucherTemplateFieldRow> {
  return httpClient.put<VoucherTemplateFieldRow>(`/api/v1/voucher-templates/${templateId}/fields/${fieldId}`, { body: payload });
}

function deleteField(templateId: number, fieldId: number): Promise<undefined> {
  return httpClient.delete<undefined>(`/api/v1/voucher-templates/${templateId}/fields/${fieldId}`);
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

interface TemplateFormValues {
  code: string;
  name: string;
  description?: string;
  effectiveRange: [Dayjs, Dayjs] | null;
}

function VoucherTemplateListPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const code = searchParams.get('code') ?? '';
  const name = searchParams.get('name') ?? '';
  const { page, pageSize } = parsePage(searchParams);

  const [formOpen, setFormOpen] = useState(false);
  const [editing, setEditing] = useState<VoucherTemplateRow | null>(null);
  const [fieldsFor, setFieldsFor] = useState<VoucherTemplateRow | null>(null);
  const [templateForm] = Form.useForm<TemplateFormValues>();
  const [templateError, setTemplateError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFor, setDeleteFor] = useState<VoucherTemplateRow | null>(null);
  const queryClient = useQueryClient();
  const [messageApi, messageContextHolder] = message.useMessage();

  const listQuery = useQuery({
    queryKey: ['voucherTemplates', code, name, page, pageSize],
    queryFn: () => fetchVoucherTemplates({ code: code || undefined, name: name || undefined, page, pageSize }),
    placeholderData: keepPreviousData,
  });

  const createMutation = useMutation({
    mutationFn: createVoucherTemplate,
    onSuccess: () => {
      messageApi.success('凭证表已创建', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['voucherTemplates'] });
    },
    onError: (error: unknown) => setTemplateError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: components['schemas']['VoucherTemplateUpdateRequest']) => updateVoucherTemplate(editing?.id as number, payload),
    onSuccess: () => {
      messageApi.success('凭证表已更新', 1);
      closeForm();
      queryClient.invalidateQueries({ queryKey: ['voucherTemplates'] });
    },
    onError: (error: unknown) => setTemplateError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: deleteVoucherTemplate,
    onSuccess: () => {
      messageApi.success('凭证表已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['voucherTemplates'] });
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
    setTemplateError(null);
    templateForm.resetFields();
  };

  const openCreate = () => {
    setEditing(null);
    setFormOpen(true);
  };

  const openEdit = (row: VoucherTemplateRow) => {
    setEditing(row);
    setFormOpen(true);
  };

  const handleSubmit = (values: TemplateFormValues) => {
    const payload = {
      code: values.code,
      name: values.name,
      description: values.description?.trim() || undefined,
      effectiveFrom: values.effectiveRange?.[0]?.format('YYYY-MM-DD') ?? '',
      effectiveTo: values.effectiveRange?.[1]?.format('YYYY-MM-DD'),
    };
    if (editing) {
      updateMutation.mutate({ ...payload, rowVersion: editing.rowVersion ?? 0 });
    } else {
      createMutation.mutate({ ...payload, requestId: generateRequestId() });
    }
  };

  const columns: TableProps<VoucherTemplateRow>['columns'] = [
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
    <PageShell
      title="凭证表定义"
      description="凭证表头行配置：字段行、必输/汇总/反冲设置、生效失效、复制、删除。"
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
        <Form.Item label="凭证表编码" name="code">
          <Input placeholder="模糊查询" allowClear style={{ width: 180 }} />
        </Form.Item>
        <Form.Item label="凭证表名称" name="name">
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
              新建凭证表
            </Button>
          </Space>
        </Form.Item>
      </Form>
      <Panel>
        <Table<VoucherTemplateRow>
          size="small"
          rowKey={(row) => row.id ?? row.code ?? ''}
          columns={columns}
          dataSource={listQuery.data?.list ?? []}
          loading={listQuery.isFetching}
          locale={{ emptyText: <Empty description="暂无凭证表" /> }}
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
        title={editing ? '编辑凭证表' : '新建凭证表'}
        open={formOpen}
        onCancel={closeForm}
        onOk={() => templateForm.submit()}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
        destroyOnHidden
      >
        {templateError && (
          <div style={{ marginTop: 16 }}>
            <ErrorAlert
              code={templateError.code}
              message="凭证表保存失败"
              errorMessages={extractErrorMessages(templateError)}
              traceId={templateError.traceId ?? undefined}
              closable
              onClose={() => setTemplateError(null)}
            />
          </div>
        )}
        <TemplateForm
          form={templateForm}
          editing={editing}
          onFinish={handleSubmit}
        />
      </Modal>

      <VoucherTemplateFieldDrawer template={fieldsFor} onClose={() => setFieldsFor(null)} />

      <ConfirmDangerModal
        open={deleteFor !== null}
        title={
          deleteFor
            ? `确认删除凭证表「${deleteFor.code ?? ''} ${deleteFor.name ?? ''}」？`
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
    </PageShell>
  );
}

function TemplateForm({
  form,
  editing,
  onFinish,
}: {
  form: ReturnType<typeof Form.useForm<TemplateFormValues>>[0];
  editing: VoucherTemplateRow | null;
  onFinish: (values: TemplateFormValues) => void;
}) {
  const initialValues = editing
    ? {
        code: editing.code,
        name: editing.name,
        description: editing.description,
        effectiveRange: editing.effectiveFrom
          ? [dayjs(editing.effectiveFrom), editing.effectiveTo ? dayjs(editing.effectiveTo) : null]
          : null,
      }
    : undefined;

  return (
    <Form<TemplateFormValues>
      form={form}
      layout="vertical"
      onFinish={onFinish}
      initialValues={initialValues}
      style={{ marginTop: 16 }}
    >
      <Form.Item label="凭证表编码" name="code" rules={[{ required: true, message: '请输入凭证表编码' }]}>
        <Input placeholder="如 PAY_VOUCHER" />
      </Form.Item>
      <Form.Item label="凭证表名称" name="name" rules={[{ required: true, message: '请输入凭证表名称' }]}>
        <Input placeholder="如 付款凭证" />
      </Form.Item>
      <Form.Item label="描述" name="description">
        <Input.TextArea rows={2} maxLength={512} />
      </Form.Item>
      <Form.Item
        label="生效区间"
        name="effectiveRange"
        rules={[{ required: true, message: '请选择生效日期' }]}
      >
        <DatePicker.RangePicker format="YYYY-MM-DD" style={{ width: '100%' }} />
      </Form.Item>
    </Form>
  );
}

interface FieldFormValues {
  fieldCode: string;
  fieldName: string;
  fieldType: string;
  required?: boolean;
  length?: number;
  precision?: number;
  summaryMethod?: string;
  reversalFlag?: boolean;
  displayOrder?: number;
}

function VoucherTemplateFieldDrawer({ template, onClose }: { template: VoucherTemplateRow | null; onClose: () => void }) {
  const queryClient = useQueryClient();
  const [fieldForm] = Form.useForm<FieldFormValues>();
  const [editingId, setEditingId] = useState<number | null>(null);
  const [fieldError, setFieldError] = useState<ApiError | null>(null);
  const [actionError, setActionError] = useState<ApiError | null>(null);
  const [deleteFieldFor, setDeleteFieldFor] = useState<VoucherTemplateFieldRow | null>(null);
  const [messageApi, messageContextHolder] = message.useMessage();
  const fieldType = Form.useWatch('fieldType', fieldForm) as string | undefined;

  const templateId = template?.id;

  const fieldsQuery = useQuery({
    queryKey: ['voucherTemplateFields', templateId],
    queryFn: () => fetchFields(templateId as number),
    enabled: templateId !== undefined,
  });

  const addMutation = useMutation({
    mutationFn: (payload: VoucherTemplateFieldPayload) => addField(templateId as number, payload),
    onSuccess: () => {
      messageApi.success('字段行已添加', 1);
      fieldForm.resetFields();
      setFieldError(null);
      queryClient.invalidateQueries({ queryKey: ['voucherTemplateFields', templateId] });
    },
    onError: (error: unknown) => setFieldError(toApiError(error)),
  });

  const updateMutation = useMutation({
    mutationFn: (payload: VoucherTemplateFieldPayload & { rowVersion: number }) =>
      updateField(templateId as number, editingId as number, payload),
    onSuccess: () => {
      messageApi.success('字段行已更新', 1);
      fieldForm.resetFields();
      setEditingId(null);
      setFieldError(null);
      queryClient.invalidateQueries({ queryKey: ['voucherTemplateFields', templateId] });
    },
    onError: (error: unknown) => setFieldError(toApiError(error)),
  });

  const deleteMutation = useMutation({
    mutationFn: (fieldId: number) => deleteField(templateId as number, fieldId),
    onSuccess: () => {
      messageApi.success('字段行已删除', 1);
      setActionError(null);
      queryClient.invalidateQueries({ queryKey: ['voucherTemplateFields', templateId] });
    },
    onError: (error: Error) =>
      setActionError(
        error instanceof ApiError
          ? error
          : new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: error.message }),
      ),
  });

  const handleSubmitField = (values: FieldFormValues) => {
    const payload: VoucherTemplateFieldPayload & { rowVersion?: number } = {
      fieldCode: values.fieldCode,
      fieldName: values.fieldName,
      fieldType: values.fieldType,
      required: values.required ?? false,
      length: values.length,
      precision: values.precision,
      summaryMethod: values.summaryMethod,
      reversalFlag: values.reversalFlag ?? false,
      displayOrder: values.displayOrder ?? 0,
    };
    if (editingId !== null) {
      const current = (fieldsQuery.data ?? []).find((field) => field.id === editingId);
      updateMutation.mutate({ ...payload, rowVersion: current?.rowVersion ?? 0 });
    } else {
      addMutation.mutate(payload);
    }
  };

  const startEdit = (field: VoucherTemplateFieldRow) => {
    setEditingId(field.id ?? null);
    setFieldError(null);
    fieldForm.setFieldsValue({
      fieldCode: field.fieldCode,
      fieldName: field.fieldName,
      fieldType: field.fieldType,
      required: field.required,
      // 契约收紧后响应字段含 null（未设置），表单值域不含 null——统一归一为 undefined
      length: field.length ?? undefined,
      precision: field.precision ?? undefined,
      summaryMethod: field.summaryMethod ?? undefined,
      reversalFlag: field.reversalFlag,
      displayOrder: field.displayOrder ?? undefined,
    });
  };

  const columns: TableProps<VoucherTemplateFieldRow>['columns'] = [
    { title: '字段编码', dataIndex: 'fieldCode', key: 'fieldCode', width: 110 },
    { title: '字段名称', dataIndex: 'fieldName', key: 'fieldName', width: 140 },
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
    { title: '长度', dataIndex: 'length', key: 'length', width: 70 },
    { title: '精度', dataIndex: 'precision', key: 'precision', width: 70 },
    {
      title: '汇总',
      dataIndex: 'summaryMethod',
      key: 'summaryMethod',
      width: 80,
      render: (value: string | undefined) => SUMMARY_METHOD_LABELS[value ?? ''] ?? '—',
    },
    {
      title: '反冲',
      dataIndex: 'reversalFlag',
      key: 'reversalFlag',
      width: 60,
      render: (reversalFlag: boolean | undefined) => (reversalFlag ? '是' : '否'),
    },
    { title: '顺序', dataIndex: 'displayOrder', key: 'displayOrder', width: 70 },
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
      title={template ? `字段行维护 · ${template.code ?? ''} ${template.name ?? ''}` : '字段行维护'}
      open={template !== null}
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
      <Form<FieldFormValues>
        form={fieldForm}
        layout="inline"
        onFinish={handleSubmitField}
        style={{ rowGap: 8, marginBottom: 16 }}
      >
        <Form.Item label="字段编码" name="fieldCode" rules={[{ required: true, message: '请输入字段编码' }]}>
          <Input placeholder="如 VALUE1" style={{ width: 120 }} />
        </Form.Item>
        <Form.Item label="字段名称" name="fieldName" rules={[{ required: true, message: '请输入字段名称' }]}>
          <Input placeholder="如 金额" style={{ width: 120 }} />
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
          <InputNumber min={1} style={{ width: 80 }} />
        </Form.Item>
        <Form.Item
          label="精度"
          name="precision"
          rules={fieldType === 'DECIMAL' ? [{ required: true, message: 'DECIMAL 类型须配置精度' }] : undefined}
        >
          <InputNumber min={0} style={{ width: 80 }} />
        </Form.Item>
        <Form.Item label="汇总方式" name="summaryMethod">
          <Select options={SUMMARY_METHOD_OPTIONS} allowClear style={{ width: 150 }} />
        </Form.Item>
        <Form.Item label="反冲" name="reversalFlag" valuePropName="checked" initialValue={false}>
          <Switch />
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
        <Table<VoucherTemplateFieldRow>
          rowKey={(row) => row.id ?? row.fieldCode ?? ''}
          columns={columns}
          dataSource={fieldsQuery.data ?? []}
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
            删除后不可恢复；该字段行从当前凭证表版本内容中移除。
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

export default VoucherTemplateListPage;
