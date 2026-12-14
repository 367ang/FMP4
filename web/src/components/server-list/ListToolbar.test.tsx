import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import ListToolbar from './ListToolbar';

describe('ListToolbar', () => {
  it('渲染查询/重置按钮；未传 onExport 不显示导出', async () => {
    const user = userEvent.setup();
    const onSearch = vi.fn();
    const onReset = vi.fn();
    render(<ListToolbar onSearch={onSearch} onReset={onReset} />);

    expect(screen.queryByRole('button', { name: '导 出' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: '查 询' }));
    await user.click(screen.getByRole('button', { name: '重 置' }));
    expect(onSearch).toHaveBeenCalledTimes(1);
    expect(onReset).toHaveBeenCalledTimes(1);
  });

  it('传入 onExport 显示导出按钮并回调', async () => {
    const user = userEvent.setup();
    const onExport = vi.fn();
    render(<ListToolbar onSearch={() => {}} onReset={() => {}} onExport={onExport} />);

    await user.click(screen.getByRole('button', { name: '导 出' }));
    expect(onExport).toHaveBeenCalledTimes(1);
  });

  it('loading：查询按钮 loading、重置禁用；exporting：导出按钮 loading', () => {
    render(<ListToolbar onSearch={() => {}} onReset={() => {}} onExport={() => {}} loading exporting />);

    // antd 对两字中文按钮自动插空格（loading 图标存在时可能不插），用正则兼容
    const search = screen.getByRole('button', { name: /查\s*询/ });
    expect(search).toHaveClass('ant-btn-loading');
    expect(screen.getByRole('button', { name: /重\s*置/ })).toBeDisabled();

    const exportBtn = screen.getByRole('button', { name: /导\s*出/ });
    expect(exportBtn).toHaveClass('ant-btn-loading');
  });

  it('exportDisabled：导出按钮渲染为禁用态且不回调（P5-07 评审收口）', async () => {
    const user = userEvent.setup();
    const onExport = vi.fn();
    render(<ListToolbar onSearch={() => {}} onReset={() => {}} onExport={onExport} exportDisabled />);

    const exportBtn = screen.getByRole('button', { name: /导\s*出/ });
    expect(exportBtn).toBeDisabled();
    await user.click(exportBtn);
    expect(onExport).not.toHaveBeenCalled();
  });

  it('筛选字段经 children 渲染', () => {
    render(
      <ListToolbar onSearch={() => {}} onReset={() => {}}>
        <input aria-label="单据号" />
      </ListToolbar>,
    );
    expect(screen.getByLabelText('单据号')).toBeInTheDocument();
  });

  it('未传 advanced：不渲染「展开筛选」切换（行为与现状完全一致）', () => {
    render(<ListToolbar onSearch={() => {}} onReset={() => {}} />);
    expect(screen.queryByRole('button', { name: /展\s*开\s*筛\s*选/ })).not.toBeInTheDocument();
  });

  it('传入 advanced：切换按钮控制低频区显隐，查询/重置/导出语义不变（§8.3 折叠槽）', async () => {
    const user = userEvent.setup();
    const onSearch = vi.fn();
    render(
      <ListToolbar onSearch={onSearch} onReset={() => {}} advanced={<span>低频条件</span>}>
        <input aria-label="关键词" />
      </ListToolbar>,
    );
    // 默认收起
    expect(screen.queryByText('低频条件')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /展\s*开\s*筛\s*选/ }));
    expect(screen.getByText('低频条件')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /收\s*起\s*筛\s*选/ })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /收\s*起\s*筛\s*选/ }));
    expect(screen.queryByText('低频条件')).not.toBeInTheDocument();

    // 三按钮语义不变：查询仍可回调
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));
    expect(onSearch).toHaveBeenCalledTimes(1);
  });
});
