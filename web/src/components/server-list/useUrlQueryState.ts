import { useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';

import type { PaginationParams, QueryParams } from './queryParams';
import {
  buildSearchParams,
  parseMonthQueryParams,
  parsePagination,
  parseQueryParams,
  parseSortParams,
  validateMonthRange,
} from './queryParams';
import type { SortOrder, SortParams } from './queryParams';

/**
 * 列表页 URL 查询状态 Hook：
 * - 从 URL 读取 dateFrom/dateTo（日模式，默认）或 monthFrom/monthTo（月模式，
 *   报表页月维度）与 page/pageSize、业务字段；
 * - 提供 setConditions（查询）与 reset（重置）动作。
 *
 * 仅在 react-router 上下文中使用。
 */

/** 查询模式：day = 列表日维度（≤31 天，默认整月）；month = 报表月维度（≤12 个连续月，默认当月） */
export type UrlQueryMode = 'day' | 'month';

export interface UrlQueryStateBase {
  page: number;
  pageSize: number;
  /** 当前排序字段（null = 默认序，ADR-0010） */
  sortField: string | null;
  /** 排序方向（asc | desc；sortField 为 null 时无排序） */
  sortOrder: SortOrder | null;
  /** 除日期/月份、分页外的业务字段（值为 null 表示未设置） */
  extras: QueryParams;
}

/** 日模式查询状态（默认）：dateFrom/dateTo 为 yyyy-MM-dd，默认整月 */
export interface DayQueryState extends UrlQueryStateBase {
  mode: 'day';
  dateFrom: string;
  dateTo: string;
}

/** 月模式查询状态：monthFrom/monthTo 为 yyyy-MM，默认当月（单月 = 整月口径） */
export interface MonthQueryState extends UrlQueryStateBase {
  mode: 'month';
  monthFrom: string;
  monthTo: string;
}

export type UrlQueryState<M extends UrlQueryMode = 'day'> = M extends 'month' ? MonthQueryState : DayQueryState;

export interface UseUrlQueryStateOptions<M extends UrlQueryMode = 'day'> {
  /** 业务字段键名集合，用于从 URL 透传 */
  extraKeys: readonly string[];
  /** 查询模式：默认 day（列表日维度） */
  mode?: M;
  /** 仅测试用：覆盖"今天"以稳定默认期间 */
  today?: Date;
}

export interface UseUrlQueryStateResult<M extends UrlQueryMode = 'day'> {
  state: UrlQueryState<M>;
  /** 合并查询条件；会重置 page 到 1。changes 中的值为 null/'' 表示清除。 */
  setConditions: (changes: Partial<UrlQueryState<M>> & { extras?: QueryParams }) => void;
  /** 仅切页/切页大小，不重置其他条件 */
  setPagination: (pagination: Partial<PaginationParams>) => void;
  /**
   * 设置排序（ADR-0010）：order 传 null = 取消排序并清参数；
   * 排序变更时页码归 1（《规范》§8.4）；保留期间与业务条件。
   */
  setSort: (field: string, order: SortOrder | null) => void;
  /** 清空业务字段并恢复默认期间、回到第 1 页并自动查询（§8.3 重置口径 D-R1：带期间页面期间恢复默认当月；无期间配置页为无条件清空） */
  reset: () => void;
}

/** 从状态提取排序参数（sortField 与 sortOrder 由 parseSortParams 保证同现，此处仅做类型收口） */
function sortOf(state: UrlQueryStateBase): SortParams | null {
  if (!state.sortField) return null;
  return { sortField: state.sortField, sortOrder: state.sortOrder ?? 'asc' };
}

export function useUrlQueryState<M extends UrlQueryMode = 'day'>(
  options: UseUrlQueryStateOptions<M>,
): UseUrlQueryStateResult<M> {
  const { extraKeys, today, mode = 'day' } = options;
  const [searchParams, setSearchParams] = useSearchParams();

  const state = useMemo<UrlQueryState<M>>(() => {
    const pagination = parsePagination(searchParams);
    const sort = parseSortParams(searchParams);
    if (mode === 'month') {
      const { monthFrom, monthTo, extras } = parseMonthQueryParams(searchParams, extraKeys, today);
      return {
        mode,
        monthFrom,
        monthTo,
        page: pagination.page,
        pageSize: pagination.pageSize,
        sortField: sort.sortField,
        sortOrder: sort.sortOrder,
        extras,
      } as UrlQueryState<M>;
    }
    const { dateFrom, dateTo, extras } = parseQueryParams(searchParams, extraKeys, today);
    return {
      mode,
      dateFrom,
      dateTo,
      page: pagination.page,
      pageSize: pagination.pageSize,
      sortField: sort.sortField,
      sortOrder: sort.sortOrder,
      extras,
    } as UrlQueryState<M>;
    // searchParams 引用变化即重新解析；today 仅测试注入
  }, [searchParams, extraKeys, today, mode]);

  const setConditions: UseUrlQueryStateResult<M>['setConditions'] = (changes) => {
    const mergedExtras: QueryParams = changes.extras ? { ...state.extras, ...changes.extras } : state.extras;
    if (mode === 'month') {
      const current = state as MonthQueryState;
      const changesMonth = changes as Partial<MonthQueryState>;
      // 变更后跨度超 12 个月不落地，保持原期间（防止界面写入非法状态）
      const monthFrom = changesMonth.monthFrom ?? current.monthFrom;
      const monthTo = changesMonth.monthTo ?? current.monthTo;
      if (validateMonthRange(monthFrom, monthTo) === null) {
        // 筛选变更保留排序状态（§8.3：筛选、页码、排序一律进 URL）
        setSearchParams(
          buildSearchParams({ page: 1, pageSize: current.pageSize }, monthFrom, monthTo, mergedExtras, 'month', sortOf(current)),
        );
      }
      return;
    }
    const current = state as DayQueryState;
    const changesDay = changes as Partial<DayQueryState>;
    const next: DayQueryState = {
      mode: 'day',
      dateFrom: changesDay.dateFrom ?? current.dateFrom,
      dateTo: changesDay.dateTo ?? current.dateTo,
      page: 1,
      pageSize: changesDay.pageSize ?? current.pageSize,
      sortField: current.sortField,
      sortOrder: current.sortOrder,
      extras: mergedExtras,
    };
    setSearchParams(
      buildSearchParams({ page: next.page, pageSize: next.pageSize }, next.dateFrom, next.dateTo, next.extras, 'day', sortOf(current)),
    );
  };

  const setPagination: UseUrlQueryStateResult<M>['setPagination'] = (pagination) => {
    if (mode === 'month') {
      const current = state as MonthQueryState;
      setSearchParams(
        buildSearchParams(
          { page: pagination.page ?? current.page, pageSize: pagination.pageSize ?? current.pageSize },
          current.monthFrom,
          current.monthTo,
          current.extras,
          'month',
          sortOf(current),
        ),
      );
      return;
    }
    const current = state as DayQueryState;
      setSearchParams(
        buildSearchParams(
          { page: pagination.page ?? current.page, pageSize: pagination.pageSize ?? current.pageSize },
          current.dateFrom,
          current.dateTo,
          current.extras,
          'day',
          sortOf(current),
        ),
      );
  };

  const setSort: UseUrlQueryStateResult<M>['setSort'] = (field, order) => {
    // order 传 null = 取消排序并清参数；排序变更页码归 1（§8.4 / ADR-0010）
    const sort: SortParams | null = order ? { sortField: field, sortOrder: order } : null;
    if (mode === 'month') {
      const current = state as MonthQueryState;
      setSearchParams(
        buildSearchParams({ page: 1, pageSize: current.pageSize }, current.monthFrom, current.monthTo, current.extras, 'month', sort),
      );
      return;
    }
    const current = state as DayQueryState;
    setSearchParams(
      buildSearchParams({ page: 1, pageSize: current.pageSize }, current.dateFrom, current.dateTo, current.extras, 'day', sort),
    );
  };

  /**
   * 重置（§8.3 重置口径，D-R1 = 口径 A）：清空全部可清条件（业务字段与排序）+
   * 期间恢复默认当月 + 页码归 1；写入 URL 即触发页面侧自动查询
   * （带期间页面期间恢复默认当月；无期间配置页为无条件清空）。
   */
  const reset: UseUrlQueryStateResult<M>['reset'] = () => {
    if (mode === 'month') {
      const { monthFrom, monthTo } = parseMonthQueryParams(new URLSearchParams(), [], today);
      setSearchParams(
        buildSearchParams({ page: 1, pageSize: state.pageSize }, monthFrom, monthTo, {}, 'month'),
      );
      return;
    }
    const { dateFrom, dateTo } = parseQueryParams(new URLSearchParams(), [], today);
    setSearchParams(buildSearchParams({ page: 1, pageSize: state.pageSize }, dateFrom, dateTo, {}));
  };

  return { state, setConditions, setPagination, setSort, reset };
}
