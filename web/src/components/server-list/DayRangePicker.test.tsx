import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import DayRangePicker from './DayRangePicker';
import ListToolbar from './ListToolbar';
import { currentMonthRange } from './queryParams';
import { useUrlQueryState } from './useUrlQueryState';

function LocationProbe() {
  const loc = useLocation();
  return <output data-testid="location-search">{loc.search}</output>;
}

describe('DayRangePicker', () => {
  it('渲染受控值（yyyy-MM-dd）', () => {
    render(<DayRangePicker value={['2026-11-01', '2026-11-30']} onChange={() => {}} />);
    const inputs = document.querySelectorAll<HTMLInputElement>('.ant-picker-input input');
    expect(inputs).toHaveLength(2);
    expect(inputs[0].value).toBe('2026-11-01');
    expect(inputs[1].value).toBe('2026-11-30');
  });

  it('选择合法范围后以 yyyy-MM-dd 回传', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<DayRangePicker value={['2026-11-01', '2026-11-15']} onChange={onChange} />);

    // 打开面板后依次点选起止日（面板单元格以 title 标注日期）
    await user.click(document.querySelectorAll<HTMLInputElement>('.ant-picker-input input')[0]);
    await user.click(document.querySelector('.ant-picker-cell[title="2026-11-10"]')!);
    await user.click(document.querySelector('.ant-picker-cell[title="2026-11-20"]')!);

    expect(onChange).toHaveBeenCalledWith(['2026-11-10', '2026-11-20']);
  });

  it('跨度超过 31 天显示上限提示（含首尾 31 天为上限）', () => {
    const { rerender } = render(<DayRangePicker value={['2026-10-01', '2026-11-30']} onChange={() => {}} />);
    expect(screen.getByText(/日期跨度最多 31 天/)).toBeInTheDocument();
    expect(screen.getByText(/当前 61 天/)).toBeInTheDocument();

    // 含首尾恰好 31 天合法
    rerender(<DayRangePicker value={['2026-11-01', '2026-12-01']} onChange={() => {}} />);
    expect(screen.queryByText(/日期跨度最多/)).not.toBeInTheDocument();
  });

  it('时间快捷项：今日 / 近 7 天 / 本月 写入对应区间（§8.3）', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(
      <DayRangePicker
        value={['2026-11-01', '2026-11-14']}
        onChange={onChange}
        today={new Date('2026-11-14T10:00:00')}
      />,
    );
    const openInput = async () => {
      await user.click(document.querySelectorAll<HTMLInputElement>('.ant-picker-input input')[0]);
    };

    // 今日：单日区间
    await openInput();
    await user.click(screen.getByText('今日'));
    expect(onChange).toHaveBeenLastCalledWith(['2026-11-14', '2026-11-14']);

    // 近 7 天：含今天共 7 天
    await openInput();
    await user.click(screen.getByText('近 7 天'));
    expect(onChange).toHaveBeenLastCalledWith(['2026-11-08', '2026-11-14']);

    // 本月：当月 1 号至月末
    await openInput();
    await user.click(screen.getByText('本月'));
    expect(onChange).toHaveBeenLastCalledWith(['2026-11-01', '2026-11-30']);
  });

  it('URL 同步：与 ListToolbar + useUrlQueryState 组合，查询写入整月默认、重置回当月', async () => {
    const user = userEvent.setup();

    function Demo() {
      const { state, setConditions, setPagination, reset } = useUrlQueryState({
        extraKeys: [],
        today: new Date('2026-11-14'),
      });
      return (
        <>
          <ListToolbar onSearch={() => setPagination({ page: 1 })} onReset={reset}>
            <DayRangePicker
              value={[state.dateFrom, state.dateTo]}
              onChange={([dateFrom, dateTo]) => setConditions({ dateFrom, dateTo })}
            />
          </ListToolbar>
          <LocationProbe />
        </>
      );
    }

    const [defaultFrom, defaultTo] = currentMonthRange(new Date('2026-11-14'));
    render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );

    // 点查询：默认整月（当月 1 号至月末）写入 URL
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain(`dateFrom=${defaultFrom}`);
      expect(search).toContain(`dateTo=${defaultTo}`);
    });

    // 重置 → 回当月整月、回到第 1 页（page 参数省略）
    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain(`dateFrom=${defaultFrom}`);
      expect(search).toContain(`dateTo=${defaultTo}`);
      expect(search).not.toContain('page=');
    });
  });
});
