import { describe, expect, it } from 'vitest';

import {
  buildSearchParams,
  currentMonth,
  currentMonthRange,
  isValidDateString,
  isValidMonthString,
  parsePagination,
  parseQueryParams,
  validateDateRange,
  validateMonthRange,
} from './queryParams';

describe('currentMonthRange', () => {
  it('返回当月 1 号至月末', () => {
    expect(currentMonthRange(new Date('2026-11-14T10:00:00'))).toEqual(['2026-11-01', '2026-11-30']);
    expect(currentMonthRange(new Date('2026-02-10T10:00:00'))).toEqual(['2026-02-01', '2026-02-28']);
    // 闰年 2 月
    expect(currentMonthRange(new Date('2024-02-10T10:00:00'))).toEqual(['2024-02-01', '2024-02-29']);
  });
});

describe('isValidDateString', () => {
  it('接受真实日期', () => {
    expect(isValidDateString('2026-11-14')).toBe(true);
    expect(isValidDateString('2024-02-29')).toBe(true);
  });
  it('拒绝非法日期', () => {
    expect(isValidDateString('2026-13-01')).toBe(false);
    expect(isValidDateString('2026-02-30')).toBe(false);
    expect(isValidDateString('2026/11/14')).toBe(false);
    expect(isValidDateString('')).toBe(false);
  });
});

describe('validateDateRange', () => {
  it('31 天内合法', () => {
    expect(validateDateRange('2026-11-01', '2026-11-30')).toBeNull();
    expect(validateDateRange('2026-11-01', '2026-12-01')).toBeNull(); // 含首尾 31 天
  });
  it('跨度超过 31 天返回提示', () => {
    const err = validateDateRange('2026-10-01', '2026-11-30');
    expect(err).toContain('31');
    expect(err).toContain('61');
  });
  it('起止颠倒返回提示', () => {
    expect(validateDateRange('2026-11-30', '2026-11-01')).toBe('开始日期不能晚于结束日期');
  });
  it('缺任意一端返回提示', () => {
    expect(validateDateRange(null, '2026-11-30')).toBe('请选择完整的起止日期');
    expect(validateDateRange('2026-11-01', null)).toBe('请选择完整的起止日期');
  });
  it('非法日期格式返回提示', () => {
    expect(validateDateRange('2026-13-01', '2026-11-30')).toBe('日期格式须为 yyyy-MM-dd');
  });
});

describe('parsePagination', () => {
  it('默认 page=1 pageSize=20', () => {
    expect(parsePagination(new URLSearchParams())).toEqual({ page: 1, pageSize: 20 });
  });
  it('非法值回退默认', () => {
    expect(parsePagination(new URLSearchParams('page=0&pageSize=-5'))).toEqual({
      page: 1,
      pageSize: 20,
    });
    expect(parsePagination(new URLSearchParams('page=abc'))).toEqual({ page: 1, pageSize: 20 });
  });
  it('读取合法值', () => {
    expect(parsePagination(new URLSearchParams('page=3&pageSize=50'))).toEqual({
      page: 3,
      pageSize: 50,
    });
  });
});

describe('parseQueryParams', () => {
  it('URL 无日期时回退当月', () => {
    const r = parseQueryParams(new URLSearchParams(), [], new Date('2026-11-14'));
    expect(r.dateFrom).toBe('2026-11-01');
    expect(r.dateTo).toBe('2026-11-30');
  });
  it('URL 日期非法时回退当月', () => {
    const r = parseQueryParams(
      new URLSearchParams('dateFrom=2026-01-01&dateTo=2026-12-31'),
      [],
      new Date('2026-11-14'),
    );
    expect(r.dateFrom).toBe('2026-11-01');
    expect(r.dateTo).toBe('2026-11-30');
  });
  it('透传额外业务字段，空字符串视为 null', () => {
    const r = parseQueryParams(
      new URLSearchParams('dateFrom=2026-11-01&dateTo=2026-11-30&bizNo=B1&status=&page=2'),
      ['bizNo', 'status'],
      new Date('2026-11-14'),
    );
    expect(r.extras).toEqual({ bizNo: 'B1', status: null });
    // 分页字段不会泄漏到 extras
    expect(r.extras).not.toHaveProperty('page');
  });
});

describe('buildSearchParams', () => {
  it('page=1 省略 page 参数；空值剔除', () => {
    const sp = buildSearchParams({ page: 1, pageSize: 20 }, '2026-11-01', '2026-11-30', {
      bizNo: null,
      status: 'OK',
    });
    expect(sp.get('page')).toBeNull();
    expect(sp.get('pageSize')).toBeNull();
    expect(sp.get('dateFrom')).toBe('2026-11-01');
    expect(sp.get('bizNo')).toBeNull();
    expect(sp.get('status')).toBe('OK');
  });
  it('page>1 写入 page 参数', () => {
    const sp = buildSearchParams({ page: 3, pageSize: 50 }, '2026-11-01', '2026-11-30', {});
    expect(sp.get('page')).toBe('3');
    expect(sp.get('pageSize')).toBe('50');
  });
});

describe('currentMonth 与 isValidMonthString（N5 报表月范围）', () => {
  it('currentMonth 返回当月 yyyy-MM', () => {
    expect(currentMonth(new Date('2026-11-14T10:00:00'))).toBe('2026-11');
  });
  it('isValidMonthString 校验 yyyy-MM', () => {
    expect(isValidMonthString('2026-11')).toBe(true);
    expect(isValidMonthString('2026-13')).toBe(false);
    expect(isValidMonthString('2026-1')).toBe(false);
  });
});

describe('validateMonthRange（报表月范围最多 12 个连续月）', () => {
  it('12 个连续月合法，13 个月返回提示', () => {
    expect(validateMonthRange('2026-01', '2026-12')).toBeNull();
    expect(validateMonthRange('2026-02', '2027-01')).toBeNull(); // 跨年 12 个月
    const err = validateMonthRange('2026-01', '2027-01');
    expect(err).toContain('12');
    expect(err).toContain('13');
  });
  it('起止颠倒返回提示', () => {
    expect(validateMonthRange('2026-06', '2026-01')).toBe('开始月份不能晚于结束月份');
  });
  it('缺端或非法格式返回提示', () => {
    expect(validateMonthRange(null, '2026-01')).toBe('请选择完整的起止月份');
    expect(validateMonthRange('2026-1', '2026-06')).toBe('月份格式须为 yyyy-MM');
  });
});
