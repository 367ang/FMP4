import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import RowAction from './RowAction';
import RowActions from './RowActions';

describe('RowAction（行操作语义色 §8.2）', () => {
  it('默认 view 档：正文色 class，渲染为链接式按钮', () => {
    render(<RowAction>查看</RowAction>);
    const btn = screen.getByRole('button', { name: '查看' });
    expect(btn.className).toContain('fmp4-rowaction--view');
    expect(btn.className).toContain('ant-btn-link');
  });

  it('edit 档：accent 语义 class', () => {
    render(<RowAction tone="edit">编辑</RowAction>);
    expect(screen.getByRole('button', { name: '编辑' }).className).toContain('fmp4-rowaction--edit');
  });

  it('danger 档：danger 语义 class（不依赖 antd danger prop）', () => {
    render(<RowAction tone="danger">删除</RowAction>);
    const btn = screen.getByRole('button', { name: '删除' });
    expect(btn.className).toContain('fmp4-rowaction--danger');
    expect(btn.className).not.toContain('ant-btn-dangerous');
  });

  it('disabled 时不触发 onClick', async () => {
    const user = userEvent.setup();
    const onClick = vi.fn();
    render(
      <RowAction tone="danger" disabled onClick={onClick}>
        删除
      </RowAction>,
    );
    await user.click(screen.getByRole('button', { name: '删除' }));
    expect(onClick).not.toHaveBeenCalled();
  });

  it('点击触发 onClick', async () => {
    const user = userEvent.setup();
    const onClick = vi.fn();
    render(<RowAction onClick={onClick}>编辑</RowAction>);
    await user.click(screen.getByRole('button', { name: '编辑' }));
    expect(onClick).toHaveBeenCalledTimes(1);
  });

  it('RowActions 容器承载多档混排', () => {
    render(
      <RowActions>
        <RowAction>详情</RowAction>
        <RowAction tone="edit">编辑</RowAction>
        <RowAction tone="danger">删除</RowAction>
      </RowActions>,
    );
    const container = screen.getByRole('button', { name: '详情' }).parentElement;
    expect(container?.className).toContain('fmp4-ops');
    expect(container?.children.length).toBe(3);
  });
});
