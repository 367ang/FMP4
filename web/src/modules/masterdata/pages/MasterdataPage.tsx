import { Empty } from 'antd';

import PageShell from '@/components/PageShell';
import Panel from '@/components/Panel';

function MasterdataPage() {
  return (
    <PageShell title="基础管理" description="科目、值集、凭证表等基础主数据。">
      <Panel padded>
        <Empty description="建设中" />
      </Panel>
    </PageShell>
  );
}

export default MasterdataPage;
