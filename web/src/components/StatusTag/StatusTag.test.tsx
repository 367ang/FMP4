import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import StatusTag from './StatusTag';
import { STATUS_DICTIONARY } from './statusDictionary';

describe('StatusTag（全局状态字典 §7）', () => {
  it('按内置字典展示文案与语义色：已记账为 success，胶囊形', () => {
    render(<StatusTag status="GENERATED" />);
    const tag = screen.getByText('已记账');
    expect(tag).toBeInTheDocument();
    expect(tag.className).toContain('fmp4-badge');
    expect(tag.className).toContain('fmp4-badge--success');
  });

  it('红线：已红冲用中性灰，不用危险色（§7）', () => {
    render(<StatusTag status="REV_GENERATED" />);
    const tag = screen.getByText('已红冲');
    expect(tag.className).toContain('fmp4-badge--muted');
    expect(tag.className).not.toContain('fmp4-badge--danger');
    expect(tag.className).not.toContain('fmp4-badge--success');
  });

  it('已停用为中性灰（管理动作结果，非错误）', () => {
    render(<StatusTag status="DISABLED" />);
    const tag = screen.getByText('已停用');
    expect(tag.className).toContain('fmp4-badge--muted');
    expect(tag.className).not.toContain('fmp4-badge--danger');
  });

  it('生成失败用危险色', () => {
    render(<StatusTag status="GENERATED_ERROR" />);
    expect(screen.getByText('生成失败').className).toContain('fmp4-badge--danger');
  });

  it('颜色不作为唯一状态表达：始终展示文字', () => {
    render(<StatusTag status="RUNNING" />);
    expect(screen.getByText('进行中')).toBeInTheDocument();
  });

  it('未命中字典回显 code，并按中性灰展示', () => {
    render(<StatusTag status="UNKNOWN" />);
    const tag = screen.getByText('UNKNOWN');
    expect(tag.className).toContain('fmp4-badge--muted');
  });

  it('已回滚为中性灰（P5-07 补齐 ROLLED_BACK，§7 回滚用中性灰）', () => {
    render(<StatusTag status="ROLLED_BACK" />);
    const tag = screen.getByText('已回滚');
    expect(tag.className).toContain('fmp4-badge--muted');
    expect(tag.className).not.toContain('fmp4-badge--danger');
    expect(tag.className).not.toContain('fmp4-badge--success');
  });

  it('红线：字典内已红冲/已回滚语义一律非危险色', () => {
    // §7：红冲与回滚均为中性灰；REV_GENERATED 与 ROLLED_BACK 已定稿
    for (const code of ['REV_GENERATED', 'ROLLED_BACK'] as const) {
      const meta = STATUS_DICTIONARY[code];
      expect(meta?.tone ?? 'muted').not.toBe('danger');
      expect(meta?.tone ?? 'muted').not.toBe('success');
    }
  });

  it('科目状态走 subject 域词典：正常为成功色，已冻结为警示色；dot 只加圆点样式不改文案', () => {
    render(
      <>
        <StatusTag status="DRAFT" kind="subject" dot />
        <StatusTag status="FROZEN" kind="subject" dot />
      </>,
    );
    const normal = screen.getByText('正常');
    const frozen = screen.getByText('已冻结');
    expect(normal.className).toContain('fmp4-badge--success');
    expect(normal.className).toContain('fmp4-badge--dot');
    expect(frozen.className).toContain('fmp4-badge--warning');
  });
});
