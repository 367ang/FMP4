/**
 * 查询条件与 URL search params 的双向同步工具。
 * 约定见 AGENTS.md「服务端筛选条件进 URL search params」与概要设计 §4.2/§10.1。
 */

/** 会计日期格式 yyyy-MM-dd，见 §10.1 */
export const DATE_FORMAT = 'YYYY-MM-DD';

/** 列表默认当月、日期跨度最多 31 天，见 §4.2 */
export const MAX_DATE_RANGE_DAYS = 31;

/** 报表月维度最多 12 个连续月，见 §4.2 */
export const MAX_MONTH_RANGE_MONTHS = 12;

/** 报表月范围格式与参数名（yyyy-MM，N5） */
export const MONTH_FORMAT = 'YYYY-MM';
export const MONTH_FROM_PARAM = 'monthFrom';
export const MONTH_TO_PARAM = 'monthTo';

export const PAGE_PARAM = 'page';
export const PAGE_SIZE_PARAM = 'pageSize';
export const DATE_FROM_PARAM = 'dateFrom';
export const DATE_TO_PARAM = 'dateTo';

/** 列表排序参数（ADR-0010）：sortField 逐端点 enum 白名单，sortOrder = asc | desc */
export const SORT_FIELD_PARAM = 'sortField';
export const SORT_ORDER_PARAM = 'sortOrder';

/** 排序方向（ADR-0010）：三态交互为 升 → 降 → 取消 */
export type SortOrder = 'asc' | 'desc';

/** 排序参数（ADR-0010）：sortField 与 sortOrder 同现；null/缺省 = 默认序 */
export interface SortParams {
  sortField: string;
  sortOrder: SortOrder;
}

/** 查询条件值：字符串或 null（null 表示未设置） */
export type QueryParams = Record<string, string | null>;

/** 分页条件 */
export interface PaginationParams {
  page: number;
  pageSize: number;
}

export const DEFAULT_PAGE = 1;
export const DEFAULT_PAGE_SIZE = 20;

/**
 * 从 URLSearchParams 解析排序参数（ADR-0010）：
 * - sortField 缺省 → 无排序（默认序）；
 * - sortOrder 缺省 → 契约默认升序（允许只传 sortField）；
 * - sortOrder 非法 → 整体回退无排序（防止把非法值带到后端触发 400）。
 */
export function parseSortParams(search: URLSearchParams): { sortField: string | null; sortOrder: SortOrder | null } {
  const sortField = search.get(SORT_FIELD_PARAM);
  if (!sortField) return { sortField: null, sortOrder: null };
  const sortOrder = search.get(SORT_ORDER_PARAM);
  if (sortOrder === null) return { sortField, sortOrder: 'asc' };
  if (sortOrder !== 'asc' && sortOrder !== 'desc') return { sortField: null, sortOrder: null };
  return { sortField, sortOrder };
}

/** 计算当月 1 号至月末（yyyy-MM-dd 字符串元组） */
export function currentMonthRange(today: Date = new Date()): [string, string] {
  const y = today.getFullYear();
  const m = today.getMonth();
  const pad = (n: number) => String(n).padStart(2, '0');
  const first = `${y}-${pad(m + 1)}-01`;
  const last = new Date(y, m + 1, 0);
  return [first, `${last.getFullYear()}-${pad(last.getMonth() + 1)}-${pad(last.getDate())}`];
}

/** 校验 yyyy-MM-dd 字符串是否为真实存在的日历日期 */
export function isValidDateString(s: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(s)) return false;
  const d = new Date(`${s}T00:00:00`);
  return !Number.isNaN(d.getTime()) && formatDate(d) === s;
}

/** 校验 yyyy-MM 是否为格式合法的月份 */
export function isValidMonthString(s: string): boolean {
  if (!/^\d{4}-\d{2}$/.test(s)) return false;
  const [, m] = s.split('-').map(Number);
  return m >= 1 && m <= 12;
}

