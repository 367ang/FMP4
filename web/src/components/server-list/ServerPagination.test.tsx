import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import ServerPagination from './ServerPagination';

describe('ServerPagination（服务端分页条，§8.7）', () => {
  it('总数文本「共 N 条」携带 tabular-nums 皮肤类（§8.7 增补）', () => {
    render(<ServerPagination page={1} pageSize={20} total={1234} onChange={() => undefined} />);

    const total = screen.getByText('共 1234 条');
    // 等宽数字由 skin `.fmp4-table-total` 承担（font-variant-numeric: tabular-nums）
    expect(total).toHaveClass('fmp4-table-total');
  });

  it('翻页回调透传 page/pageSize', async () => {
    const onChange = vi.fn();
    render(<ServerPagination page={1} pageSize={20} total={40} onChange={onChange} />);

    fireEvent.click(screen.getByTitle('2'));
    expect(onChange).toHaveBeenCalledWith(2, 20);
  });
});
