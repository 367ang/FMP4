import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import AmountText from './AmountText';

describe('AmountText 组件', () => {
  it('右对齐渲染十进制字符串，保留两位小数', () => {
    render(<AmountText value="1234.5" />);
    const el = screen.getByTestId('amount-text');
    expect(el).toHaveTextContent('1,234.50');
    expect(el).toHaveStyle({ textAlign: 'right' });
  });

  it('null 渲染占位符', () => {
    render(<AmountText value={null} />);
    expect(screen.getByTestId('amount-text')).toHaveTextContent('-');
  });

  it('带货币符号渲染', () => {
    render(<AmountText value="100" currencySymbol="¥" />);
    expect(screen.getByTestId('amount-text')).toHaveTextContent('¥100.00');
  });

  it('负数金额用 --danger 红（设计规范 §7/§8）', () => {
    render(<AmountText value="-36000" />);
    const el = screen.getByTestId('amount-text');
    expect(el).toHaveTextContent('-36,000.00');
    expect(el).toHaveStyle({ color: 'var(--danger)' });
  });

  it('正数金额不着红色', () => {
    render(<AmountText value="36000" />);
    expect(screen.getByTestId('amount-text')).not.toHaveStyle({ color: 'var(--danger)' });
  });
});
