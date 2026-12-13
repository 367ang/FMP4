import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import TableColumnSettings from './TableColumnSettings';
import type { ColumnSettingsColumn } from './TableColumnSettings';

const OPTIONS: ColumnSettingsColumn[] = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'status', title: '状态' },
];

describe('TableColumnSettings（列设置，§8.4）', () => {
  it('齿轮按钮打开面板；列渲染为 Checkbox，alwaysVisible 列禁用且始终勾选', async () => {
    const user = userEvent.setup();
    render(
      <TableColumnSettings
        options={OPTIONS}
        hiddenKeys={new Set(['status'])}
        onToggle={() => {}}
        onResetToDefault={() => {}}
      />,
    );

    await user.click(screen.getByRole('button', { name: '列设置' }));
    const code = screen.getByRole('checkbox', { name: '编码' }) as HTMLInputElement;
    // 主标识列/操作列不可隐藏（§8.4）：禁用且勾选
    expect(code).toBeDisabled();
    expect(code).toBeChecked();
    // 可见列勾选；已隐藏列（hiddenKeys 含 status）表现为未勾选
    expect(screen.getByRole('checkbox', { name: '名称' })).toBeChecked();
    const status = screen.getByRole('checkbox', { name: '状态' }) as HTMLInputElement;
    expect(status).not.toBeChecked();
    expect(status).not.toBeDisabled();
  });

  it('取消/勾选列回调 onToggle（携带列 key）', async () => {
    const user = userEvent.setup();
    const onToggle = vi.fn();
    render(<TableColumnSettings options={OPTIONS} hiddenKeys={new Set()} onToggle={onToggle} onResetToDefault={() => {}} />);

    await user.click(screen.getByRole('button', { name: '列设置' }));
    await user.click(screen.getByRole('checkbox', { name: '名称' }));
    expect(onToggle).toHaveBeenCalledWith('name');
  });

  it('「恢复默认」回调 onResetToDefault', async () => {
    const user = userEvent.setup();
    const onResetToDefault = vi.fn();
    render(
      <TableColumnSettings options={OPTIONS} hiddenKeys={new Set(['name'])} onToggle={() => {}} onResetToDefault={onResetToDefault} />,
    );

    await user.click(screen.getByRole('button', { name: '列设置' }));
    await user.click(screen.getByRole('button', { name: '恢复默认' }));
    expect(onResetToDefault).toHaveBeenCalledTimes(1);
  });
});
