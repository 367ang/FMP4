import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import DayRangePicker from './DayRangePicker';
import ListToolbar from './ListToolbar';
import MonthRangePicker from './MonthRangePicker';
import ServerPagination from './ServerPagination';
import { currentMonth, currentMonthRange } from './queryParams';
import { useUrlQueryState } from './useUrlQueryState';

function LocationProbe() {
  const loc = useLocation();
  return <output data-testid="location-search">{loc.search}</output>;
}

describe('useUrlQueryState 日模式（默认）URL 同步', () => {
  it('查询后 dateFrom/dateTo 写入 URL；翻页写 page；重置回当月并回到第 1 页', async () => {
    const user = userEvent.setup();

    function Demo() {
      const { state, setConditions, setPagination, reset } = useUrlQueryState({
        extraKeys: ['bizNo'],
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
          <button type="button" onClick={() => setPagination({ page: 3 })}>
            翻到第3页
          </button>
          <output data-testid="state">{JSON.stringify(state)}</output>
          <LocationProbe />
        </>
      );
    }

    render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );

    // 翻到第 3 页：URL 应携带 page=3
    await user.click(screen.getByRole('button', { name: '翻到第3页' }));
    await waitFor(() => {
      expect(screen.getByTestId('location-search').textContent).toContain('page=3');
    });

    // 重置：回到当月整月、page=1（URL 清空 page）
    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    await waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('dateFrom=2026-11-01');
      expect(search).toContain('dateTo=2026-11-30');
      expect(search).not.toContain('page=');
    });
    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.page).toBe(1);
  });

  it('URL 日期非法时回退当月', () => {
    function Demo() {
      const { state } = useUrlQueryState({ extraKeys: [], today: new Date('2026-11-14') });
      return <output data-testid="state">{JSON.stringify(state)}</output>;
    }
    render(
      <MemoryRouter initialEntries={['/?dateFrom=2026-01-01&dateTo=2026-12-31']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );
    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.dateFrom).toBe('2026-11-01');
    expect(state.dateTo).toBe('2026-11-30');
  });
});

describe('useUrlQueryState 月模式（报表页月维度）', () => {
  it('默认当月（单月 = 整月口径）', () => {
    function Demo() {
      const { state } = useUrlQueryState({ mode: 'month', extraKeys: [], today: new Date('2026-11-14') });
      return <output data-testid="state">{JSON.stringify(state)}</output>;
    }
    render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );
    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.monthFrom).toBe('2026-11');
    expect(state.monthTo).toBe('2026-11');
  });

  it('URL 月跨度超 12 个月时回退当月', () => {
    function Demo() {
      const { state } = useUrlQueryState({ mode: 'month', extraKeys: [], today: new Date('2026-11-14') });
      return <output data-testid="state">{JSON.stringify(state)}</output>;
    }
    render(
      <MemoryRouter initialEntries={['/?monthFrom=2026-01&monthTo=2027-01']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );
    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.monthFrom).toBe('2026-11');
    expect(state.monthTo).toBe('2026-11');
  });

  it('URL 同步：默认当月喂给 MonthRangePicker，查询写入 URL、选值更新、重置回当月', async () => {
    const user = userEvent.setup();

    function Demo() {
      const { state, setConditions, setPagination, reset } = useUrlQueryState({
        mode: 'month',
        extraKeys: [],
        today: new Date('2026-11-14'),
      });
      return (
        <>
          <ListToolbar onSearch={() => setPagination({ page: 1 })} onReset={reset}>
            <MonthRangePicker
              value={[state.monthFrom, state.monthTo]}
              onChange={([monthFrom, monthTo]) => setConditions({ monthFrom, monthTo })}
            />
          </ListToolbar>
          <LocationProbe />
        </>
      );
    }

    render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );

    // 默认当月喂给选择器
    const inputs = document.querySelectorAll<HTMLInputElement>('.ant-picker-input input');
    expect(inputs).toHaveLength(2);
    expect(inputs[0].value).toBe(currentMonth(new Date('2026-11-14')));
    expect(inputs[1].value).toBe(currentMonth(new Date('2026-11-14')));

    // 点查询：默认当月写入 URL
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('monthFrom=2026-11');
      expect(search).toContain('monthTo=2026-11');
    });

    // 面板选 2026-01 ~ 2026-12（12 个连续月，合法）→ URL 更新
    await user.click(inputs[0]);
    await user.click(document.querySelector('.ant-picker-month-panel .ant-picker-cell[title="2026-01"]')!);
    await user.click(document.querySelector('.ant-picker-month-panel .ant-picker-cell[title="2026-12"]')!);
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('monthFrom=2026-01');
      expect(search).toContain('monthTo=2026-12');
    });

    // 重置：回当月、回到第 1 页
    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('monthFrom=2026-11');
      expect(search).toContain('monthTo=2026-11');
      expect(search).not.toContain('page=');
    });
  });
});

describe('ServerPagination', () => {
  it('渲染页码与总数，翻页回调 page/pageSize', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ServerPagination page={2} pageSize={20} total={45} onChange={onChange} />);

    expect(screen.getByText('共 45 条')).toBeInTheDocument();
    // 翻到第 3 页
    const page3 = document.querySelector('.ant-pagination-item-3');
    expect(page3).not.toBeNull();
    await user.click(page3!);
    expect(onChange).toHaveBeenCalledWith(3, 20);
  });
});

// 防止 dayjs 仅被部分打包器按需引入造成类型问题（保留导出可访问性验证）
describe('dayjs 依赖', () => {
  it('currentMonthRange / currentMonth 可正常构造', () => {
    expect(currentMonthRange(new Date('2026-11-14T10:00:00'))).toEqual(['2026-11-01', '2026-11-30']);
    expect(currentMonth(new Date('2026-11-14T10:00:00'))).toBe('2026-11');
  });
});
