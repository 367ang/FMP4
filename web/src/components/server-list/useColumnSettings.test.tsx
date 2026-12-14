import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { ColumnSettingsColumn } from './TableColumnSettings';
import { useColumnSettings } from './useColumnSettings';

const COLUMNS: ColumnSettingsColumn[] = [
  { key: 'code', title: '编码', alwaysVisible: true },
  { key: 'name', title: '名称' },
  { key: 'status', title: '状态' },
];

/** Demo：以按钮驱动 hook 各动作，hidden 集合以排序文本输出便于断言 */
function Demo({ pageKey }: { pageKey: string }) {
  const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings(pageKey, COLUMNS);
  return (
    <div>
      <output data-testid="hidden">{[...hiddenKeys].sort().join(',')}</output>
      <button type="button" onClick={() => toggleColumn('name')}>
        切换 name
      </button>
      <button type="button" onClick={() => toggleColumn('code')}>
        切换 code（alwaysVisible）
      </button>
      <button type="button" onClick={resetToDefault}>
        恢复默认
      </button>
    </div>
  );
}

describe('useColumnSettings（列设置偏好持久化，§8.4）', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('初始无存储：全显', () => {
    render(<Demo pageKey="demo" />);
    expect(screen.getByTestId('hidden').textContent).toBe('');
  });

  it('合法子集从 localStorage 恢复（键 fmp4-cols.<pageKey>）', () => {
    window.localStorage.setItem('fmp4-cols.demo', JSON.stringify(['status', 'name']));
    render(<Demo pageKey="demo" />);
    expect(screen.getByTestId('hidden').textContent).toBe('name,status');
  });

  it('存储超集（含列集合之外的 key）回退全显', () => {
    window.localStorage.setItem('fmp4-cols.demo', JSON.stringify(['status', 'removed-col']));
    render(<Demo pageKey="demo" />);
    expect(screen.getByTestId('hidden').textContent).toBe('');
  });

  it('脏数据回退全显：非 JSON / 非数组 / 元素非字符串', () => {
    window.localStorage.setItem('fmp4-cols.dirty1', 'not-json');
    window.localStorage.setItem('fmp4-cols.dirty2', '{"name":1}');
    window.localStorage.setItem('fmp4-cols.dirty3', '[1,2]');
    render(<Demo pageKey="dirty1" />);
    render(<Demo pageKey="dirty2" />);
    render(<Demo pageKey="dirty3" />);
    const hidden = screen.getAllByTestId('hidden');
    expect(hidden[0].textContent).toBe('');
    expect(hidden[1].textContent).toBe('');
    expect(hidden[2].textContent).toBe('');
  });

  it('localStorage 读取异常时安全回退全显', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new Error('unavailable');
    });
    try {
      render(<Demo pageKey="fallback" />);
      expect(screen.getByTestId('hidden').textContent).toBe('');
    } finally {
      vi.restoreAllMocks();
    }
  });

  it('持久化数据含 alwaysVisible 列时过滤非法部分、保留有效偏好', () => {
    window.localStorage.setItem('fmp4-cols.demo', JSON.stringify(['code', 'name']));
    render(<Demo pageKey="demo" />);
    expect(screen.getByTestId('hidden').textContent).toBe('name');
  });

  it('切换列写入 localStorage；再切换取消并同步', async () => {
    const user = userEvent.setup();
    render(<Demo pageKey="demo" />);
    await user.click(screen.getByRole('button', { name: '切换 name' }));
    expect(screen.getByTestId('hidden').textContent).toBe('name');
    expect(window.localStorage.getItem('fmp4-cols.demo')).toBe(JSON.stringify(['name']));

    await user.click(screen.getByRole('button', { name: '切换 name' }));
    expect(screen.getByTestId('hidden').textContent).toBe('');
    expect(window.localStorage.getItem('fmp4-cols.demo')).toBe('[]');
  });

  it('alwaysVisible 列切换不生效、不写入存储（主标识列/操作列不可隐藏）', async () => {
    const user = userEvent.setup();
    render(<Demo pageKey="demo" />);
    await user.click(screen.getByRole('button', { name: '切换 code（alwaysVisible）' }));
    expect(screen.getByTestId('hidden').textContent).toBe('');
    expect(window.localStorage.getItem('fmp4-cols.demo')).toBeNull();
  });

  it('恢复默认：清空隐藏集并移除持久化键', async () => {
    const user = userEvent.setup();
    window.localStorage.setItem('fmp4-cols.demo', JSON.stringify(['status']));
    render(<Demo pageKey="demo" />);
    expect(screen.getByTestId('hidden').textContent).toBe('status');

    await user.click(screen.getByRole('button', { name: '恢复默认' }));
    expect(screen.getByTestId('hidden').textContent).toBe('');
    expect(window.localStorage.getItem('fmp4-cols.demo')).toBeNull();
  });
});
