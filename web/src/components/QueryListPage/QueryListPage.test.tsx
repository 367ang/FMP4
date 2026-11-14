import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import dayjs from 'dayjs';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';

import QueryFilterBar from './QueryFilterBar';
import { useUrlQueryState } from './useUrlQueryState';

function LocationProbe() {
  const loc = useLocation();
  return <output data-testid="location-search">{loc.search}</output>;
}

describe('QueryFilterBar 关键交互', () => {
  it('URL 中的日期跨度 > 31 天时，提交被表单校验拦截且不调用 onSearch', async () => {
    const user = userEvent.setup();
    const onSearch = vi.fn();
    // 直接给组件传入跨度为 60 天的范围（模拟手工输入后绕过 URL 校验的情形）
    render(
      <MemoryRouter>
        <QueryFilterBar
          dateFrom="2026-01-01"
          dateTo="2026-03-01"
          onSearch={onSearch}
          onReset={() => {}}
        />
      </MemoryRouter>,
    );

    await user.click(screen.getByRole('button', { name: '查 询' }));

    await waitFor(() => {
      expect(screen.getByText(/日期跨度最多 31 天/)).toBeInTheDocument();
    });
    expect(onSearch).not.toHaveBeenCalled();
  });

  it('URL 同步：查询后 page/dateFrom/dateTo 写入 URL，重置回当月并回到第 1 页', async () => {
    const user = userEvent.setup();

    function Demo() {
      const { state, setConditions, setPagination, reset } = useUrlQueryState({
        extraKeys: ['bizNo'],
        today: new Date('2026-11-14'),
      });
      return (
        <>
          <QueryFilterBar
            dateFrom={state.dateFrom}
            dateTo={state.dateTo}
            onSearch={(c) => setConditions(c)}
            onReset={reset}
          />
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

    // 初始：当月
    expect(screen.getByTestId('location-search').textContent).toBe('');

    // 翻到第 3 页：URL 应携带 page=3
    await user.click(screen.getByRole('button', { name: '翻到第3页' }));
    await waitFor(() => {
      expect(screen.getByTestId('location-search').textContent).toContain('page=3');
    });

    // 重置：回到当月、page=1（URL 清空 page）
    await user.click(screen.getByRole('button', { name: '重 置' }));
    await waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('dateFrom=2026-11-01');
      expect(search).toContain('dateTo=2026-11-30');
      expect(search).not.toContain('page=');
    });
    const state = JSON.parse(screen.getByTestId('state').textContent ?? '{}');
    expect(state.page).toBe(1);
  });

  it('重置恢复默认期间：初始为合法日期时点击重置仍回当月', async () => {
    // 构造一个 URL 是合法日期的场景，确认重置按钮行为
    function Demo() {
      const { state, setConditions, reset } = useUrlQueryState({
        extraKeys: [],
        today: new Date('2026-11-14'),
      });
      return (
        <>
          <QueryFilterBar
            dateFrom={state.dateFrom}
            dateTo={state.dateTo}
            onSearch={(c) => setConditions(c)}
            onReset={reset}
          />
          <LocationProbe />
        </>
      );
    }
    const user = userEvent.setup();
    render(
      <MemoryRouter initialEntries={['/?dateFrom=2026-11-01&dateTo=2026-11-15']}>
        <Routes>
          <Route path="/" element={<Demo />} />
        </Routes>
      </MemoryRouter>,
    );
    // 直接点重置：应回到 2026-11-01 ~ 2026-11-30
    await user.click(screen.getByRole('button', { name: '重 置' }));
    await waitFor(() => {
      const s = screen.getByTestId('location-search').textContent ?? '';
      expect(s).toContain('dateFrom=2026-11-01');
      expect(s).toContain('dateTo=2026-11-30');
    });
  });

  it('dayjs 与 RangePicker 默认值正确传入', () => {
    render(
      <MemoryRouter>
        <QueryFilterBar dateFrom="2026-11-01" dateTo="2026-11-30" onSearch={() => {}} onReset={() => {}} />
      </MemoryRouter>,
    );
    const inputs = document.querySelectorAll<HTMLInputElement>('.ant-picker-input input');
    expect(inputs.length).toBeGreaterThanOrEqual(2);
    expect(inputs[0].value).toBe('2026-11-01');
    expect(inputs[1].value).toBe('2026-11-30');
  });
});

// 防止 dayjs 仅被部分打包器按需引入造成类型问题（保留导出可访问性验证）
describe('dayjs 依赖', () => {
  it('可正常构造', () => {
    expect(dayjs('2026-11-14').isValid()).toBe(true);
  });
});
