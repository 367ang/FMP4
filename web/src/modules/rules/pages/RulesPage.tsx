import { Empty } from 'antd';

import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

function RulesPage() {
  return (
    <PageShell title="会计引擎" description="事件来源、会计事件、分类与分录规则、条件组与映射定义。">
      <Panel padded>
        <Empty description="建设中" />
      </Panel>
    </PageShell>
  );
}

export default RulesPage;
