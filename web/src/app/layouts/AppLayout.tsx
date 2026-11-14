import {
  AccountBookOutlined,
  DatabaseOutlined,
  FileSearchOutlined,
  HomeOutlined,
  ImportOutlined,
  LogoutOutlined,
  ScheduleOutlined,
  SettingOutlined,
} from '@ant-design/icons';
import { Button, Layout, Menu, Space, Typography } from 'antd';
import type { MenuProps } from 'antd';
import { Outlet, useLocation, useNavigate } from 'react-router-dom';

import { useSession } from '@/app/session/session-context';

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
      { key: '/rules/filter-groups', label: '条件组' },
      { key: '/rules/mappings', label: '映射定义' },
    ],
  },
  { key: '/ingestion', icon: <ImportOutlined />, label: '数据引擎' },
  { key: '/accounting', icon: <AccountBookOutlined />, label: '账务处理' },
  { key: '/reports', icon: <FileSearchOutlined />, label: '查询报表' },
  { key: '/jobs', icon: <ScheduleOutlined />, label: '任务中心' },
];

function AppLayout() {
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout } = useSession();

  const onLogout = async () => {
    await logout();
    navigate('/login', { replace: true });
  };

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider theme="dark" width={208}>
        <div
          style={{
            height: 48,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
          }}
        >
          <Typography.Text strong style={{ color: '#fff', fontSize: 16 }}>
            FMP4 会计中台
          </Typography.Text>
        </div>
        <Menu
          theme="dark"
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
            background: '#fff',
            paddingInline: 24,
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            borderBottom: '1px solid #f0f0f0',
          }}
        >
          <Typography.Title level={5} style={{ margin: 0 }}>
            会计中台 · 一期（P0 核算能力闭环）
          </Typography.Title>
          <Space>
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
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  );
}

export default AppLayout;
