import { useQuery } from '@tanstack/react-query';
import { Alert, Descriptions, Drawer, Skeleton, Space, Tag, Typography } from 'antd';

import { getBatchJobDetail } from '@/api/jobs';
import StatusTag from '@/components/StatusTag';
import { formatDateTime } from '../jobCenterUtils';

/**
 * 批次详情抽屉（P5-10）：批次头全量 + item 四态统计 + 最近一次运行记录与错误信息。
 * 只读穿透视图；重跑入口在列表行操作（ConfirmDangerModal 二次确认）。
 */
export interface BatchDetailDrawerProps {
  /** 批次 ID；null 时关闭 */
  batchId: number | null;
  onClose: () => void;
}

function BatchDetailDrawer({ batchId, onClose }: BatchDetailDrawerProps) {
  const detailQuery = useQuery({
    queryKey: ['batchJobDetail', batchId],
    queryFn: () => getBatchJobDetail(batchId as number),
    enabled: batchId != null,
  });
  const detail = detailQuery.data;

  // params 为 JSON 文本：可解析则缩进美化，原样兜底
  let prettyParams: string | null = null;
  if (detail?.params) {
    try {
      prettyParams = JSON.stringify(JSON.parse(detail.params), null, 2);
    } catch {
      prettyParams = detail.params;
    }
  }

  return (
    <Drawer open={batchId != null} onClose={onClose} title={batchId ? `批次详情 #${batchId}` : '批次详情'} width={420}>
      {detailQuery.isFetching && !detail ? (
        <Skeleton active />
      ) : detail ? (
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Descriptions size="small" column={1} bordered>
            <Descriptions.Item label="批次 ID">
              <Typography.Text code>#{detail.id}</Typography.Text>
            </Descriptions.Item>
            <Descriptions.Item label="任务类型">
              <Typography.Text code>{detail.jobType ?? '—'}</Typography.Text>
            </Descriptions.Item>
            <Descriptions.Item label="状态">
              <StatusTag status={detail.status ?? ''} />
            </Descriptions.Item>
            <Descriptions.Item label="重跑次数">{detail.retryCount ?? 0}</Descriptions.Item>
            <Descriptions.Item label="来源计划任务">
              {detail.scheduledJobId != null ? `#${detail.scheduledJobId}` : '手工发起'}
            </Descriptions.Item>
            <Descriptions.Item label="开始时间">{formatDateTime(detail.startedAt)}</Descriptions.Item>
            <Descriptions.Item label="完成时间">{formatDateTime(detail.finishedAt)}</Descriptions.Item>
            <Descriptions.Item label="创建时间">{formatDateTime(detail.createdAt)}</Descriptions.Item>
          </Descriptions>

          <div>
            <Typography.Text strong>item 统计</Typography.Text>
            <div style={{ marginTop: 4 }}>
              <Space size={4} wrap>
                <Tag>等待 {detail.itemStatistics?.pending ?? 0}</Tag>
                <Tag color="success">成功 {detail.itemStatistics?.succeeded ?? 0}</Tag>
                <Tag color="error">失败 {detail.itemStatistics?.failed ?? 0}</Tag>
                <Tag color="default">跳过 {detail.itemStatistics?.skipped ?? 0}</Tag>
              </Space>
            </div>
          </div>

          <div>
            <Typography.Text strong>批次参数</Typography.Text>
            <pre style={{ margin: '4px 0 0', whiteSpace: 'pre-wrap', fontSize: 12 }}>
              {prettyParams ?? '—'}
            </pre>
          </div>

          {detail.errorMessage ? (
            <Alert type="error" showIcon message="批次错误信息" description={
              <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
                {detail.errorMessage}
              </Typography.Paragraph>
            } />
          ) : null}

          {detail.latestRun ? (
            <Descriptions size="small" column={1} bordered title={<span style={{ fontSize: 13 }}>最近一次运行</span>}>
              <Descriptions.Item label="运行 ID">
                <Typography.Text code>#{detail.latestRun.id}</Typography.Text>
              </Descriptions.Item>
              <Descriptions.Item label="worker">
                <Typography.Text code>{detail.latestRun.workerId ?? '—'}</Typography.Text>
              </Descriptions.Item>
              <Descriptions.Item label="运行状态">
                <StatusTag status={detail.latestRun.status ?? ''} />
              </Descriptions.Item>
              <Descriptions.Item label="开始时间">{formatDateTime(detail.latestRun.startedAt)}</Descriptions.Item>
              <Descriptions.Item label="结束时间">{formatDateTime(detail.latestRun.finishedAt)}</Descriptions.Item>
            </Descriptions>
          ) : null}

          {detail.latestRun?.errorMessage ? (
            <Alert type="error" showIcon message="最近一次运行错误信息" description={
              <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
                {detail.latestRun.errorMessage}
              </Typography.Paragraph>
            } />
          ) : null}
        </Space>
      ) : null}
    </Drawer>
  );
}

export default BatchDetailDrawer;
