import { fireEvent, render, screen, waitFor } from '@testing-library/react';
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

  it('快速跳页（showQuickJumper）：输入目标页回车回调（§8.7）', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ServerPagination page={2} pageSize={20} total={450} onChange={onChange} />);

    const quickJumper = document.querySelector('.ant-pagination-options-quick-jumper');
    expect(quickJumper).not.toBeNull();
    const input = quickJumper!.querySelector('input')!;
    await user.type(input, '4');
    // jsdom 的 KeyboardEvent 不推导 keyCode（真实浏览器 Enter 为 13），补派发以覆盖回车跳页路径
    const enterEvent = new KeyboardEvent('keyup', { key: 'Enter', bubbles: true });
    Object.defineProperty(enterEvent, 'keyCode', { value: 13 });
    fireEvent(input, enterEvent);
    expect(onChange).toHaveBeenCalledWith(4, 20);
  });
});

describe('useUrlQueryState 排序（ADR-0010）', () => {
  function SortDemo() {
    const { state, setConditions, setPagination, setSort, reset } = useUrlQueryState({
      extraKeys: [],
      today: new Date('2026-11-14'),
    });
    return (
      <>
        <button type="button" onClick={() => setSort('code', 'asc')}>
          升序
        </button>
        <button type="button" onClick={() => setSort('code', 'desc')}>
          降序
        </button>
        <button type="button" onClick={() => setSort('code', null)}>
          取消排序
        </button>
        <button type="button" onClick={() => setPagination({ page: 3 })}>
          翻到第3页
        </button>
        <button type="button" onClick={() => setConditions({ dateFrom: '2026-11-05', dateTo: '2026-11-14' })}>
          改日期
        </button>
        <button type="button" onClick={reset}>重 置</button>
        <output data-testid="state">{JSON.stringify(state)}</output>
        <LocationProbe />
      </>
    );
  }

  function renderSortDemo(initial = '/') {
    return render(
      <MemoryRouter initialEntries={[initial]}>
        <Routes>
          <Route path="/" element={<SortDemo />} />
        </Routes>
      </MemoryRouter>,
    );
  }

  it('setSort 写入 URL：升 → 降；取消排序清参数', async () => {
    const user = userEvent.setup();
    renderSortDemo();

    await user.click(screen.getByRole('button', { name: '升序' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('sortField=code&sortOrder=asc');
    });
    const state1 = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state1.sortField).toBe('code');
    expect(state1.sortOrder).toBe('asc');

    await user.click(screen.getByRole('button', { name: '降序' }));
    await vi.waitFor(() => {
      expect(screen.getByTestId('location-search').textContent).toContain('sortField=code&sortOrder=desc');
    });

    // 取消：清参数（order 传 null）
    await user.click(screen.getByRole('button', { name: '取消排序' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('sortField=');
      expect(search).not.toContain('sortOrder=');
    });
    const state2 = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state2.sortField).toBeNull();
    expect(state2.sortOrder).toBeNull();
  });

  it('URL 解析往返：sortField+sortOrder；只传 sortField 归一升序；非法 sortOrder 回退无排序', () => {
    const { unmount } = renderSortDemo('/?sortField=code&sortOrder=desc');
    let state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.sortField).toBe('code');
    expect(state.sortOrder).toBe('desc');
    unmount();

    // 契约允许只传 sortField（默认升序）
    const { unmount: unmount2 } = renderSortDemo('/?sortField=code');
    state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.sortField).toBe('code');
    expect(state.sortOrder).toBe('asc');
    unmount2();

    // 非法 sortOrder 安全回退无排序（防止把非法值带到后端 400）
    renderSortDemo('/?sortField=code&sortOrder=middle');
    state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.sortField).toBeNull();
    expect(state.sortOrder).toBeNull();
  });

  it('排序变更页码归 1；翻页与改条件保留排序状态（§8.3/§8.4）', async () => {
    const user = userEvent.setup();
    renderSortDemo();

    await user.click(screen.getByRole('button', { name: '升序' }));
    await vi.waitFor(() => {
      expect(screen.getByTestId('location-search').textContent).toContain('sortField=code');
    });

    // 翻到第 3 页：page=3 写入且排序保留
    await user.click(screen.getByRole('button', { name: '翻到第3页' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('page=3');
      expect(search).toContain('sortField=code&sortOrder=asc');
    });

    // 再切排序：页码归 1（page 参数省略），排序更新，期间与条件保留
    await user.click(screen.getByRole('button', { name: '降序' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('page=');
      expect(search).toContain('sortField=code&sortOrder=desc');
      expect(search).toContain('dateFrom=2026-11-01');
    });

    // 改条件：页码归 1 且排序仍保留
    await user.click(screen.getByRole('button', { name: '改日期' }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('dateFrom=2026-11-05');
      expect(search).toContain('sortField=code&sortOrder=desc');
    });
  });

  it('reset 不受排序影响：清排序、恢复默认当月并归第 1 页（§8.3 重置口径）', async () => {
    const user = userEvent.setup();
    renderSortDemo();

    await user.click(screen.getByRole('button', { name: '升序' }));
    await user.click(screen.getByRole('button', { name: '改日期' }));
    await vi.waitFor(() => {
      expect(screen.getByTestId('location-search').textContent).toContain('sortField=code');
    });

    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      // 排序与业务条件清空、期间恢复默认当月、页码归 1
      expect(search).not.toContain('sortField=');
      expect(search).not.toContain('sortOrder=');
      expect(search).toContain('dateFrom=2026-11-01');
      expect(search).toContain('dateTo=2026-11-30');
      expect(search).not.toContain('page=');
    });
    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.sortField).toBeNull();
    expect(state.dateFrom).toBe('2026-11-01');
  });
});

// 防止 dayjs 仅被部分打包器按需引入造成类型问题（保留导出可访问性验证）
describe('dayjs 依赖', () => {
  it('currentMonthRange / currentMonth 可正常构造', () => {
    expect(currentMonthRange(new Date('2026-11-14T10:00:00'))).toEqual(['2026-11-01', '2026-11-30']);
    expect(currentMonth(new Date('2026-11-14T10:00:00'))).toBe('2026-11');
  });
});