/** 当前月（yyyy-MM），报表月范围默认期间的基础（单月 = 当月，即整月口径） */
export function currentMonth(today: Date = new Date()): string {
  const y = today.getFullYear();
  const m = today.getMonth();
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${y}-${pad(m + 1)}`;
}

/** 将 Date 格式化为 yyyy-MM-dd（本地时区） */
export function formatDate(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/**
 * 校验日期区间跨度（含首尾，单位：天）。
 * 返回值：
 * - null：合法
 * - 否则为错误提示文案
 */
export function validateDateRange(
  from: string | null | undefined,
  to: string | null | undefined,
  maxDays: number = MAX_DATE_RANGE_DAYS,
): string | null {
  if (!from || !to) return '请选择完整的起止日期';
  if (!isValidDateString(from) || !isValidDateString(to)) return '日期格式须为 yyyy-MM-dd';
  if (from > to) return '开始日期不能晚于结束日期';
  const fromMs = Date.parse(`${from}T00:00:00Z`);
  const toMs = Date.parse(`${to}T00:00:00Z`);
  const days = Math.floor((toMs - fromMs) / 86_400_000) + 1;
  if (days > maxDays) {
    return `日期跨度最多 ${maxDays} 天（当前 ${days} 天），请缩小查询范围`;
  }
  return null;
}

/**
 * 校验月区间跨度（[monthFrom, monthTo]，yyyy-MM，含两端，单位：月）。
 * 返回值口径同 {@link validateDateRange}：null 合法，否则错误提示文案。
 */
export function validateMonthRange(
  from: string | null | undefined,
  to: string | null | undefined,
  maxMonths: number = MAX_MONTH_RANGE_MONTHS,
): string | null {
  if (!from || !to) return '请选择完整的起止月份';
  if (!isValidMonthString(from) || !isValidMonthString(to)) return '月份格式须为 yyyy-MM';
  if (from > to) return '开始月份不能晚于结束月份';
  const [fy, fm] = from.split('-').map(Number);
  const [ty, tm] = to.split('-').map(Number);
  const months = (ty - fy) * 12 + (tm - fm) + 1;
  if (months > maxMonths) {
    return `月份跨度最多 ${maxMonths} 个月（当前 ${months} 个月），请缩小查询范围`;
  }
  return null;
}

/** 从 URLSearchParams 解析分页参数，缺省回退默认值并夹紧下限 */
export function parsePagination(search: URLSearchParams): PaginationParams {
  const pageRaw = Number.parseInt(search.get(PAGE_PARAM) ?? '', 10);
  const sizeRaw = Number.parseInt(search.get(PAGE_SIZE_PARAM) ?? '', 10);
  return {
    page: Number.isFinite(pageRaw) && pageRaw > 0 ? pageRaw : DEFAULT_PAGE,
    pageSize: Number.isFinite(sizeRaw) && sizeRaw > 0 ? sizeRaw : DEFAULT_PAGE_SIZE,
  };
}

/**
 * 从 URLSearchParams 解析查询条件。
 * - 未提供 dateFrom/dateTo 时回退到当月；
 * - 提供的日期非法或跨度超限时回退到当月（防止 URL 被手工篡改成非法状态）；
 * - 其余字段原样透传（空字符串视为未设置）。
 */
export function parseQueryParams(
  search: URLSearchParams,
  extraKeys: readonly string[],
  today: Date = new Date(),
): { dateFrom: string; dateTo: string; extras: QueryParams } {
  const [defaultFrom, defaultTo] = currentMonthRange(today);
  let dateFrom = search.get(DATE_FROM_PARAM) ?? defaultFrom;
  let dateTo = search.get(DATE_TO_PARAM) ?? defaultTo;
  if (validateDateRange(dateFrom, dateTo) !== null) {
    dateFrom = defaultFrom;
    dateTo = defaultTo;
  }
  return { dateFrom, dateTo, extras: parseExtras(search, extraKeys) };
}

/** 从 URLSearchParams 透传业务字段（日期/分页/月份参数除外），空字符串视为未设置 */
function parseExtras(search: URLSearchParams, extraKeys: readonly string[]): QueryParams {
  const extras: QueryParams = {};
  for (const key of extraKeys) {
    if (
      key === PAGE_PARAM ||
      key === PAGE_SIZE_PARAM ||
      key === DATE_FROM_PARAM ||
      key === DATE_TO_PARAM ||
      key === MONTH_FROM_PARAM ||
      key === MONTH_TO_PARAM ||
      key === SORT_FIELD_PARAM ||
      key === SORT_ORDER_PARAM
    ) {
      continue;
    }
    const v = search.get(key);
    extras[key] = v === null || v === '' ? null : v;
  }
  return extras;
}

/**
 * 从 URLSearchParams 解析月范围（报表页月模式，N5）。
 * - 未提供 monthFrom/monthTo 时回退到当月（单月 = 整月口径）；
 * - 提供的月份非法或跨度超 12 个月时回退到当月（防止 URL 被手工篡改成非法状态）；
 * - 其余字段原样透传（空字符串视为未设置）。
 */
export function parseMonthQueryParams(
  search: URLSearchParams,
  extraKeys: readonly string[],
  today: Date = new Date(),
): { monthFrom: string; monthTo: string; extras: QueryParams } {
  const defaultMonth = currentMonth(today);
  let monthFrom = search.get(MONTH_FROM_PARAM) ?? defaultMonth;
  let monthTo = search.get(MONTH_TO_PARAM) ?? defaultMonth;
  if (validateMonthRange(monthFrom, monthTo) !== null) {
    monthFrom = defaultMonth;
    monthTo = defaultMonth;
  }
  return { monthFrom, monthTo, extras: parseExtras(search, extraKeys) };
}

/**
 * 将查询条件写入 URLSearchParams（生成新对象，不修改入参）。
 * - page === 1 时省略 page 参数，保持 URL 简洁；
 * - 其他参数值为 null/空字符串时移除；
 * - mode='month' 时 from/to 为 yyyy-MM，写入 monthFrom/monthTo（报表页月模式）。
 * - sort 非空时写入 sortField/sortOrder（ADR-0010）；不传 = 无排序参数。
 */
export function buildSearchParams(
  pagination: PaginationParams,
  from: string,
  to: string,
  extras: QueryParams,
  mode: 'day' | 'month' = 'day',
  sort?: SortParams | null,
): URLSearchParams {
  const sp = new URLSearchParams();
  if (pagination.page > DEFAULT_PAGE) sp.set(PAGE_PARAM, String(pagination.page));
  if (pagination.pageSize !== DEFAULT_PAGE_SIZE) sp.set(PAGE_SIZE_PARAM, String(pagination.pageSize));
  if (mode === 'month') {
    sp.set(MONTH_FROM_PARAM, from);
    sp.set(MONTH_TO_PARAM, to);
  } else {
    sp.set(DATE_FROM_PARAM, from);
    sp.set(DATE_TO_PARAM, to);
  }
  if (sort) {
    sp.set(SORT_FIELD_PARAM, sort.sortField);
    sp.set(SORT_ORDER_PARAM, sort.sortOrder);
  }
  for (const [k, v] of Object.entries(extras)) {
    if (v === null || v === '') sp.delete(k);
    else sp.set(k, v);
  }
  return sp;
}
