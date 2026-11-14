import { useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';

import type { PaginationParams, QueryParams } from './queryParams';
import { buildSearchParams, parsePagination, parseQueryParams } from './queryParams';

/**
 * 列表页 URL 查询状态 Hook：
 * - 从 URL 读取 dateFrom/dateTo/page/pageSize 与业务字段；
 * - 提供 setConditions（查询）与 reset（重置）动作。
 *
 * 仅在 react-router 上下文中使用。
 */
export interface UrlQueryState {
  dateFrom: string;
  dateTo: string;
  page: number;
  pageSize: number;
  /** 除日期、分页外的业务字段（值为 null 表示未设置） */
  extras: QueryParams;
}

export interface UseUrlQueryStateOptions {
  /** 业务字段键名集合，用于从 URL 透传 */
  extraKeys: readonly string[];
  /** 仅测试用：覆盖"今天"以稳定默认当月 */
  today?: Date;
}

export interface UseUrlQueryStateResult {
  state: UrlQueryState;
  /** 合并查询条件；会重置 page 到 1。changes 中的值为 null/'' 表示清除。 */
  setConditions: (changes: Partial<UrlQueryState> & { extras?: QueryParams }) => void;
  /** 仅切页/切页大小，不重置其他条件 */
  setPagination: (pagination: Partial<PaginationParams>) => void;
  /** 清空业务字段并恢复默认期间、回到第 1 页（§4.2：重置清空条件并恢复默认期间） */
  reset: () => void;
}

export function useUrlQueryState(options: UseUrlQueryStateOptions): UseUrlQueryStateResult {
  const { extraKeys, today } = options;
  const [searchParams, setSearchParams] = useSearchParams();

  const state = useMemo<UrlQueryState>(() => {
    const { dateFrom, dateTo, extras } = parseQueryParams(searchParams, extraKeys, today);
    const { page, pageSize } = parsePagination(searchParams);
    return { dateFrom, dateTo, page, pageSize, extras };
    // searchParams 引用变化即重新解析；today 仅测试注入
  }, [searchParams, extraKeys, today]);

  const setConditions: UseUrlQueryStateResult['setConditions'] = (changes) => {
    const next: UrlQueryState = {
      dateFrom: changes.dateFrom ?? state.dateFrom,
      dateTo: changes.dateTo ?? state.dateTo,
      page: 1,
      pageSize: changes.pageSize ?? state.pageSize,
      extras: changes.extras ? { ...state.extras, ...changes.extras } : state.extras,
    };
    setSearchParams(
      buildSearchParams(
        { page: next.page, pageSize: next.pageSize },
        next.dateFrom,
        next.dateTo,
        next.extras,
      ),
    );
  };

  const setPagination: UseUrlQueryStateResult['setPagination'] = (pagination) => {
    setSearchParams(
      buildSearchParams(
        {
          page: pagination.page ?? state.page,
          pageSize: pagination.pageSize ?? state.pageSize,
        },
        state.dateFrom,
        state.dateTo,
        state.extras,
      ),
    );
  };

  const reset: UseUrlQueryStateResult['reset'] = () => {
    const { dateFrom, dateTo } = parseQueryParams(new URLSearchParams(), [], today);
    setSearchParams(
      buildSearchParams({ page: 1, pageSize: state.pageSize }, dateFrom, dateTo, {}),
    );
  };

  return { state, setConditions, setPagination, reset };
}
