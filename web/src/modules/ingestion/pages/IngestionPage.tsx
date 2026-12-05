import { Empty } from 'antd';

import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

function IngestionPage() {
  return (
    <PageShell title="数据引擎" description="接口定义、数据规则、导入数据查看。">
      <Panel padded>
        <Empty description="建设中" />
      </Panel>
    </PageShell>
  );
}

export default IngestionPage;
