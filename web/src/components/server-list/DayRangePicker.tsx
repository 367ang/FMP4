import { DatePicker, Space, Typography } from 'antd';
import type { RangePickerProps } from 'antd/es/date-picker';
import dayjs, { type Dayjs } from 'dayjs';

import { DATE_FORMAT, MAX_DATE_RANGE_DAYS, validateDateRange } from './queryParams';

const { RangePicker } = DatePicker;

/**
 * 日维度日期范围选择（N5 两层拆分的列表层）：≤31 天（含首尾），超限即内联提示；
 * 默认期间由上层用 queryParams.currentMonthRange（整月）给定，本组件只受控取值/回传。
 * value/onChange 签名可直接放入 antd Form.Item。
 */
export interface DayRangePickerProps {
  /** [dateFrom, dateTo]，yyyy-MM-dd */
  value: [string, string];
  /** 选择完成后回传（yyyy-MM-dd） */
  onChange: (value: [string, string]) => void;
  /** 跨度上限（含首尾，单位：天），默认 31 */
  maxDays?: number;
  /** 仅测试用：覆盖“今天”以稳定快捷项区间（与 useUrlQueryState.today 同口径） */
  today?: Date;
}

function DayRangePicker({ value, onChange, maxDays = MAX_DATE_RANGE_DAYS, today }: DayRangePickerProps) {
  // 时间快捷项（§8.3）：今日 / 近 7 天 / 本月，跨度均 ≤31 天；value 惰性求值，点击时以“今天”计算
  const now = dayjs(today ?? new Date());
  const presets: RangePickerProps['presets'] = [
    { label: '今日', value: () => [now, now] },
    { label: '近 7 天', value: () => [now.subtract(6, 'day'), now] },
    { label: '本月', value: () => [now.startOf('month'), now.endOf('month')] },
  ];

  const handleRangeChange: RangePickerProps['onChange'] = (dates) => {
    if (dates && dates[0] && dates[1]) {
      onChange([dates[0].format(DATE_FORMAT), dates[1].format(DATE_FORMAT)]);
    }
  };

  const error = validateDateRange(value[0], value[1], maxDays);

  return (
    <Space direction="vertical" size={0} style={{ width: 'auto' }}>
      <RangePicker
        picker="date"
        format={DATE_FORMAT}
        allowClear={false}
        presets={presets}
        value={[dayjs(value[0], DATE_FORMAT), dayjs(value[1], DATE_FORMAT)] as [Dayjs, Dayjs]}
        onChange={handleRangeChange}
      />
      {error ? <Typography.Text type="danger">{error}</Typography.Text> : null}
    </Space>
  );
}

export default DayRangePicker;
