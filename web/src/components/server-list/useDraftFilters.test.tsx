import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { describe, expect, it } from 'vitest';

import { useDraftFilters } from './useDraftFilters';
import { useUrlQueryState } from './useUrlQueryState';

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

/** 组合演示：useUrlQueryState + useDraftFilters（凭证页同构的最小用例） */
function Demo() {
  const { state, setConditions, reset } = useUrlQueryState({
    extraKeys: ['code'] as const,
    today: new Date('2026-11-15T00:00:00'),
  });
  const { drafts, setDraft, search, reset: resetFilters } = useDraftFilters(
    ['code'],
    state.extras,
    (extras) => setConditions({ extras }),
    reset,
  );
  return (
    <div>
      <input aria-label="编码" value={drafts.code ?? ''} onChange={(e) => setDraft('code', e.target.value)} />
      <button onClick={() => search({ code: (drafts.code ?? '').trim() || null })}>查 询</button>
      <button onClick={() => setConditions({ dateFrom: '2026-11-01', dateTo: '2026-11-30' })}>改日期</button>
      <button onClick={resetFilters}>重 置</button>
      <LocationProbe />
    </div>
  );
}

function renderDemo() {
  return render(
    <QueryClientProvider client={new QueryClient()}>
      <MemoryRouter initialEntries={['/demo']}>
        <Demo />
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('useDraftFilters（草稿态筛选第三层）', () => {
  it('草稿输入即时可编辑，点查询才落地进 URL（空串归一化为未设置）', async () => {
    const user = userEvent.setup();
    renderDemo();

    const input = screen.getByLabelText('编码') as HTMLInputElement;
    await user.type(input, 'PAY  ');
    // 未点查询：URL 无 code
    expect(document.querySelector('[data-testid="location-search"]')?.textContent).not.toContain('code=');

    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    // trim 归一化后落地
    expect(document.querySelector('[data-testid="location-search"]')?.textContent).toContain('code=PAY');
  });

  it('其它条件落地（extras 对象重建）不清掉未提交草稿；重置后草稿同步清空', async () => {
    const user = userEvent.setup();
    renderDemo();

    await user.type(screen.getByLabelText('编码'), 'PAY');
    // 日期条件经 URL 落地（committed 对象身份变化，但 code 值未变）
    await user.click(screen.getByRole('button', { name: '改日期' }));
    expect((screen.getByLabelText('编码') as HTMLInputElement).value).toBe('PAY');

    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    const search = document.querySelector('[data-testid="location-search"]')?.textContent ?? '';
    expect(search).not.toContain('code=PAY');
    // 重置恢复默认整月（today 注入为 2026-11-15 → 2026-11-01 ～ 2026-11-30）
    expect(search).toContain('dateFrom=2026-11-01');
    expect(search).toContain('dateTo=2026-11-30');
    expect((screen.getByLabelText('编码') as HTMLInputElement).value).toBe('');
  });
});
