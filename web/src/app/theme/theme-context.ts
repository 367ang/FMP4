import { createContext, useContext } from 'react';

/** 主题形态（设计规范 §9）：亮色 Geist / 暗色 Linear / 跟随系统，三态 */
export type ThemeMode = 'light' | 'dark' | 'system';

/** 实际生效主题：`system` 形态已按 `prefers-color-scheme` 解析 */
export type ResolvedTheme = 'light' | 'dark';

export interface ThemeContextValue {
  /** 用户偏好形态（三态，持久化于 localStorage `fmp4-theme`） */
  mode: ThemeMode;
  /** 实际生效主题（驱动 antd 算法与 `<html data-theme>`） */
  theme: ResolvedTheme;
  setMode: (mode: ThemeMode) => void;
}

export const ThemeContext = createContext<ThemeContextValue | null>(null);

export function useTheme(): ThemeContextValue {
  const ctx = useContext(ThemeContext);
  if (!ctx) {
    throw new Error('useTheme 必须在 <ThemeProvider> 内使用');
  }
  return ctx;
}
