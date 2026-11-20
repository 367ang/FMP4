import { useQuery } from '@tanstack/react-query';
import { Alert, Descriptions, Drawer, Empty, Spin, Table, Typography } from 'antd';
import type { TableProps } from 'antd';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import StatusTag from '@/components/StatusTag';

/** 接收批次详情（与后端 IngestBatchResponse 一致，生成类型） */
type IngestBatch = components['schemas']['IngestBatchResponse'];

function fetchBatch(batchId: number): Promise<IngestBatch> {
  return httpClient.get<IngestBatch>(`/api/v1/ingestion/batches/${batchId}`);
}

function formatErrorDetail(detail: Record<string, unknown>): string {
  const fieldPath = typeof detail.fieldPath === 'string' && detail.fieldPath ? detail.fieldPath : '';
  const rule = typeof detail.rule === 'string' && detail.rule ? detail.rule : '';
  const message = typeof detail.message === 'string' ? detail.message : '';
  return [fieldPath, rule, message].filter(Boolean).join(' · ');
}

/**
 * 批次详情抽屉（ingestion 模块私有，P3-W4-09）：单批次完整明细——请求状态、错误摘要、
 * traceId、头验证明细与行级状态；REJECTED 行展开结构化 errorDetails
 * （recordIndex/fieldPath/rule/message，概要设计 §4.2「错误展示完整明细和 traceId」）。
 * 数据来自既有 `GET /api/v1/ingestion/batches/{batchId}`（OpenAPI 生成类型）。
 */
function BatchDetailDrawer({
  batchId,
  open,
  onClose,
}: {
  batchId?: number;
  open: boolean;
  onClose: () => void;
}) {
  const batchQuery = useQuery({
    queryKey: ['ingestBatch', batchId],
    queryFn: () => fetchBatch(batchId as number),
    enabled: open && batchId !== undefined,
  });

  const batch = batchQuery.data;

  const columns: TableProps<NonNullable<IngestBatch['lines']>[number]>['columns'] = [
    { title: '行序', dataIndex: 'lineNo', key: 'lineNo', width: 60 },
    { title: '业务单号', dataIndex: 'bizNo', key: 'bizNo', width: 160, ellipsis: true },
    {
      title: '业务唯一键',
      dataIndex: 'sourceRecordKey',
      key: 'sourceRecordKey',
      width: 200,
      ellipsis: true,
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      render: (value: string | undefined) => (value ? <StatusTag status={value} /> : '—'),
    },
    {
      title: '错误明细',
      key: 'errorDetails',
      render: (_, row) =>
        row.errorDetails && row.errorDetails.length > 0 ? (
          <ul style={{ margin: 0, paddingLeft: 16 }}>
            {row.errorDetails.map((detail, index) => (
              <li key={index}>
                <Typography.Text type="danger">{formatErrorDetail(detail)}</Typography.Text>
              </li>
            ))}
          </ul>
        ) : (
          (row.errorMessage ?? '—')
        ),
    },
  ];

  return (
    <Drawer
      title={batchId ? `批次详情 · #${batchId}` : '批次详情'}
      open={open}
      onClose={onClose}
      width={920}
      destroyOnHidden
    >
      {batchQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : batchQuery.isError ? (
        <Alert
          type="error"
          showIcon
          message="批次详情加载失败"
          description={(batchQuery.error as Error).message}
        />
      ) : !batch ? (
        <Empty description="暂无数据" />
      ) : (
        <>
          <Descriptions size="small" column={2} bordered>
            <Descriptions.Item label="批次 ID">{batch.batchId ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="请求状态">
              {batch.status ? <StatusTag status={batch.status} /> : '—'}
            </Descriptions.Item>
            <Descriptions.Item label="接口编码">{batch.interfaceCode ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="来源系统">{batch.sourceSystem ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="错误摘要" span={2}>
              {batch.errorMessage ?? '—'}
            </Descriptions.Item>
            <Descriptions.Item label="traceId" span={2}>
              <Typography.Text copyable={{ text: batch.traceId ?? '' }} data-testid="batch-trace-id">
                {batch.traceId || '—'}
              </Typography.Text>
            </Descriptions.Item>
          </Descriptions>

          {/* 头验证明细（头 REJECTED 时非空，recordIndex=0） */}
          {batch.headerErrorDetails && batch.headerErrorDetails.length > 0 && (
            <>
              <Typography.Title level={5}>头验证明细</Typography.Title>
              <ul style={{ margin: 0, paddingLeft: 16 }}>
                {batch.headerErrorDetails.map((detail, index) => (
                  <li key={index}>
                    <Typography.Text type="danger">{formatErrorDetail(detail)}</Typography.Text>
                  </li>
                ))}
              </ul>
            </>
          )}

          <Typography.Title level={5}>行级状态</Typography.Title>
          <Table
            rowKey={(row) => row.lineId ?? row.lineNo ?? ''}
            columns={columns}
            dataSource={batch.lines ?? []}
            pagination={false}
            size="small"
            locale={{ emptyText: <Empty description="无落库行" /> }}
          />
        </>
      )}
    </Drawer>
  );
}

export default BatchDetailDrawer;
