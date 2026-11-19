import { useQuery } from '@tanstack/react-query';
import { Alert, Collapse, Drawer, Empty, Spin, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema';

/** 数据规则发布版本行（与后端 DataRuleVersionResponse 一致，生成类型） */
type DataRuleVersionRow = components['schemas']['DataRuleVersionResponse'];

function fetchVersions(dataRuleId: number): Promise<DataRuleVersionRow[]> {
  return httpClient.get<DataRuleVersionRow[]>(`/api/v1/data-rules/${dataRuleId}/versions`);
}

function formatCreatedAt(value?: string): string {
  return value ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : '—';
}

/** content_json 格式化展示（只读）；无法解析时退回原文 */
function prettyJson(text?: string): string {
  if (!text) return '';
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch {
    return text;
  }
}

/**
 * 数据规则发布版本历史抽屉（ingestion 模块私有）：展示某数据规则全部 rule_release
 * 发布快照（config_type='data_rule'，version_no 倒序，首项即当前生效版本，不可变），
 * 点击条目查看只读内容/依赖快照。
 */
function DataRuleVersionDrawer({
  dataRuleId,
  dataRuleLabel,
  open,
  onClose,
}: {
  dataRuleId?: number;
  dataRuleLabel?: string;
  open: boolean;
  onClose: () => void;
}) {
  const versionsQuery = useQuery({
    queryKey: ['dataRuleVersions', dataRuleId],
    queryFn: () => fetchVersions(dataRuleId as number),
    enabled: open && dataRuleId !== undefined,
  });

  const rows = versionsQuery.data ?? [];

  const columns: TableProps<DataRuleVersionRow>['columns'] = [
    {
      title: '版本',
      key: 'version',
      width: 110,
      render: (_, row) => (
        <SpaceInline label={`v${row.versionNo ?? '—'}`} latest={row.versionNo === rows[0]?.versionNo} />
      ),
    },
    {
      title: '内容哈希',
      dataIndex: 'contentHash',
      key: 'contentHash',
      width: 260,
      ellipsis: true,
      render: (value: string | undefined) => (
        <Typography.Text copyable={{ text: value ?? '' }} style={{ maxWidth: 220 }}>
          {value ?? '—'}
        </Typography.Text>
      ),
    },
    { title: '操作人', dataIndex: 'operator', key: 'operator', width: 100 },
    { title: '发布时间', key: 'createdAt', width: 170, render: (_, row) => formatCreatedAt(row.createdAt) },
  ];

  return (
    <Drawer
      title={dataRuleLabel ? `发布版本 · ${dataRuleLabel}` : '发布版本'}
      open={open}
      onClose={onClose}
      width={860}
    >
      {versionsQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : versionsQuery.isError ? (
        <Alert
          type="error"
          showIcon
          message="版本历史加载失败"
          description={(versionsQuery.error as Error).message}
        />
      ) : (
        <>
          <Table<DataRuleVersionRow>
            rowKey={(row) => row.id ?? row.versionNo ?? ''}
            columns={columns}
            dataSource={rows}
            pagination={false}
            size="small"
            locale={{ emptyText: <Empty description="暂无发布版本（数据规则尚未发布）" /> }}
          />
          {rows.length > 0 && (
            <Collapse
              defaultActiveKey={rows[0]?.id != null ? [String(rows[0].id)] : []}
              style={{ marginTop: 16 }}
              items={rows.map((row) => ({
                key: String(row.id ?? row.versionNo),
                label: `内容快照 · v${row.versionNo ?? '—'}（只读）`,
                children: (
                  <>
                    <pre data-testid="data-rule-version-content-json" style={{ margin: 0, maxHeight: 300, overflow: 'auto' }}>
                      {prettyJson(row.contentJson)}
                    </pre>
                    <Typography.Paragraph type="secondary" style={{ marginTop: 8, marginBottom: 0 }}>
                      依赖版本快照：
                    </Typography.Paragraph>
                    <pre data-testid="data-rule-version-dependency-json" style={{ margin: 0, maxHeight: 300, overflow: 'auto' }}>
                      {prettyJson(row.dependencyJson)}
                    </pre>
                  </>
                ),
              }))}
            />
          )}
        </>
      )}
    </Drawer>
  );
}

/** 版本号 + 最新版本标记（小内联组件，避免占用表格列） */
function SpaceInline({ label, latest }: { label: string; latest: boolean }) {
  return (
    <span>
      <Typography.Text strong>{label}</Typography.Text>
      {latest && <Tag color="blue" style={{ marginLeft: 4 }}>当前版本</Tag>}
    </span>
  );
}

export default DataRuleVersionDrawer;
