import { render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import BatchStatusPoller, { type BatchStatusResult } from './BatchStatusPoller';

describe('BatchStatusPoller', () => {
  it('未提供 batchId 时不渲染', () => {
    const { container } = render(
      <BatchStatusPoller batchId={null} fetchStatus={async () => ({ status: 'success' })} />,
    );
    expect(container.firstChild).toBeNull();
  });

  it('到达终态（success）后停止轮询', async () => {
    const fetchStatus = vi
      .fn<(id: string, signal: AbortSignal) => Promise<BatchStatusResult>>()
      .mockResolvedValueOnce({ status: 'running' })
      .mockResolvedValueOnce({ status: 'running' })
      .mockResolvedValueOnce({ status: 'success', detail: '共 100 条' });

    render(<BatchStatusPoller batchId="B-1" fetchStatus={fetchStatus} intervalMs={10} />);

    await waitFor(() => {
      expect(screen.getByText(/批次已完成/)).toBeInTheDocument();
    });
    // 已停止：不会再继续调用
    const callsAtTerminal = fetchStatus.mock.calls.length;
    expect(callsAtTerminal).toBe(3);
    await new Promise((r) => setTimeout(r, 50));
    expect(fetchStatus.mock.calls.length).toBe(callsAtTerminal);
    expect(screen.getByText(/共 100 条/)).toBeInTheDocument();
  });

  it('到达终态（failure）后停止轮询并展示原因', async () => {
    const fetchStatus = vi
      .fn<(id: string, signal: AbortSignal) => Promise<BatchStatusResult>>()
      .mockResolvedValueOnce({ status: 'running' })
      .mockResolvedValueOnce({ status: 'failure', detail: '第 12 条借贷不平' });

    render(<BatchStatusPoller batchId="B-2" fetchStatus={fetchStatus} intervalMs={10} />);

    await waitFor(() => {
      expect(screen.getByText(/批次失败/)).toBeInTheDocument();
    });
    // detail 出现在 Alert description 与顶部文案两处，使用 getAllByText 避免重复
    expect(screen.getAllByText(/第 12 条借贷不平/).length).toBeGreaterThanOrEqual(1);
    const calls = fetchStatus.mock.calls.length;
    expect(calls).toBe(2);
    await new Promise((r) => setTimeout(r, 50));
    expect(fetchStatus.mock.calls.length).toBe(calls);
  });

  it('拉取异常时持续轮询直到终态（网络抖动可恢复）', async () => {
    const fetchStatus = vi
      .fn<(id: string, signal: AbortSignal) => Promise<BatchStatusResult>>()
      .mockRejectedValueOnce(new Error('网络抖动'))
      .mockResolvedValueOnce({ status: 'success' });

    render(<BatchStatusPoller batchId="B-3" fetchStatus={fetchStatus} intervalMs={10} />);

    await waitFor(() => {
      expect(screen.getByText(/批次已完成/)).toBeInTheDocument();
    });
    expect(fetchStatus.mock.calls.length).toBeGreaterThanOrEqual(2);
  });
});
