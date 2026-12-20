import { useEffect, useState } from 'react';

import {
  LogoutOutlined,
  LaptopOutlined,
  MoonOutlined,
  SunOutlined,
} from '@ant-design/icons';
import { Breadcrumb, Button, Dropdown, Layout, Menu } from 'antd';
import type { MenuProps } from 'antd';
import {
  AdjustmentsHorizontalIcon,
  ArrowDownTrayIcon,
  ArrowsRightLeftIcon,
  Bars3Icon,
  BoltIcon,
  BookOpenIcon,
  CalendarDaysIcon,
  ChartBarIcon,
  ChevronDoubleLeftIcon,
  ChevronDoubleRightIcon,
  CircleStackIcon,
  ClipboardDocumentCheckIcon,
  ClipboardDocumentListIcon,
  ClockIcon,
  CpuChipIcon,
  DocumentCheckIcon,
  DocumentTextIcon,
  FunnelIcon,
  HomeIcon,
  LinkIcon,
  ListBulletIcon,
  MagnifyingGlassIcon,
  PencilSquareIcon,
  QueueListIcon,
  ScaleIcon,
  ShareIcon,
  Squares2X2Icon,
  TableCellsIcon,
} from '@heroicons/react/24/outline';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';

import { useSession } from '@/app/session/session-context';
import { useTheme } from '@/app/theme/theme-context';
import type { ThemeMode } from '@/app/theme/theme-context';

const { Sider, Header, Content } = Layout;

type NavIconComponent = React.ComponentType<React.SVGProps<SVGSVGElement>>;

function navIcon(Icon: NavIconComponent): React.ReactNode {
  return <Icon className="fmp4-nav-icon" aria-hidden="true" />;
}

/**
 * 侧栏导航：一级为可折叠的 SubMenu，二级为菜单项；菜单与面包屑采用 13px 交互字号。
 */
