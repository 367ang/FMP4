import { Card, Empty, Typography } from 'antd';

function JobsPage() {
  return (
    <Card>
      <Typography.Title level={4}>任务中心</Typography.Title>
      <Empty description="建设中" />
    </Card>
  );
}

export default JobsPage;
