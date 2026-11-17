import { Card, Empty, Typography } from 'antd';

function AccountingPage() {
  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>账务处理</Typography.Title>
      <Empty description="建设中" />
    </Card>
  );
}

export default AccountingPage;
