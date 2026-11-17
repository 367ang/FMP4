import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { App as AntdApp, ConfigProvider, theme as antdTheme } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { useMemo } from 'react';
import { RouterProvider } from 'react-router-dom';

import { router } from '@/app/router';
import { SessionProvider } from '@/app/session/SessionContext';
import { ThemeProvider } from '@/app/theme/ThemeContext';
import { useTheme } from '@/app/theme/theme-context';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: 1,
      refetchOnWindowFocus: false,
    },
  },
});

/** 字体栈（设计规范 §5） */
const FONT_FAMILY =
  'Inter, -apple-system, "SF Pro Text", "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif';

/**
 * antd 5 双主题映射（设计规范 §12）：
 * 亮 = defaultAlgorithm + #0070f3；暗 = darkAlgorithm + #5e6ad2；
 * 背景与圆角对齐 §4 token（--bg / --panel / --radius 双值）。
 * 组件级 token 用 global.css 的 CSS 变量透传（§6 密度、§8 表格/导航模式），亮暗自动切换。
 */
function ThemedApp() {
  const { theme } = useTheme();
  const isDark = theme === 'dark';

  const themeConfig = useMemo(
    () => ({
      algorithm: isDark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
      token: {
        colorPrimary: isDark ? '#5e6ad2' : '#0070f3',
        borderRadius: isDark ? 8 : 6,
        fontSize: 14,
        fontFamily: FONT_FAMILY,
        colorBgLayout: isDark ? '#08090a' : '#ffffff',
        colorBgContainer: isDark ? '#0f1011' : '#ffffff',
        colorBgElevated: isDark ? '#0f1011' : '#ffffff',
      },
      components: {
        Table: {
          cellFontSize: 13,
          cellFontSizeSM: 13,
          headerBg: 'transparent',
          borderColor: 'var(--border)',
          rowHoverBg: 'var(--bg-subtle)',
        },
        Menu: {
          fontSize: 13,
          itemBg: 'var(--bg-subtle)',
          itemHoverBg: 'var(--grid-line)',
          itemSelectedBg: 'var(--panel)',
          itemSelectedColor: 'var(--fg)',
        },
        Layout: {
          siderBg: 'var(--bg-subtle)',
          headerBg: 'var(--bg)',
          bodyBg: 'var(--bg)',
        },
      },
    }),
    [isDark],
  );

  return (
    <ConfigProvider locale={zhCN} theme={themeConfig}>
      <AntdApp>
        <SessionProvider>
          <RouterProvider router={router} />
        </SessionProvider>
      </AntdApp>
    </ConfigProvider>
  );
}

function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <ThemeProvider>
        <ThemedApp />
      </ThemeProvider>
    </QueryClientProvider>
  );
}

export default App;
