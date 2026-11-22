import { useMutation } from '@tanstack/react-query';
import { Form, Input, InputNumber, Modal, Select, Typography, message } from 'antd';
import { useEffect } from 'react';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';

type SubEventRow = components['schemas']['SubEventResponse'];
type ViewColumnRow = components['schemas']['ViewColumn'];

/**
 * 子事件编辑弹窗（规则域私有组件）：子事件表格行编辑的添加/编辑表单。
 * 字段选择一律走来源视图列元数据（不手输列名，概要设计 §4.3）；保存成功后回调父组件刷新事件详情。
 */
function SubEventEditModal({
  open,
  onClose,
  eventId,
  mode,
  initial,
  viewColumns,
  onSaved,
}: {
  open: boolean;
  onClose: () => void;
  /** 所属会计事件 ID */
  eventId?: number;
  mode: 'create' | 'edit';
  /** 编辑模式的回填行 */
  initial?: SubEventRow;
  /** 来源视图列元数据（ columnName 小写 + dataType） */
  viewColumns: ViewColumnRow[];
  /** 保存成功回调（父组件刷新事件详情与列表） */
  onSaved: () => void;
}) {
  const [form] = Form.useForm<{
    name: string;
    description?: string;
    primaryKeyField?: string;
    companyField?: string;
    bizNoField?: string;
    dateField?: string;
    displayOrder?: number;
  }>();
  const [messageApi, messageContextHolder] = message.useMessage();

  // 打开时回填：新建清空，编辑回填行值
  useEffect(() => {
    if (!open) return;
    if (mode === 'edit' && initial) {
      form.setFieldsValue({
        name: initial.name,
        // 契约收紧后响应字段含 null（未设置），表单值域不含 null——统一归一为 undefined
        description: initial.description ?? undefined,
        primaryKeyField: initial.primaryKeyField,
        companyField: initial.companyField ?? undefined,
        bizNoField: initial.bizNoField,
        dateField: initial.dateField,
        displayOrder: initial.displayOrder ?? undefined,
      });
    } else {
      form.resetFields();
    }
  }, [open, mode, initial, form]);

  const saveMutation = useMutation({
    mutationFn: async (values: {
      name: string;
      description?: string;
      primaryKeyField?: string;
      companyField?: string;
      bizNoField?: string;
      dateField?: string;
      displayOrder?: number;
    }) => {
      if (mode === 'create') {
        return httpClient.post<SubEventRow>(`/api/v1/accounting-events/${eventId}/sub-events`, {
          body: {
            name: values.name,
            description: values.description,
            primaryKeyField: values.primaryKeyField as string,
            companyField: values.companyField,
            bizNoField: values.bizNoField as string,
            dateField: values.dateField as string,
            displayOrder: values.displayOrder ?? 0,
          },
        });
      }
      return httpClient.put<SubEventRow>(
        `/api/v1/accounting-events/${eventId}/sub-events/${initial?.id}`,
        {
          body: {
            name: values.name,
            description: values.description,
            primaryKeyField: values.primaryKeyField as string,
            companyField: values.companyField,
            bizNoField: values.bizNoField as string,
            dateField: values.dateField as string,
            displayOrder: values.displayOrder ?? 0,
            rowVersion: initial?.rowVersion ?? 0,
          },
        },
      );
    },
    onSuccess: () => {
      messageApi.success(mode === 'create' ? '子事件已添加' : '子事件已保存', 1);
      onSaved();
      onClose();
    },
  });

  const columnOptions = viewColumns.map((column) => ({
    value: column.columnName ?? '',
    label: `${column.columnName ?? ''}（${column.dataType ?? ''}）`,
  }));

  const handleOk = async () => {
    try {
      const values = await form.validateFields();
      saveMutation.mutate(values);
    } catch {
      // 表单校验失败时 AntD 已在表单内展示错误
    }
  };

  return (
    <Modal
      title={mode === 'create' ? '添加子事件' : `编辑子事件 · ${initial?.name ?? ''}`}
      open={open}
      onCancel={() => {
        if (!saveMutation.isPending) onClose();
      }}
      onOk={handleOk}
      confirmLoading={saveMutation.isPending}
      okText="保存"
      destroyOnHidden
    >
      {messageContextHolder}
      {saveMutation.isError && saveMutation.error instanceof ApiError && (
        <div style={{ marginBottom: 12 }}>
          <ErrorAlert
            code={saveMutation.error.code}
            message={saveMutation.error.message}
            details={saveMutation.error.details ?? undefined}
            traceId={saveMutation.error.traceId ?? undefined}
            closable
            onClose={() => saveMutation.reset()}
          />
        </div>
      )}
      <Form form={form} layout="vertical" style={{ marginTop: 12 }}>
        <Form.Item
          label="子事件名称"
          name="name"
          rules={[{ required: true, message: '请输入子事件名称' }]}
          extra="事件内唯一"
        >
          <Input placeholder="如 付款单成交-标准" />
        </Form.Item>
        <Form.Item label="描述" name="description">
          <Input.TextArea rows={2} placeholder="选填" />
        </Form.Item>
        <Form.Item
          label="入账基准表主键字段"
          name="primaryKeyField"
          rules={[{ required: true, message: '请选择主键字段' }]}
        >
          <Select showSearch optionFilterProp="label" options={columnOptions} placeholder="从来源视图列选择" />
        </Form.Item>
        <Form.Item label="公司段字段" name="companyField" extra="一期单组织，可空">
          <Select showSearch optionFilterProp="label" allowClear options={columnOptions} placeholder="从来源视图列选择（可空）" />
        </Form.Item>
        <Form.Item label="单据号字段" name="bizNoField" rules={[{ required: true, message: '请选择单据号字段' }]}>
          <Select showSearch optionFilterProp="label" options={columnOptions} placeholder="从来源视图列选择" />
        </Form.Item>
        <Form.Item label="日期字段" name="dateField" rules={[{ required: true, message: '请选择日期字段' }]}>
          <Select showSearch optionFilterProp="label" options={columnOptions} placeholder="从来源视图列选择" />
        </Form.Item>
        <Form.Item label="显示顺序" name="displayOrder" extra="缺省 0">
          <InputNumber min={0} style={{ width: 160 }} />
        </Form.Item>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          子事件随会计事件整体冻结；冻结版本只读。
        </Typography.Text>
      </Form>
    </Modal>
  );
}

export default SubEventEditModal;
