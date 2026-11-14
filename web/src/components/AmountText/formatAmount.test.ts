import { describe, expect, it } from 'vitest';

import { formatAmount, isValidAmountString } from './formatAmount';

describe('isValidAmountString', () => {
  it.each([
    ['0', true],
    ['0.00', true],
    ['1000', true],
    ['1000.00', true],
    ['-0.5', true],
    ['-1234567890123456789012345.67', true],
    [' 1000.00 ', true],
    ['', false],
    ['abc', false],
    ['1.2.3', false],
    ['NaN', false],
    ['Infinity', false],
    ['--1', false],
    ['1,000.00', false], // 输入不允许已带千分位
  ])('%s => %s', (input, expected) => {
    expect(isValidAmountString(input)).toBe(expected);
  });
});

describe('formatAmount', () => {
  it('常规金额：补两位小数 + 千分位', () => {
    expect(formatAmount('1000')).toBe('1,000.00');
    expect(formatAmount('1000.5')).toBe('1,000.50');
    expect(formatAmount('1000.00')).toBe('1,000.00');
    expect(formatAmount('1234567.89')).toBe('1,234,567.89');
  });

  it('负数金额', () => {
    expect(formatAmount('-0.5')).toBe('-0.50');
    expect(formatAmount('-1234567.891')).toBe('-1,234,567.89'); // 截断不舍入
  });

  it('零与极小金额', () => {
    expect(formatAmount('0')).toBe('0.00');
    expect(formatAmount('0.0')).toBe('0.00');
    expect(formatAmount('0.001')).toBe('0.00'); // 截断
    expect(formatAmount('-0.001')).toBe('-0.00'); // 截断，保留负号以反映原始符号
  });

  it('大数（十进制字符串，不走 number）', () => {
    // 远超 Number.MAX_SAFE_INTEGER 的金额仍按字符串处理
    expect(formatAmount('99999999999999999999999999.99')).toBe('99,999,999,999,999,999,999,999,999.99');
    expect(formatAmount('-99999999999999999999999999.99')).toBe(
      '-99,999,999,999,999,999,999,999,999.99',
    );
  });

  it('前导零与空白', () => {
    expect(formatAmount(' 0100.5 ')).toBe('100.50');
    expect(formatAmount('000')).toBe('0.00');
  });

  it('非法输入与空值返回占位符', () => {
    expect(formatAmount(null)).toBe('-');
    expect(formatAmount(undefined)).toBe('-');
    expect(formatAmount('')).toBe('-');
    expect(formatAmount('abc')).toBe('-');
    expect(formatAmount('1,000.00')).toBe('-');
    expect(formatAmount('NaN')).toBe('-');
  });

  it('支持货币符号与自定义占位符', () => {
    expect(formatAmount('1000.5', { currencySymbol: '¥' })).toBe('¥1,000.50');
    expect(formatAmount(null, { placeholder: '—' })).toBe('—');
  });
});
