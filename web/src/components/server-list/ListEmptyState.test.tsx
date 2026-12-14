import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import ListEmptyState from './ListEmptyState';

describe('ListEmptyState（空态两态，§8.6）', () => {
  it('no-data：文案「暂无数据」+ 彩蛋占位小字；未传引导动作时不渲染按钮', () => {
    render(<ListEmptyState type="no-data" />);
    expect(screen.getByText('暂无数据')).toBeInTheDocument();
    // 彩蛋占位（§10）：一句固定浅灰小字，仅 no-data 态
    expect(screen.getByText('从第一条配置开始')).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('no-data：传引导动作文案时渲染主按钮并回调', async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    render(<ListEmptyState type="no-data" actionLabel="去新建" onAction={onAction} />);
    await user.click(screen.getByRole('button', { name: '去新建' }));
    expect(onAction).toHaveBeenCalledTimes(1);
  });

  it('no-result：文案「未找到符合条件的数据」+「清空筛选条件」触发 onReset', async () => {
    const user = userEvent.setup();
    const onReset = vi.fn();
    render(<ListEmptyState type="no-result" onReset={onReset} />);
    expect(screen.getByText('未找到符合条件的数据')).toBeInTheDocument();
    // no-result 态保持聚焦清空筛选动作，不加彩蛋占位（§10）
    expect(screen.queryByText('从第一条配置开始')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '清空筛选条件' }));
    expect(onReset).toHaveBeenCalledTimes(1);
  });
});
