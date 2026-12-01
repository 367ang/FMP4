import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import StatusTag from './StatusTag';
import { STATUS_DICTIONARY } from './statusDictionary';

describe('StatusTag（全局状态字典 §7）', () => {
  it('按内置字典展示文案与语义色：已记账为 success，胶囊形', () => {
    render(<StatusTag status="GENERATED" />);
    const tag = screen.getByText('已记账');
    expect(tag).toBeInTheDocument();
    expect(tag.className).toContain('ant-tag-success');
    expect(tag).toHaveStyle({ borderRadius: '999px' });
  });

  it('红线：已红冲用中性灰，不用危险色（§7）', () => {
    render(<StatusTag status="REV_GENERATED" />);
    const tag = screen.getByText('已红冲');
    expect(tag.className).not.toContain('ant-tag-error');
    expect(tag.className).not.toContain('ant-tag-success');
  });

  it('已停用为中性灰（管理动作结果，非错误）', () => {
    render(<StatusTag status="DISABLED" />);
    const tag = screen.getByText('已停用');
    expect(tag.className).not.toContain('ant-tag-error');
  });

  it('生成失败用危险色', () => {
    render(<StatusTag status="GENERATED_ERROR" />);
    expect(screen.getByText('生成失败').className).toContain('ant-tag-error');
  });

  it('颜色不作为唯一状态表达：始终展示文字', () => {
    render(<StatusTag status="RUNNING" />);
    expect(screen.getByText('进行中')).toBeInTheDocument();
  });

  it('未命中字典回显 code', () => {
    render(<StatusTag status="UNKNOWN" />);
    expect(screen.getByText('UNKNOWN')).toBeInTheDocument();
  });

  it('已回滚为中性灰（P5-07 补齐 ROLLED_BACK，§7 回滚用中性灰）', () => {
    render(<StatusTag status="ROLLED_BACK" />);
    const tag = screen.getByText('已回滚');
    expect(tag).toBeInTheDocument();
    expect(tag.className).not.toContain('ant-tag-error');
    expect(tag.className).not.toContain('ant-tag-success');
  });

  it('红线：字典内已红冲/已回滚语义一律非危险色', () => {
    // §7：红冲与回滚均为中性灰；REV_GENERATED 与 ROLLED_BACK 已定稿
    for (const code of ['REV_GENERATED', 'ROLLED_BACK'] as const) {
      const meta = STATUS_DICTIONARY[code];
      expect(meta?.color ?? 'default').not.toBe('error');
      expect(meta?.color ?? 'default').not.toBe('success');
    }
  });
});
