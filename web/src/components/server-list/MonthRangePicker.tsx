import { DatePicker, Space, Typography } from 'antd';
import type { RangePickerProps } from 'antd/es/date-picker';
import dayjs, { type Dayjs } from 'dayjs';

import { MAX_MONTH_RANGE_MONTHS, MONTH_FORMAT, validateMonthRange } from './queryParams';

const { RangePicker } = DatePicker;

/**
 * 月维度期间范围选择（N5 两层拆分的报表层）：最多 12 个连续月，超限即内联提示；
 * 默认期间由上层用 queryParams.currentMonth（当月，单月 = 整月口径）给定。
 * value/onChange 签名可直接放入 antd Form.Item。
 */
export interface MonthRangePickerProps {
  /** [monthFrom, monthTo]，yyyy-MM */
  value: [string, string];
  /** 选择完成后回传（yyyy-MM） */
  onChange: (value: [string, string]) => void;
  /** 跨度上限（含两端，单位：月），默认 12 */
  maxMonths?: number;
  /** 仅测试用：覆盖“今天”以稳定快捷项区间（与 useUrlQueryState.today 同口径） */
  today?: Date;
}

function MonthRangePicker({ value, onChange, maxMonths = MAX_MONTH_RANGE_MONTHS, today }: MonthRangePickerProps) {
  // 时间快捷项（§8.3）：本月 / 近 3 月，均 ≤12 连续自然月；value 惰性求值，点击时以“今天”计算
  const now = dayjs(today ?? new Date());
  const presets: RangePickerProps['presets'] = [
    { label: '本月', value: () => [now, now] },
    { label: '近 3 月', value: () => [now.subtract(2, 'month'), now] },
  ];

  const handleRangeChange: RangePickerProps['onChange'] = (dates) => {
    if (dates && dates[0] && dates[1]) {
      onChange([dates[0].format(MONTH_FORMAT), dates[1].format(MONTH_FORMAT)]);
    }
  };

  const error = validateMonthRange(value[0], value[1], maxMonths);

  return (
    <Space direction="vertical" size={0} style={{ width: 'auto' }}>
      <RangePicker
        picker="month"
        format={MONTH_FORMAT}
        allowClear={false}
        presets={presets}
        value={[dayjs(value[0], MONTH_FORMAT), dayjs(value[1], MONTH_FORMAT)] as [Dayjs, Dayjs]}
        onChange={handleRangeChange}
      />
      {error ? <Typography.Text type="danger">{error}</Typography.Text> : null}
    </Space>
  );
}

export default MonthRangePicker;
