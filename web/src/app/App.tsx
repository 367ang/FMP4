import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { App as AntdApp, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { RouterProvider } from 'react-router-dom';

import { router } from '@/app/router';
import { buildAntdTheme } from '@/app/theme/antdTheme';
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

/**
 * antd 5 双主题映射（设计规范 §4/§12）：主题配置集中在 `theme/antdTheme.ts`，
 * 这里只按当前主题取配置。组件形态的皮肤在 `styles/skin.css`。
 */
function ThemedApp() {
  const { theme } = useTheme();
  const isDark = theme === 'dark';

  return (
    <ConfigProvider locale={zhCN} theme={buildAntdTheme(isDark)}>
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
