import { useQuery } from '@tanstack/react-query';
import { Descriptions, Drawer, Spin, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';

import { httpClient } from '@/api/client';
import StatusTag from '@/components/StatusTag';

/**
 * 事件账务记录抽屉（P4·12FE）：记录全量（三态/remark 完整/批次）+ 处理历史（accounting_attempt
 * append-only，完整 remark 定位失败）+ 原单穿透至接口行 + 批次运行态（GET /batch-jobs/{id} 组合）。
 */
type RecordMap = Record<string, unknown>;

function mapStr(map: Record<string, unknown> | undefined, key: string): string {
  return map?.[key] == null ? '—' : String(map[key]);
}

function EventRecordDrawer({
  eventId,
  recordId,
  onClose,
}: {
  eventId?: number;
  recordId?: number;
  onClose: () => void;
}) {
  const detailQuery = useQuery({
    queryKey: ['eventRecordDetail', eventId, recordId, 'event-accounting'],
    queryFn: () =>
      httpClient.get<RecordMap>(`/api/v1/accounting-events/${eventId}/records/${recordId}`),
    enabled: eventId != null && recordId != null,
  });

  const detail = detailQuery.data;
  const record = (detail?.record ?? undefined) as RecordMap | undefined;
  const attempts = (detail?.attempts ?? undefined) as RecordMap[] | undefined;
  const sourceLine = (detail?.sourceLine ?? undefined) as RecordMap | undefined;
  const batchId = record?.batch_id == null ? undefined : Number(record.batch_id);

  // 批次运行态：batch_job（BatchRuntime status）与会计批次组合的最小可查项
  const batchQuery = useQuery({
    queryKey: ['batchJob', batchId, 'event-accounting'],
    queryFn: () => httpClient.get<RecordMap>(`/api/v1/batch-jobs/${batchId}`),
    enabled: batchId != null,
  });

  const attemptColumns: TableProps<RecordMap>['columns'] = [
    { title: '批次', dataIndex: 'batch_id', key: 'batch_id', width: 90 },
    { title: '状态', dataIndex: 'status', key: 'status', width: 110, render: (v: string) => <StatusTag status={v} /> },
    {
      title: '凭证',
      dataIndex: 'voucher_id',
      key: 'voucher_id',
      width: 100,
      render: (v: unknown) => (v == null ? '—' : `#${String(v)}`),
    },
    { title: '时间', dataIndex: 'created_at', key: 'created_at', width: 180 },
    {
      title: 'remark（完整）',
      dataIndex: 'remark',
      key: 'remark',
      render: (v: unknown) => (
        <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
          {v == null ? '—' : String(v)}
        </Typography.Paragraph>
      ),
    },
  ];

  return (
    <Drawer
      title={record ? `记录详情 · ${mapStr(record, 'biz_no')}` : '记录详情'}
      open={recordId != null}
      onClose={onClose}
      width={860}
      destroyOnHidden
    >
      <Spin spinning={detailQuery.isLoading}>
        {record && (
          <>
            <Descriptions
              size="small"
              column={3}
              bordered
              items={[
                { key: 'biz', label: '业务单号', children: mapStr(record, 'biz_no') },
                { key: 'date', label: '会计日期', children: mapStr(record, 'accounting_date') },
                {
                  key: 'status',
                  label: '账务状态',
                  children: <StatusTag status={mapStr(record, 'accounting_status')} />,
                },
                {
                  key: 'reversal',
                  label: '冲销状态',
                  children: <StatusTag status={mapStr(record, 'reversal_status')} kind="reversal" />,
                },
                {
                  key: 'batch',
                  label: '执行批次',
                  children:
                    batchId == null ? (
                      '—'
                    ) : (
                      <Space2 batchStatus={batchQuery.data ? String(batchQuery.data.status) : undefined} batchId={batchId} />
                    ),
                },
                { key: 'source', label: '来源行', children: sourceLine && Object.keys(sourceLine).length > 0 ? `#${mapStr(sourceLine, 'source_line_id')}` : '—' },
              ]}
            />
            <Typography.Title level={5} style={{ margin: '16px 0 8px', fontSize: 14 }}>
              remark（完整）
            </Typography.Title>
            <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', marginBottom: 16 }}>
              {mapStr(record, 'remark')}
            </Typography.Paragraph>
          </>
        )}
        {sourceLine && Object.keys(sourceLine).length > 0 && (
          <>
            <Typography.Title level={5} style={{ margin: '0 0 8px', fontSize: 14 }}>
              原单穿透 · 接口行
            </Typography.Title>
            <Descriptions
              size="small"
              column={4}
              bordered
              style={{ marginBottom: 16 }}
              items={[
                { key: 'code', label: '接口编码', children: mapStr(sourceLine, 'interface_code') },
                { key: 'line', label: '行号', children: mapStr(sourceLine, 'line_no') },
                { key: 'biz', label: '业务单号', children: mapStr(sourceLine, 'line_biz_no') },
                { key: 'status', label: '行状态', children: <StatusTag status={mapStr(sourceLine, 'line_status')} /> },
              ]}
            />
          </>
        )}
        <Typography.Title level={5} style={{ margin: '0 0 8px', fontSize: 14 }}>
          处理历史（accounting_attempt，append-only）
        </Typography.Title>
        <Table<RecordMap>
          size="small"
          rowKey={(row) => String(row.id)}
          columns={attemptColumns}
          dataSource={attempts ?? []}
          loading={attempts === undefined}
          pagination={false}
          locale={{ emptyText: '暂无处理历史' }}
        />
      </Spin>
    </Drawer>
  );
}

/** 批次运行态展示（批次 ID + BatchRuntime status） */
function Space2({ batchId, batchStatus }: { batchId: number; batchStatus?: string }) {
  return (
    <span>
      #{batchId}
      {batchStatus && (
        <Tag style={{ marginLeft: 6, borderRadius: 999 }} color={batchStatus === 'SUCCEEDED' ? 'success' : batchStatus === 'FAILED' ? 'error' : 'processing'}>
          {batchStatus}
        </Tag>
      )}
    </span>
  );
}

export default EventRecordDrawer;
