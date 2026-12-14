import { LockOutlined, UserOutlined } from '@ant-design/icons';
import { Button, Form, Input, Typography, message } from 'antd';
import { useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

import { useSession } from '@/app/session/session-context';

interface LoginFormValues {
  username: string;
  password: string;
}

/**
 * 登录页（P1-03-b）。
 *
 * 视觉：reference.html 的面板语言（.fmp4-login-panel）——无 Card 阴影、1px 边框、
 * 28px 品牌 mark、32px 表单控件、主按钮走 --btn-bg。
 *
 * 登录成功后回到来源路由（RequireAuth 传入 {@code location.state.from}），
 * 否则回首页。
 */
export default function LoginPage() {
  const { login } = useSession();
  const navigate = useNavigate();
  const location = useLocation();
  const [submitting, setSubmitting] = useState(false);
  const [messageApi, contextHolder] = message.useMessage();

  const from = (location.state as { from?: string } | null)?.from ?? '/';

  const onFinish = async (values: LoginFormValues) => {
    setSubmitting(true);
    try {
      await login(values.username, values.password);
      messageApi.success('登录成功');
      navigate(from, { replace: true });
    } catch (e) {
      const msg = e instanceof Error ? e.message : '登录失败';
      messageApi.error(msg);
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="fmp4-login">
      {contextHolder}
      <div className="fmp4-login-panel">
        <div className="fmp4-login-brand">
          <span className="fmp4-brand-mark">F4</span>
          <div>
            <div className="fmp4-login-title">FMP4 会计中台</div>
            <div className="fmp4-login-sub">业务数据 → 会计凭证 → 汇总账表</div>
          </div>
        </div>
        <Form<LoginFormValues> layout="vertical" onFinish={onFinish} requiredMark={false}>
          <Form.Item
            name="username"
            label="用户名"
            rules={[{ required: true, message: '请输入用户名' }]}
          >
            <Input prefix={<UserOutlined />} placeholder="admin / viewer" autoFocus />
          </Form.Item>
          <Form.Item
            name="password"
            label="密码"
            rules={[{ required: true, message: '请输入密码' }]}
          >
            <Input.Password prefix={<LockOutlined />} placeholder="请输入密码" />
          </Form.Item>
          <Form.Item style={{ marginBottom: 0 }}>
            <Button type="primary" htmlType="submit" block loading={submitting} size="large">
              登录
            </Button>
          </Form.Item>
        </Form>
        <Typography.Paragraph type="secondary" style={{ fontSize: 12, margin: '16px 0 0' }}>
          一期单组织、单账套；登录后按角色进入对应菜单。
        </Typography.Paragraph>
      </div>
    </div>
  );
}
