import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Collapse, Drawer, Empty, Space, Spin, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';
import dayjs from 'dayjs';
import { useEffect, useState } from 'react';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema';

/** 版本历史支持的配置类型（与 rule_release.config_type 一致；event_source/accounting_event 走专用快照端点） */
export type ReleaseConfigType = 'filter_group' | 'mapping_def' | 'event_source' | 'accounting_event';

/** 发布快照行类型（契约 ReleaseResponse，schema.d.ts 生成） */
type ReleaseRow = components['schemas']['ReleaseResponse'];

interface ReleaseHistoryDrawerProps {
  /** 配置线类型：filter_group/mapping_def/event_source */
  configType: ReleaseConfigType;
  /** 配置对象业务主键；未定义时不发起查询 */
  configId?: number;
  /** 配置对象展示名（如「编码 名称」），用于抽屉标题 */
  configLabel?: string;
  open: boolean;
  onClose: () => void;
}

function fetchReleases(configType: ReleaseConfigType, configId: number): Promise<ReleaseRow[]> {
  if (configType === 'event_source' || configType === 'accounting_event') {
    // 事件来源/会计事件专用快照端点（GET .../releases，version_no 倒序）
    const prefix = configType === 'event_source' ? 'event-sources' : 'accounting-events';
    return httpClient.get<ReleaseRow[]>(`/api/v1/${prefix}/${configId}/releases`);
  }
  return httpClient.get<ReleaseRow[]>('/api/v1/releases', {
    query: { configType, configId },
  });
}

/** 有效期统一 [effectiveFrom, effectiveTo)，空失效日表示长期有效（概要设计 §5.2） */
function periodText(row: ReleaseRow): string {
  const from = row.effectiveFrom ?? '—';
  const to = row.effectiveTo ? `, ${row.effectiveTo})` : ', ∞)';
  return `[${from}${to}`;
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
 * 版本历史抽屉（规则域私有组件）：展示某配置线全部 rule_release 快照
 * （version_no 倒序，首项即最新冻结快照 = 当前生效版本），点击条目查看只读 content_json。
 */
function ReleaseHistoryDrawer({ configType, configId, configLabel, open, onClose }: ReleaseHistoryDrawerProps) {
  const [selectedId, setSelectedId] = useState<number | null>(null);

  const releasesQuery = useQuery({
    queryKey: ['releases', configType, configId],
    queryFn: () => fetchReleases(configType, configId as number),
    enabled: open && configId !== undefined,
  });

  // 切换配置线时清除选中条目，避免展示上一条配置线的 JSON
  useEffect(() => {
    setSelectedId(null);
  }, [configType, configId]);

  const rows = releasesQuery.data ?? [];
  const selected = rows.find((row) => row.releaseId === selectedId) ?? null;

  const handleClose = () => {
    setSelectedId(null);
    onClose();
  };

  const columns: TableProps<ReleaseRow>['columns'] = [
    {
      title: '版本',
      key: 'version',
      width: 130,
      render: (_, row) => (
        <Space size={4}>
          <Typography.Text strong>v{row.versionNo ?? '—'}</Typography.Text>
          {row.releaseId === rows[0]?.releaseId && <Tag color="blue">当前版本</Tag>}
        </Space>
      ),
    },
    {
      title: '内容哈希',
      dataIndex: 'contentHash',
      key: 'contentHash',
      width: 240,
      ellipsis: true,
      render: (value: string | undefined) => (
        <Typography.Text copyable={{ text: value ?? '' }} style={{ maxWidth: 200 }}>
          {value ?? '—'}
        </Typography.Text>
      ),
    },
    { title: '操作人', dataIndex: 'operator', key: 'operator', width: 100 },
    { title: '创建时间', key: 'createdAt', width: 170, render: (_, row) => formatCreatedAt(row.createdAt) },
    { title: '有效期', key: 'period', width: 210, render: (_, row) => periodText(row) },
    {
      title: '操作',
      key: 'actions',
      width: 80,
      render: (_, row) => (
        <Button
          type="link"
          size="small"
          onClick={(event) => {
            event.stopPropagation();
            setSelectedId(row.releaseId ?? null);
          }}
        >
          查看
        </Button>
      ),
    },
  ];

  return (
    <Drawer
      title={configLabel ? `版本历史 · ${configLabel}` : '版本历史'}
      open={open}
      onClose={handleClose}
      width={960}
    >
      {releasesQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : releasesQuery.isError ? (
        <Alert
          type="error"
          showIcon
          message="版本历史加载失败"
          description={(releasesQuery.error as Error).message}
        />
      ) : (
        <>
          <Table<ReleaseRow>
            rowKey={(row) => row.releaseId ?? ''}
            columns={columns}
            dataSource={rows}
            pagination={false}
            size="small"
            locale={{ emptyText: <Empty description="暂无版本快照" /> }}
            onRow={(row) => ({
              onClick: () => setSelectedId(row.releaseId ?? null),
              style: { cursor: 'pointer' },
            })}
          />
          {selected && (
            <Collapse
              key={selected.releaseId}
              defaultActiveKey={['content']}
              style={{ marginTop: 16 }}
              items={[
                {
                  key: 'content',
                  label: `内容快照 · v${selected.versionNo ?? '—'}（只读）`,
                  children: (
                    <pre data-testid="release-content-json" style={{ margin: 0, maxHeight: 420, overflow: 'auto' }}>
                      {prettyJson(selected.contentJson)}
                    </pre>
                  ),
                },
              ]}
            />
          )}
        </>
      )}
    </Drawer>
  );
}

export default ReleaseHistoryDrawer;
