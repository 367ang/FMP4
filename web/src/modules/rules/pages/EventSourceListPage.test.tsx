import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import EventSourceListPage from './EventSourceListPage';

function LocationProbe() {
  const location = useLocation();
  return <output data-testid="location-search">{location.search}</output>;
}

function renderPage(initialEntry = '/rules/event-sources') {
  return render(
    <MemoryRouter initialEntries={[initialEntry]}>
      <Routes>
        <Route path="/rules/event-sources" element={<EventSourceListPage />} />
      </Routes>
      <LocationProbe />
    </MemoryRouter>,
  );
}

describe('EventSourceListPage 事件来源页（骨架）', () => {
  afterEach(() => {
    // Drawer/Modal 渲染在 body portal 中，逐用例清理避免相互干扰
    document.body.innerHTML = '';
  });

  it('渲染标题、查询区与空态列表', () => {
    renderPage();

    expect(screen.getByRole('heading', { name: '事件来源配置' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /新建事件来源/ })).toBeInTheDocument();
    expect(screen.getByText('暂无事件来源')).toBeInTheDocument();
  });

  it('查询条件编码/名称写入 URL search params，重置清空', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.type(screen.getByLabelText('编码'), 'PAY');
    await user.type(screen.getByLabelText('名称'), '付款');
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).toContain('code=PAY');
      expect(search).toContain(encodeURIComponent('付款'));
    });

    await user.click(screen.getByRole('button', { name: /重\s*置/ }));

    await vi.waitFor(() => {
      const search = screen.getByTestId('location-search').textContent ?? '';
      expect(search).not.toContain('code=');
      expect(search).not.toContain('name=');
    });
  });

  it('编辑抽屉默认目标表模式并挂载条件树', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('button', { name: /新建事件来源/ }));

    const drawerTitle = await screen.findByText('事件来源编辑');
    expect(drawerTitle).toBeInTheDocument();
    // 默认模式一：条件树挂载位存在（ConditionTreeEditor 根组 testid）
    expect(screen.getByTestId('condition-tree')).toBeInTheDocument();
    expect(screen.queryByTestId('sql-text')).not.toBeInTheDocument();
  });

  it('切换 SQL 视图模式：SQL 文本域与预览区出现、条件树卸载', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('button', { name: /新建事件来源/ }));
    await screen.findByText('事件来源编辑');

    const modeGroup = screen.getByTestId('source-mode');
    // antd Radio 按钮模式的隐藏 input 不可点（pointer-events: none），点击其 label 文本
    await user.click(within(modeGroup).getByText('SQL 视图'));

    expect(await screen.findByTestId('sql-text')).toBeInTheDocument();
    expect(screen.getByText('SQL 校验与样本预览')).toBeInTheDocument();
    expect(screen.queryByTestId('condition-tree')).not.toBeInTheDocument();

    // SQL 文本可编辑（骨架仅本地状态，提交动作待契约接入）
    await user.type(screen.getByTestId('sql-text'), 'SELECT 1');
    expect(screen.getByTestId('sql-text')).toHaveValue('SELECT 1');
  });

  it('骨架阶段保存按钮禁用；关闭抽屉后重置回目标表模式', async () => {
    const user = userEvent.setup();
    renderPage();

    await user.click(screen.getByRole('button', { name: /新建事件来源/ }));
    await screen.findByText('事件来源编辑');

    const modeGroup = screen.getByTestId('source-mode');
    await user.click(within(modeGroup).getByText('SQL 视图'));
    expect(await screen.findByTestId('sql-text')).toBeInTheDocument();

    expect(screen.getByTestId('editor-save')).toBeDisabled();

    await user.click(screen.getByRole('button', { name: /取\s*消/ }));
    // 抽屉关闭（标题卸载），重开时回到默认目标表模式
    await vi.waitFor(() => {
      expect(screen.queryByText('事件来源编辑')).not.toBeInTheDocument();
    });
    await user.click(screen.getByRole('button', { name: /新建事件来源/ }));
    expect(await screen.findByTestId('condition-tree')).toBeInTheDocument();
  });
});
