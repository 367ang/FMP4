import { useEffect, useRef, useState } from 'react';

import type { QueryParams } from './queryParams';

/**
 * 草稿态筛选 Hook（N5 统一交互第三层）：配合 useUrlQueryState（或自定义 URL 写入）使用——
 * 筛选输入即时可编辑（草稿），点「查询」才落地进 URL（回到第 1 页）；URL 条件变化
 * （重置、日期选择器直接落地等）时草稿自动同步回已落地值。
 *
 * 不持有 URL 状态本身：调用方传入已落地条件（committed）与落地回调（commitExtras），
 * 故适用单条件列表页，也适用双区独立 URL 键的页面（各建一个实例）。
 */
export interface UseDraftFiltersResult {
  /** 草稿值（未落地的筛选输入；取值用 `drafts[key] ?? ''`） */
  drafts: QueryParams;
  /** 设置某字段草稿（value 为 ''/null 表示清空该草稿） */
  setDraft: (key: string, value: string | null) => void;
  /** 查询：把草稿落地进 URL（overrides 优先，供调用方做 trim 等归一化） */
  search: (overrides?: QueryParams) => void;
  /** 重置透传（由调用方注入 useUrlQueryState.reset 或自定义重置） */
  reset: () => void;
}

export function useDraftFilters(
  extraKeys: readonly string[],
  committed: QueryParams,
  commitExtras: (extras: QueryParams) => void,
  resetFn: () => void,
): UseDraftFiltersResult {
  const pick = (source: QueryParams): QueryParams => {
    const picked: QueryParams = {};
    for (const key of extraKeys) picked[key] = source[key] ?? null;
    return picked;
  };

  const [drafts, setDrafts] = useState<QueryParams>(() => pick(committed));
  // 仅当已落地条件「值」变化时同步草稿——committed 对象身份会随任意 URL 写入变化，
  // 不能作为依赖（否则日期选择器落地也会清掉未提交的草稿）
  const committedKey = extraKeys.map((key) => `${key}=${committed[key] ?? ''}`).join('&');
  const committedRef = useRef(committed);
  committedRef.current = committed;
  useEffect(() => {
    setDrafts(pick(committedRef.current));
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 依赖改为值签名 committedKey，见上
  }, [committedKey]);

  const setDraft: UseDraftFiltersResult['setDraft'] = (key, value) => {
    setDrafts((prev) => ({ ...prev, [key]: value }));
  };

  const search: UseDraftFiltersResult['search'] = (overrides) => {
    const merged: QueryParams = { ...drafts, ...(overrides ?? {}) };
    // 空串归一化为 null（未设置），与 URL 解析口径一致
    for (const [key, value] of Object.entries(merged)) {
      if (value === '') merged[key] = null;
    }
    commitExtras(merged);
  };

  // 重置：草稿立即清空（草稿未提交时 committed 值不变、不会触发同步），再透传 URL 重置
  const reset = () => {
    setDrafts(pick({}));
    resetFn();
  };

  return { drafts, setDraft, search, reset };
}
