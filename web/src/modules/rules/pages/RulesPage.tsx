import { Card, Empty, Typography } from 'antd';

function RulesPage() {
  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>
        会计引擎
      </Typography.Title>
      <Empty description="建设中" />
    </Card>
  );
}

export default RulesPage;
