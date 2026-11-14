import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it, vi } from 'vitest';

import ConfirmDangerModal from './ConfirmDangerModal';

function Harness({ onConfirm }: { onConfirm: () => void | Promise<void> }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        红冲
      </button>
      <ConfirmDangerModal
        open={open}
        title="确认红冲该凭证？"
        description="将对凭证 V2026-0001 执行红冲"
        impact={<span>将冲减凭证 V2026-0001 的全部分录</span>}
        onCancel={() => setOpen(false)}
        onConfirm={onConfirm}
      />
    </>
  );
}

describe('ConfirmDangerModal', () => {
  it('点击动作按钮先打开弹窗展示影响范围，未点击确认前不触发 onConfirm', async () => {
    const user = userEvent.setup();
    const onConfirm = vi.fn();
    render(<Harness onConfirm={onConfirm} />);

    await user.click(screen.getByRole('button', { name: '红冲' }));
    // 弹窗打开
    expect(await screen.findByText('确认红冲该凭证？')).toBeInTheDocument();
    expect(screen.getByText('将冲减凭证 V2026-0001 的全部分录')).toBeInTheDocument();
    // 未点击确认
    expect(onConfirm).not.toHaveBeenCalled();

    // 取消也不触发
    await user.click(screen.getByRole('button', { name: '取 消' }));
    expect(onConfirm).not.toHaveBeenCalled();
  });

  it('点击确认后才触发 onConfirm，且提交期间按钮禁用防重复点击', async () => {
    const user = userEvent.setup();
    let resolveFn: (() => void) | undefined;
    const onConfirm = vi.fn(
      () =>
        new Promise<void>((resolve) => {
          resolveFn = resolve;
        }),
    );
    render(<Harness onConfirm={onConfirm} />);

    await user.click(screen.getByRole('button', { name: '红冲' }));
    const confirmBtn = await screen.findByRole('button', { name: '确认执行' });
    await user.click(confirmBtn);

    // onConfirm 已调用
    expect(onConfirm).toHaveBeenCalledTimes(1);
    // 提交中按钮 loading/禁用
    await waitFor(() => {
      expect(confirmBtn).toBeDisabled();
    });
    // 再次点击无效（仍只调用一次）
    await user.click(confirmBtn).catch(() => undefined);
    expect(onConfirm).toHaveBeenCalledTimes(1);

    // 结束提交
    resolveFn?.();
    await waitFor(() => {
      expect(confirmBtn).not.toBeDisabled();
    });
  });
});
