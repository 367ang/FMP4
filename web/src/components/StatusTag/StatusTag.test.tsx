import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import StatusTag from './StatusTag';

const MAPPING = {
  NEW: { label: '未生成', color: 'default' },
  GENERATED: { label: '已生成', color: 'success' },
  GENERATED_ERROR: { label: '生成失败', color: 'error' },
  REV_GENERATED: { label: '已红冲', color: 'warning' },
} as const;

describe('StatusTag', () => {
  it('按映射展示文案与颜色', () => {
    render(<StatusTag status="GENERATED" mapping={MAPPING} />);
    const tag = screen.getByText('已生成');
    expect(tag).toBeInTheDocument();
    expect(tag.className).toContain('ant-tag-success');
  });

  it('颜色不作为唯一状态表达：始终展示文字', () => {
    render(<StatusTag status="GENERATED_ERROR" mapping={MAPPING} />);
    expect(screen.getByText('生成失败')).toBeInTheDocument();
  });

  it('未命中映射回显 code', () => {
    render(<StatusTag status="UNKNOWN" mapping={MAPPING} />);
    expect(screen.getByText('UNKNOWN')).toBeInTheDocument();
  });
});
