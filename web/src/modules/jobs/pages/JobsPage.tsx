import { Card, Empty, Typography } from 'antd';

function JobsPage() {
  return (
    <Card>
      <Typography.Title level={4} style={{ fontSize: 20, fontWeight: 600, marginBottom: 16 }}>任务中心</Typography.Title>
      <Empty description="建设中" />
    </Card>
  );
}

export default JobsPage;
