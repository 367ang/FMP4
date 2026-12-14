import {
  LogoutOutlined,
  LaptopOutlined,
  MoonOutlined,
  SunOutlined,
} from '@ant-design/icons';
import { Breadcrumb, Button, Dropdown, Layout, Menu } from 'antd';
import type { MenuProps } from 'antd';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';

import { useSession } from '@/app/session/session-context';
import { useTheme } from '@/app/theme/theme-context';
import type { ThemeMode } from '@/app/theme/theme-context';

const { Sider, Header, Content } = Layout;

/**
 * 侧栏导航（reference.html .nav）：一级为分组标签（11px），二级为平铺项（13px）。
 * 不用 antd 子菜单：reference 的导航是“分组标签 + 平铺项”，展开/收起由滚动承担。
 */
const MENU_ITEMS: MenuProps['items'] = [
  { key: '/', label: '首页' },
  {
    type: 'group',
    key: 'masterdata-group',
    label: '基础管理',
    children: [
      { key: '/masterdata', label: '概览' },
      { key: '/masterdata/subjects', label: '科目管理' },
      { key: '/masterdata/value-sets', label: '值集管理' },
      { key: '/masterdata/voucher-templates', label: '凭证表' },
    ],
  },
  {
    type: 'group',
    key: 'rules-group',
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
    type: 'group',
    key: 'ingestion-group',
    label: '数据引擎',
    children: [
      { key: '/ingestion', label: '概览' },
      { key: '/ingestion/interfaces', label: '接口定义' },
      { key: '/ingestion/data-rules', label: '数据规则' },
      { key: '/ingestion/import-view', label: '导入数据' },
    ],
  },
  {
    type: 'group',
    key: 'accounting-group',
    label: '账务处理',
    children: [
      { key: '/accounting', label: '概览' },
      { key: '/accounting/manual-vouchers', label: '手工凭证' },
      { key: '/accounting/vouchers', label: '凭证查询' },
      { key: '/accounting/event-accounting', label: '事件账务' },
    ],
  },
  {
    type: 'group',
    key: 'reports-group',
    label: '查询报表',
    children: [
      { key: '/reports/subject-balances', label: '科目余额表' },
      { key: '/reports/subject-ledger', label: '科目明细账' },
      { key: '/reports/reconciliation', label: '业财对账' },
      { key: '/reports/period-close', label: '关账检查' },
    ],
  },
  {
    type: 'group',
    key: 'jobs-group',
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

function AppLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout } = useSession();
  const { mode, theme, setMode } = useTheme();

  const onLogout = async () => {
    await logout();
    navigate('/login', { replace: true });
  };

  const displayName = user?.displayName ?? user?.username ?? '未登录';
  const avatarText = displayName.slice(0, 1);

  return (
    <Layout className="fmp4-app">
      <Sider theme="light" width={232} className="fmp4-sider">
        <div className="fmp4-brand">
          <span className="fmp4-brand-mark">F4</span>
          <span className="fmp4-brand-name">FMP4 会计中台</span>
        </div>
        <div className="fmp4-nav">
          <Menu
            mode="inline"
            items={MENU_ITEMS}
            selectedKeys={[location.pathname]}
            onClick={({ key }) => {
              // 分组 key（*-group）仅作标签，不导航
              if (!key.endsWith('-group')) navigate(key);
            }}
          />
        </div>
        <div className="fmp4-sidebar-footer">
          <span className="fmp4-avatar">{avatarText}</span>
          <div className="fmp4-user-meta">
            <span className="fmp4-user-name">{displayName}</span>
            <span className="fmp4-user-role">
              {user?.roles?.length ? user.roles.join(' / ') : '—'}
            </span>
          </div>
          <Button type="text" icon={<LogoutOutlined />} onClick={onLogout} aria-label="登出" />
        </div>
      </Sider>
      <Layout className="fmp4-main">
        <Header className="fmp4-topbar">
          <Breadcrumb items={buildBreadcrumbItems(location.pathname)} />
          <Dropdown
            menu={{
              items: THEME_MENU_ITEMS,
              selectedKeys: [mode],
              onClick: ({ key }) => setMode(key as ThemeMode),
            }}
            trigger={['click']}
          >
            <Button type="text" icon={theme === 'dark' ? <MoonOutlined /> : <SunOutlined />} aria-label="切换主题" />
          </Dropdown>
        </Header>
        <Content className="fmp4-content-wrap">
          <div className="fmp4-content">
            <Outlet />
          </div>
        </Content>
      </Layout>
    </Layout>
  );
}

export default AppLayout;
