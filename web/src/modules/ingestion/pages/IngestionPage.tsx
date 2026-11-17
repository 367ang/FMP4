import { Card, Empty, Typography } from 'antd';

function IngestionPage() {
  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>数据引擎</Typography.Title>
      <Empty description="建设中" />
    </Card>
  );
}

export default IngestionPage;
