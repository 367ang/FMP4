import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';

import ErrorAlert from './ErrorAlert';

describe('ErrorAlert', () => {
  it('渲染 code/message/traceId', () => {
    render(
      <ErrorAlert
        code="ACCT_RULE_NOT_FOUND"
        message="未找到适用的会计规则"
        traceId="trace-abc-123"
      />,
    );
    expect(screen.getByText('ACCT_RULE_NOT_FOUND')).toBeInTheDocument();
    expect(screen.getByText(/未找到适用的会计规则/)).toBeInTheDocument();
    expect(screen.getByText('trace-abc-123')).toBeInTheDocument();
    expect(screen.getByText(/traceId：/)).toBeInTheDocument();
  });

  it('记录级错误展示完整 remark 与规则路径', () => {
    render(
      <ErrorAlert
        message="凭证生成失败"
        remark="借贷不平：借方 100.00，贷方 90.00"
        rulePath="filterGroup#F1 -> class#C2 -> rule#R9"
      />,
    );
    expect(screen.getByText(/借贷不平：借方 100.00，贷方 90.00/)).toBeInTheDocument();
    expect(screen.getByText(/filterGroup#F1 -> class#C2 -> rule#R9/)).toBeInTheDocument();
    expect(screen.getByText(/规则路径：/)).toBeInTheDocument();
  });

  it('details 以 JSON 形式原样展示', () => {
    render(
      <ErrorAlert
        message="参数错误"
        details={{ field: 'amount', expected: 'NUMERIC(28,2)', actual: 'abc' }}
      />,
    );
    expect(screen.getByText(/"field": "amount"/)).toBeInTheDocument();
    expect(screen.getByText(/"expected": "NUMERIC\(28,2\)"/)).toBeInTheDocument();
  });

  it('传入 errorMessages 时按条展示错误明细', () => {
    render(<ErrorAlert message="保存失败" errorMessages={['amount：必输', 'payer：长度超限']} />);
    expect(screen.getByText('amount：必输')).toBeInTheDocument();
    expect(screen.getByText('payer：长度超限')).toBeInTheDocument();
  });

  it('传入 onClose 时渲染关闭按钮且点击触发回调', () => {
    const onClose = vi.fn();
    const { container } = render(<ErrorAlert message="保存失败" onClose={onClose} />);
    const closeButton = container.querySelector('.ant-alert-close-icon');
    expect(closeButton).not.toBeNull();
    fireEvent.click(closeButton as Element);
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});
