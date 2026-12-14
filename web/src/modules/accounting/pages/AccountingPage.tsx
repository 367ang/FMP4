import { Empty } from 'antd';

import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

function AccountingPage() {
  return (
    <PageShell title="账务处理" description="事件账务、手工凭证、凭证查询。">
      <Panel padded>
        <Empty description="建设中" />
      </Panel>
    </PageShell>
  );
}

export default AccountingPage;
