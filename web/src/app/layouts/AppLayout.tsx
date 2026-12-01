import {
  AccountBookOutlined,
  DatabaseOutlined,
  FileSearchOutlined,
  HomeOutlined,
  ImportOutlined,
  LaptopOutlined,
  LogoutOutlined,
  MoonOutlined,
  ScheduleOutlined,
  SettingOutlined,
  SunOutlined,
} from '@ant-design/icons';
import { Breadcrumb, Button, Dropdown, Layout, Menu, Space, Typography } from 'antd';
import type { MenuProps } from 'antd';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';

import { useSession } from '@/app/session/session-context';
import { useTheme } from '@/app/theme/theme-context';
import type { ThemeMode } from '@/app/theme/theme-context';

const { Sider, Header, Content } = Layout;

const MENU_ITEMS: MenuProps['items'] = [
  { key: '/', icon: <HomeOutlined />, label: '首页' },
  {
    key: 'masterdata-group',
    icon: <DatabaseOutlined />,
    label: '基础管理',
    children: [
      { key: '/masterdata', label: '概览' },
      { key: '/masterdata/subjects', label: '科目管理' },
      { key: '/masterdata/value-sets', label: '值集管理' },
      { key: '/masterdata/voucher-templates', label: '凭证表' },
    ],
  },
  {
    key: 'rules-group',
    icon: <SettingOutlined />,
    label: '会计引擎',
    children: [
      { key: '/rules', label: '概览' },
      { key: '/rules/event-sources', label: '事件来源' },
      { key: '/rules/accounting-events', label: '会计事件' },
      { key: '/rules/accounting-classes', label: '会计分类与规则' },
      { key: '/rules/filter-groups', label: '条件组' },
      { key: '/rules/mappings', label: '映射定义' },
    ],
  },
  {
    key: 'ingestion-group',
    icon: <ImportOutlined />,
    label: '数据引擎',
    children: [
      { key: '/ingestion', label: '概览' },
      { key: '/ingestion/interfaces', label: '接口定义' },
      { key: '/ingestion/data-rules', label: '数据规则' },
      { key: '/ingestion/import-view', label: '导入数据' },
    ],
  },
  {
    key: 'accounting-group',
    icon: <AccountBookOutlined />,
    label: '账务处理',
    children: [
      { key: '/accounting', label: '概览' },
      { key: '/accounting/manual-vouchers', label: '手工凭证' },
      { key: '/accounting/vouchers', label: '凭证查询' },
      { key: '/accounting/event-accounting', label: '事件账务' },
    ],
  },
  {
    key: 'reports-group',
    icon: <FileSearchOutlined />,
    label: '查询报表',
    children: [
      { key: '/reports/subject-balances', label: '科目余额表' },
      { key: '/reports/subject-ledger', label: '科目明细账' },
      { key: '/reports/reconciliation', label: '业财对账' },
      { key: '/reports/period-close', label: '关账检查' },
    ],
  },
  {
    key: 'jobs-group',
    icon: <ScheduleOutlined />,
    label: '任务中心',
    children: [
      { key: '/jobs/scheduled-jobs', label: '计划任务' },
      { key: '/jobs/batches', label: '运行日志与批次' },
    ],
  },
];

interface MenuUnit {
  key: string;
  label?: React.ReactNode;
  children?: MenuUnit[];
}

/** 在菜单树中定位当前路由，返回自顶向下的祖先链（含自身） */
function findMenuTrail(items: MenuUnit[], pathname: string, trail: MenuUnit[] = []): MenuUnit[] | null {
  for (const item of items) {
    const next = [...trail, item];
    if (item.key === pathname) {
      return next;
    }
    if (item.children) {
      const found = findMenuTrail(item.children, pathname, next);
      if (found) {
        return found;
      }
    }
  }
  return null;
}

/** 面包屑（设计规范 §13）：首页 + 菜单祖先链 */
function buildBreadcrumbItems(pathname: string): { title: React.ReactNode }[] {
  const trail = findMenuTrail((MENU_ITEMS ?? []) as MenuUnit[], pathname) ?? [];
  // 「/」命中首页自身，避免重复展示
  const chain = trail.filter((item) => item.key !== '/');
  return [{ title: '首页' }, ...chain.map((item) => ({ title: item.label ?? item.key }))];
}

const THEME_MENU_ITEMS: MenuProps['items'] = [
  { key: 'light', label: '亮色 · Geist', icon: <SunOutlined /> },
  { key: 'dark', label: '暗色 · Linear', icon: <MoonOutlined /> },
  { key: 'system', label: '跟随系统', icon: <LaptopOutlined /> },
];

const MODE_ICON: Record<ThemeMode, React.ReactNode> = {
  light: <SunOutlined />,
  dark: <MoonOutlined />,
  system: <LaptopOutlined />,
};

function AppLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout } = useSession();
  const { mode, setMode } = useTheme();

  const onLogout = async () => {
    await logout();
    navigate('/login', { replace: true });
  };

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider theme="light" width={208} style={{ borderInlineEnd: '1px solid var(--border)' }}>
        {/* 品牌区（reference.html .brand）：28px brand-mark + 13px 品牌名 */}
        <div
          style={{
            height: 48,
            display: 'flex',
            alignItems: 'center',
            gap: 10,
            paddingInline: 16,
          }}
        >
          <span
            style={{
              width: 28,
              height: 28,
              flex: 'none',
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              borderRadius: 'var(--radius)',
              background: 'var(--fg)',
              color: 'var(--bg)',
              fontSize: 14,
              fontWeight: 600,
            }}
          >
            F4
          </span>
          <Typography.Text strong style={{ fontSize: 13 }}>
            FMP4 会计中台
          </Typography.Text>
        </div>
        <Menu
          mode="inline"
          items={MENU_ITEMS}
          selectedKeys={[location.pathname]}
          // 子路由（如 /masterdata/subjects）自动展开对应父菜单组
          defaultOpenKeys={[location.pathname.split('/')[1] + '-group']}
          onClick={({ key }) => {
            // 父组 key（*-group）仅展开/收起，不导航
            if (!key.endsWith('-group')) navigate(key);
          }}
        />
      </Sider>
      <Layout>
        <Header
          style={{
            paddingInline: 24,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            borderBottom: '1px solid var(--border)',
          }}
        >
          <Typography.Title level={5} style={{ margin: 0 }}>
            会计中台 · 一期（P0 核算能力闭环）
          </Typography.Title>
          <Space>
            <Dropdown
              menu={{
                items: THEME_MENU_ITEMS,
                selectedKeys: [mode],
                onClick: ({ key }) => setMode(key as ThemeMode),
              }}
              trigger={['click']}
            >
              <Button type="text" icon={MODE_ICON[mode]} aria-label="切换主题" />
            </Dropdown>
            <Typography.Text type="secondary">
              {user?.displayName ?? user?.username}
              {user?.roles?.length ? `（${user.roles.join(' / ')}）` : ''}
            </Typography.Text>
            <Button
              type="text"
              icon={<LogoutOutlined />}
              onClick={onLogout}
              aria-label="登出"
            >
              登出
            </Button>
          </Space>
        </Header>
        <Content style={{ padding: 24 }}>
          <Breadcrumb
            items={buildBreadcrumbItems(location.pathname)}
            style={{ marginBottom: 16, fontSize: 13 }}
          />
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  );
}

export default AppLayout;
