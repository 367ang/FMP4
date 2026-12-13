import { useState } from 'react';
import type { Key } from 'react';

import type { ColumnSettingsColumn } from './TableColumnSettings';

/**
 * 列设置偏好 Hook（《规范》§8.4）：以 localStorage 键 `fmp4-cols.<pageKey>` 持久化隐藏列 key 数组。
 * 读取失败 / 脏数据（非字符串数组）/ 超集（key 不在当前列集合，列结构已变化）时安全回退全显。
 */

const STORAGE_KEY_PREFIX = 'fmp4-cols.';

export interface UseColumnSettingsResult {
  /** 已隐藏列 key 集合：页面侧以 columns.filter((c) => !hiddenKeys.has(String(c.key))) 过滤 antd Table columns */
  hiddenKeys: ReadonlySet<string>;
  /** 切换列显隐（alwaysVisible 列不生效；变更即写 localStorage） */
  toggleColumn: (key: Key) => void;
  /** 恢复默认：清空隐藏集并移除持久化键（《规范》§8.4） */
  resetToDefault: () => void;
}

/** 读取持久化隐藏集：异常/脏数据/超集一律回退全显 */
function readStoredHiddenKeys(storageKey: string, columns: readonly ColumnSettingsColumn[]): ReadonlySet<string> {
  const allKeys = new Set(columns.map((c) => String(c.key)));
  try {
    const raw = window.localStorage.getItem(storageKey);
    if (!raw) return new Set();
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed) || !parsed.every((k): k is string => typeof k === 'string')) return new Set();
    // 超集（含当前列集合之外的 key）视为过时偏好，回退全显
    if (parsed.some((k) => !allKeys.has(k))) return new Set();
    // alwaysVisible 列不可隐藏（§8.4），过滤掉历史残留的非法偏好，保留有效部分
    const hidden = new Set<string>();
    for (const k of parsed) {
      const col = columns.find((c) => String(c.key) === k);
      if (col && !col.alwaysVisible) hidden.add(k);
    }
    return hidden;
  } catch {
    return new Set();
  }
}

export function useColumnSettings(
  pageKey: string,
  columns: readonly ColumnSettingsColumn[],
): UseColumnSettingsResult {
  const storageKey = `${STORAGE_KEY_PREFIX}${pageKey}`;
  const [hiddenKeys, setHiddenKeys] = useState<ReadonlySet<string>>(() =>
    readStoredHiddenKeys(storageKey, columns),
  );

  const persist = (keys: ReadonlySet<string>) => {
    try {
      window.localStorage.setItem(storageKey, JSON.stringify([...keys]));
    } catch {
      // 写入失败（如存储被禁用）不阻断交互，仅偏好不持久化
    }
  };

  const toggleColumn: UseColumnSettingsResult['toggleColumn'] = (key) => {
    const columnKey = String(key);
    const col = columns.find((c) => String(c.key) === columnKey);
    if (!col || col.alwaysVisible) return;
    const next = new Set(hiddenKeys);
    if (next.has(columnKey)) next.delete(columnKey);
    else next.add(columnKey);
    setHiddenKeys(next);
    persist(next);
  };

  const resetToDefault: UseColumnSettingsResult['resetToDefault'] = () => {
    setHiddenKeys(new Set());
    try {
      window.localStorage.removeItem(storageKey);
    } catch {
      // 同 persist：移除失败仅影响下次恢复，不阻断交互
    }
  };

  return { hiddenKeys, toggleColumn, resetToDefault };
}