const MENU_ITEMS: MenuProps['items'] = [
  { key: '/', label: '首页', icon: navIcon(HomeIcon) },
  {
    type: 'submenu',
    key: 'accounting-group',
    label: '账务处理',
    icon: navIcon(BookOpenIcon),
    popupClassName: 'fmp4-nav-popup',
    children: [
      { key: '/accounting', label: '概览', icon: navIcon(Squares2X2Icon) },
      { key: '/accounting/manual-vouchers', label: '手工凭证', icon: navIcon(PencilSquareIcon) },
      { key: '/accounting/vouchers', label: '凭证查询', icon: navIcon(MagnifyingGlassIcon) },
      { key: '/accounting/event-accounting', label: '事件账务', icon: navIcon(DocumentTextIcon) },
    ],
  },
  {
    type: 'submenu',
    key: 'reports-group',
    label: '查询报表',
    icon: navIcon(ChartBarIcon),
    popupClassName: 'fmp4-nav-popup',
    children: [
      { key: '/reports/subject-balances', label: '科目余额表', icon: navIcon(TableCellsIcon) },
      { key: '/reports/subject-ledger', label: '科目明细账', icon: navIcon(BookOpenIcon) },
      { key: '/reports/reconciliation', label: '业财对账', icon: navIcon(ScaleIcon) },
      {
        key: '/reports/period-close',
        label: '关账检查',
        icon: navIcon(ClipboardDocumentCheckIcon),
      },
    ],
  },
  {
    type: 'submenu',
    key: 'ingestion-group',
    label: '数据引擎',
    icon: navIcon(ShareIcon),
    popupClassName: 'fmp4-nav-popup',
    children: [
      { key: '/ingestion', label: '概览', icon: navIcon(Squares2X2Icon) },
      { key: '/ingestion/interfaces', label: '接口定义', icon: navIcon(LinkIcon) },
      { key: '/ingestion/data-rules', label: '数据规则', icon: navIcon(DocumentCheckIcon) },
      { key: '/ingestion/import-view', label: '导入数据', icon: navIcon(ArrowDownTrayIcon) },
    ],
  },
  {
    type: 'submenu',
    key: 'rules-group',
    label: '会计引擎',
    icon: navIcon(CpuChipIcon),
    popupClassName: 'fmp4-nav-popup',
    children: [
      { key: '/rules', label: '概览', icon: navIcon(Squares2X2Icon) },
      { key: '/rules/event-sources', label: '事件来源', icon: navIcon(ClockIcon) },
      { key: '/rules/accounting-events', label: '会计事件', icon: navIcon(BoltIcon) },
      {
        key: '/rules/accounting-classes',
        label: '会计分类与规则',
        icon: navIcon(AdjustmentsHorizontalIcon),
      },
      { key: '/rules/filter-groups', label: '条件组', icon: navIcon(FunnelIcon) },
      { key: '/rules/mappings', label: '映射定义', icon: navIcon(ArrowsRightLeftIcon) },
    ],
  },
  {
    type: 'submenu',
    key: 'jobs-group',
    label: '任务中心',
    icon: navIcon(ClipboardDocumentListIcon),
    popupClassName: 'fmp4-nav-popup',
    children: [
      { key: '/jobs/scheduled-jobs', label: '计划任务', icon: navIcon(CalendarDaysIcon) },
      { key: '/jobs/batches', label: '运行日志与批次', icon: navIcon(QueueListIcon) },
    ],
  },
  {
    type: 'submenu',
    key: 'masterdata-group',
    label: '基础管理',
    icon: navIcon(CircleStackIcon),
    popupClassName: 'fmp4-nav-popup',
    children: [
      { key: '/masterdata', label: '概览', icon: navIcon(Squares2X2Icon) },
      { key: '/masterdata/subjects', label: '科目管理', icon: navIcon(Bars3Icon) },
      { key: '/masterdata/value-sets', label: '值集管理', icon: navIcon(ListBulletIcon) },
      { key: '/masterdata/voucher-templates', label: '凭证表', icon: navIcon(DocumentTextIcon) },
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

/** 当前路由所属的一级菜单分组 key（用于默认展开） */
function getActiveMenuGroupKeys(pathname: string): string[] {
  const trail = findMenuTrail((MENU_ITEMS ?? []) as MenuUnit[], pathname) ?? [];
  const group = trail.find((item) => item.key.endsWith('-group'));
  return group ? [group.key] : [];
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
  const [collapsed, setCollapsed] = useState(false);
  const [openKeys, setOpenKeys] = useState<string[]>(() => getActiveMenuGroupKeys(location.pathname));

  useEffect(() => {
    setOpenKeys(getActiveMenuGroupKeys(location.pathname));
  }, [location.pathname]);

  const onLogout = async () => {
    await logout();
    navigate('/login', { replace: true });
  };

  const displayName = user?.displayName ?? user?.username ?? '未登录';
  const avatarText = displayName.slice(0, 1);

  return (
    <Layout className="fmp4-app">
      <Sider
        theme="light"
        width={232}
        collapsedWidth={68}
        collapsible
        collapsed={collapsed}
        trigger={null}
        className="fmp4-sider"
      >
        <div className="fmp4-brand">
          <span className="fmp4-brand-mark">F4</span>
          <span className="fmp4-brand-name">FMP4 会计中台</span>
          <button
            type="button"
            className="fmp4-sider-toggle"
            aria-label={collapsed ? '展开侧边栏' : '收起侧边栏'}
            aria-expanded={!collapsed}
            title={collapsed ? '展开侧边栏' : '收起侧边栏'}
            onClick={() => setCollapsed((value) => !value)}
          >
            {collapsed ? (
              <ChevronDoubleRightIcon className="fmp4-sider-toggle-icon" aria-hidden="true" />
            ) : (
              <ChevronDoubleLeftIcon className="fmp4-sider-toggle-icon" aria-hidden="true" />
            )}
          </button>
        </div>
        <div className="fmp4-nav">
          <Menu
            mode="inline"
            items={MENU_ITEMS}
            selectedKeys={[location.pathname]}
            openKeys={openKeys}
            onOpenChange={setOpenKeys}
            onClick={({ key }) => {
              // 分组 key（*-group）仅作展开/收起，不导航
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
