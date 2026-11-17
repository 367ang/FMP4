import { Card, Empty, Typography } from 'antd';

function MasterdataPage() {
  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        基础管理
      </Typography.Title>
      <Empty description="建设中" />
    </Card>
  );
}

export default MasterdataPage;
