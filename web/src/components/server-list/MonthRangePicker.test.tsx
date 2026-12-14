import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { currentMonth } from './queryParams';
import MonthRangePicker from './MonthRangePicker';

describe('MonthRangePicker', () => {
  it('默认当月：以 currentMonth 为初值渲染当月（单月 = 整月口径）', () => {
    const month = currentMonth(new Date('2026-11-14T10:00:00'));
    render(<MonthRangePicker value={[month, month]} onChange={() => {}} />);
    const inputs = document.querySelectorAll<HTMLInputElement>('.ant-picker-input input');
    expect(inputs).toHaveLength(2);
    expect(inputs[0].value).toBe('2026-11');
    expect(inputs[1].value).toBe('2026-11');
  });

  it('渲染受控值（yyyy-MM）', () => {
    render(<MonthRangePicker value={['2026-01', '2026-12']} onChange={() => {}} />);
    const inputs = document.querySelectorAll<HTMLInputElement>('.ant-picker-input input');
    expect(inputs).toHaveLength(2);
    expect(inputs[0].value).toBe('2026-01');
    expect(inputs[1].value).toBe('2026-12');
  });

  it('选择合法范围后以 yyyy-MM 回传', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<MonthRangePicker value={['2026-01', '2026-06']} onChange={onChange} />);

    // 打开面板后依次点选起止月（月面板单元格为 ant-picker-cell，title 标注 yyyy-MM）
    await user.click(document.querySelectorAll<HTMLInputElement>('.ant-picker-input input')[0]);
    await user.click(document.querySelector('.ant-picker-month-panel .ant-picker-cell[title="2026-03"]')!);
    await user.click(document.querySelector('.ant-picker-month-panel .ant-picker-cell[title="2026-12"]')!);

    expect(onChange).toHaveBeenCalledWith(['2026-03', '2026-12']);
  });

  it('跨度超过 12 个连续月显示上限提示（12 个月为上限）', () => {
    // 2026-01 ~ 2027-01 = 13 个月，超限
    const { rerender } = render(<MonthRangePicker value={['2026-01', '2027-01']} onChange={() => {}} />);
    expect(screen.getByText(/月份跨度最多 12 个月/)).toBeInTheDocument();
    expect(screen.getByText(/当前 13 个月/)).toBeInTheDocument();

    // 恰好 12 个连续月合法
    rerender(<MonthRangePicker value={['2026-01', '2026-12']} onChange={() => {}} />);
    expect(screen.queryByText(/月份跨度最多/)).not.toBeInTheDocument();
  });

  it('起止颠倒显示提示', () => {
    render(<MonthRangePicker value={['2026-06', '2026-01']} onChange={() => {}} />);
    expect(screen.getByText('开始月份不能晚于结束月份')).toBeInTheDocument();
  });

  it('时间快捷项：本月 / 近 3 月 写入对应区间（§8.3）', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(
      <MonthRangePicker
        value={['2026-10', '2026-11']}
        onChange={onChange}
        today={new Date('2026-11-14T10:00:00')}
      />,
    );
    const openInput = async () => {
      await user.click(document.querySelectorAll<HTMLInputElement>('.ant-picker-input input')[0]);
    };

    // 本月：单月区间
    await openInput();
    await user.click(screen.getByText('本月'));
    expect(onChange).toHaveBeenLastCalledWith(['2026-11', '2026-11']);

    // 近 3 月：含本月共 3 个连续月
    await openInput();
    await user.click(screen.getByText('近 3 月'));
    expect(onChange).toHaveBeenLastCalledWith(['2026-09', '2026-11']);
  });
});
