import { act, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { THEME_STORAGE_KEY, ThemeProvider } from './ThemeContext';
import { useTheme } from './theme-context';

function Probe() {
  const { mode, theme, setMode } = useTheme();
  return (
    <div>
      <span data-testid="mode">{mode}</span>
      <span data-testid="theme">{theme}</span>
      <button type="button" onClick={() => setMode('dark')}>
        切换
      </button>
    </div>
  );
}

function renderProvider() {
  return render(
    <ThemeProvider>
      <Probe />
    </ThemeProvider>,
  );
}

afterEach(() => {
  localStorage.clear();
  document.documentElement.removeAttribute('data-theme');
  vi.restoreAllMocks();
});

describe('ThemeProvider（设计规范 §9）', () => {
  it('无持久化偏好时默认跟随系统，系统亮色解析为 light', () => {
    renderProvider();

    expect(screen.getByTestId('mode').textContent).toBe('system');
    expect(screen.getByTestId('theme').textContent).toBe('light');
    expect(document.documentElement.getAttribute('data-theme')).toBe('light');
  });

  it('读取 localStorage 持久化偏好', () => {
    localStorage.setItem(THEME_STORAGE_KEY, 'dark');

    renderProvider();

    expect(screen.getByTestId('mode').textContent).toBe('dark');
    expect(screen.getByTestId('theme').textContent).toBe('dark');
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
  });

  it('切换形态写入 localStorage 并同步 data-theme', () => {
    renderProvider();

    act(() => {
      screen.getByText('切换').click();
    });

    expect(localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark');
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
  });

  it('跟随系统时随 prefers-color-scheme 实时联动', () => {
    const listeners = new Set<(event: MediaQueryListEvent) => void>();
    vi.stubGlobal(
      'matchMedia',
      vi.fn().mockImplementation((query: string) => ({
        matches: false,
        media: query,
        onchange: null,
        addListener: () => undefined,
        removeListener: () => undefined,
        addEventListener: (_: string, cb: (event: MediaQueryListEvent) => void) => {
          listeners.add(cb);
        },
        removeEventListener: (_: string, cb: (event: MediaQueryListEvent) => void) => {
          listeners.delete(cb);
        },
        dispatchEvent: () => false,
      })),
    );

    renderProvider();
    expect(screen.getByTestId('theme').textContent).toBe('light');

    act(() => {
      for (const cb of listeners) {
        cb({ matches: true } as MediaQueryListEvent);
      }
    });

    expect(screen.getByTestId('mode').textContent).toBe('system');
    expect(screen.getByTestId('theme').textContent).toBe('dark');
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
  });
});
