import { Button, DatePicker, Form, Space } from 'antd';
import type { RangePickerProps } from 'antd/es/date-picker';
import dayjs, { type Dayjs } from 'dayjs';
import type { ReactNode } from 'react';

import { DATE_FORMAT, MAX_DATE_RANGE_DAYS, validateDateRange } from './queryParams';

const { RangePicker } = DatePicker;

/**
 * 查询/重置通用容器（§4.2 第 1 条）：
 * - 日期范围默认当月、跨度最多 31 天，超限提示；
 * - 提交查询、重置恢复默认期间；
 * - 查询条件通过回调交给上层（典型场景是写入 URL search params）。
 */
export interface QueryFilterBarProps {
  /** 当前日期范围（yyyy-MM-dd 元组），由上层（URL 状态）控制 */
  dateFrom: string;
  dateTo: string;
  /** 业务字段渲染（如单据号、状态等输入项），由调用方注入 */
  children?: ReactNode;
  /** 提交查询：将日期范围与表单业务字段透传给上层 */
  onSearch: (changes: { dateFrom: string; dateTo: string; extras: Record<string, string | null> }) => void;
  /** 点击重置：清空业务字段并恢复默认期间，由上层落地（一般对应 useUrlQueryState.reset） */
  onReset: () => void;
  /** 是否展示加载态（如查询中禁用按钮） */
  loading?: boolean;
  /** 最大跨度，默认 31 天 */
  maxDays?: number;
}

interface FormShape {
  range?: [Dayjs, Dayjs];
  [key: string]: unknown;
}

function normalizeExtras(values: FormShape): Record<string, string | null> {
  const extras: Record<string, string | null> = {};
  for (const [k, v] of Object.entries(values)) {
    if (k === 'range') continue;
    if (v === undefined || v === null || v === '') extras[k] = null;
    else if (typeof v === 'string') extras[k] = v;
    else extras[k] = String(v);
  }
  return extras;
}

function QueryFilterBar({
  dateFrom,
  dateTo,
  children,
  onSearch,
  onReset,
  loading,
  maxDays = MAX_DATE_RANGE_DAYS,
}: QueryFilterBarProps) {
  const [form] = Form.useForm<FormShape>();

  const disabledDate: RangePickerProps['disabledDate'] = () => false;

  const handleFinish = (values: FormShape) => {
    const range = values.range;
    const from = range?.[0]?.format(DATE_FORMAT) ?? dateFrom;
    const to = range?.[1]?.format(DATE_FORMAT) ?? dateTo;
    const err = validateDateRange(from, to, maxDays);
    if (err) {
      form.setFields([{ name: 'range', errors: [err] }]);
      return;
    }
    onSearch({ dateFrom: from, dateTo: to, extras: normalizeExtras(values) });
  };

  const handleReset = () => {
    form.resetFields();
    onReset();
  };

  return (
    <Form
      form={form}
      layout="inline"
      onFinish={handleFinish}
      initialValues={{
        range: [dayjs(dateFrom, DATE_FORMAT), dayjs(dateTo, DATE_FORMAT)],
      }}
      style={{ rowGap: 8, marginBottom: 16 }}
    >
      <Form.Item
        label="会计日期"
        name="range"
        rules={[
          { required: true, message: '请选择会计日期范围' },
          {
            validator: (_, value: [Dayjs, Dayjs] | undefined) => {
              if (!value || value.length !== 2) return Promise.resolve();
              const err = validateDateRange(
                value[0].format(DATE_FORMAT),
                value[1].format(DATE_FORMAT),
                maxDays,
              );
              return err ? Promise.reject(new Error(err)) : Promise.resolve();
            },
          },
        ]}
      >
        <RangePicker format={DATE_FORMAT} allowClear={false} disabledDate={disabledDate} />
      </Form.Item>
      {children}
      <Form.Item>
        <Space>
          <Button type="primary" htmlType="submit" loading={loading}>
            查询
          </Button>
          <Button htmlType="button" onClick={handleReset} disabled={loading}>
            重置
          </Button>
        </Space>
      </Form.Item>
    </Form>
  );
}

export default QueryFilterBar;
