import { Card, Typography } from 'antd';

function HomePage() {
  return (
    <Card>
      <Typography.Title level={4}>首页</Typography.Title>
      <Typography.Paragraph>
        欢迎使用 FMP4 会计中台。平台骨架搭建中，请从左侧菜单进入各能力域。
      </Typography.Paragraph>
    </Card>
  );
}

export default HomePage;
