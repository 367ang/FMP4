import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { Alert, Descriptions, Drawer, Select, Skeleton, Space, Table, Tag, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useState } from 'react';

import { getAccountingBatchDetail } from '@/api/accountingBatches';
import { getBatchJobDetail, pageBatchJobItems, type BatchItemRow } from '@/api/jobs';
import StatusTag from '@/components/StatusTag';
import { STATUS_DICTIONARY } from '@/components/StatusTag/statusDictionary';
import ServerPagination from '@/components/server-list/ServerPagination';
import { formatDateTime } from '../jobCenterUtils';

/**
 * 批次详情抽屉（P5-10）：批次头全量 + item 四态统计 + 最近一次运行记录与错误信息
 * + 逐条结果表（工单 09b：服务端分页、状态筛选、resultMessage 完整展示，P4 规格
 * 「逐条失败原因在批次查询中可见」）。只读穿透视图；重跑入口在列表行操作（ConfirmDangerModal 二次确认）。
 *
 * 账务生成批（P5-11 / ADR-0009）：jobType 为 ACCOUNTING_GENERATION 时追加请求
 * GET /api/v1/accounting-batches/{id}（accounting_batch 自身字段），展示日期窗口、
 * 解析后的会计日期范围、release_id 与版本来源（计划/手动，按 batch-jobs 详情的
 * scheduledJobId 判定；其它类型不请求该端点）。
 */
export interface BatchDetailDrawerProps {
  /** 批次 ID；null 时关闭 */
  batchId: number | null;
  onClose: () => void;
}

/** 明细状态筛选候选（文案取 StatusTag 字典） */
const ITEM_STATUS_OPTIONS = ['PENDING', 'SUCCEEDED', 'FAILED', 'SKIPPED'].map((code) => ({
  value: code,
  label: STATUS_DICTIONARY[code]?.label ?? code,
}));

/** 逐条结果表（服务端分页 + 状态筛选；状态在组件内自持，随批次切换重置） */
function BatchItemsTable({ batchId }: { batchId: number }) {
  const [page, setPage] = useState(1);
  const [pageSize, setPageSize] = useState(10);
  const [status, setStatus] = useState<string | undefined>(undefined);

  const itemsQuery = useQuery({
    queryKey: ['batchJobItems', batchId, status, page, pageSize],
    queryFn: () => pageBatchJobItems(batchId, { status, page, pageSize }),
    placeholderData: keepPreviousData,
  });

  const columns: TableProps<BatchItemRow>['columns'] = [
    {
      title: '明细键',
      dataIndex: 'itemKey',
      key: 'itemKey',
      width: 180,
      render: (v: string | undefined) => <Typography.Text code>{v ?? '—'}</Typography.Text>,
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 90,
      render: (v: string | undefined) => <StatusTag status={v ?? ''} />,
    },
    {
      title: '处理结果',
      dataIndex: 'resultMessage',
      key: 'resultMessage',
      // 失败原因完整展示（不省略）；空值占位
      render: (v: string | null | undefined) =>
        v ? (
          <Typography.Text style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-all' }}>{v}</Typography.Text>
        ) : (
          '—'
        ),
    },
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 130,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      key: 'updatedAt',
      width: 130,
      render: (v: string | null | undefined) => formatDateTime(v),
    },
  ];

  return (
    <div>
      <Space style={{ marginBottom: 8 }} size={8}>
        <Typography.Text strong>逐条结果</Typography.Text>
        <Select
          allowClear
          placeholder="明细状态"
          style={{ width: 130 }}
          size="small"
          value={status ?? undefined}
          options={ITEM_STATUS_OPTIONS}
          onChange={(value) => {
            setStatus(value ?? undefined);
            setPage(1);
          }}
          aria-label="明细状态筛选"
        />
      </Space>
      <Table<BatchItemRow>
        size="small"
        rowKey={(_, index) => String(index)}
        columns={columns}
        dataSource={itemsQuery.data?.list ?? []}
        loading={itemsQuery.isFetching}
        pagination={false}
        locale={{ emptyText: '暂无明细' }}
      />
      <ServerPagination
        page={page}
        pageSize={pageSize}
        total={itemsQuery.data?.total ?? 0}
        onChange={(nextPage, nextPageSize) => {
          setPage(nextPage);
          setPageSize(nextPageSize);
        }}
      />
    </div>
  );
}

function BatchDetailDrawer({ batchId, onClose }: BatchDetailDrawerProps) {
  const detailQuery = useQuery({
    queryKey: ['batchJobDetail', batchId],
    queryFn: () => getBatchJobDetail(batchId as number),
    enabled: batchId != null,
  });
  const detail = detailQuery.data;
  const isAccountingBatch = detail?.jobType === 'ACCOUNTING_GENERATION';

  // 账务生成批的业务扩展信息（日期窗口/固定版本）；非会计类型不请求
  const accountingQuery = useQuery({
    queryKey: ['accountingBatchDetail', batchId],
    queryFn: () => getAccountingBatchDetail(batchId as number),
    enabled: batchId != null && isAccountingBatch,
  });
  const accounting = accountingQuery.data;
  /** 版本来源：计划（来源计划任务非空）/手动（手工发起） */
  const versionSource = detail?.scheduledJobId != null ? '计划' : '手动';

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
          {/* §8.9 详情抽屉：批次头 8 个字段 ≥8，两列 Descriptions，禁止一条线排到底 */}
          <Descriptions size="small" column={2} bordered>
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

          {isAccountingBatch ? (
            <div>
              <Typography.Text strong>账务生成批次</Typography.Text>
              <Descriptions size="small" column={1} bordered style={{ marginTop: 4 }}>
                <Descriptions.Item label="日期窗口">
                  {accounting?.dateWindow ?? '—'}
                </Descriptions.Item>
                <Descriptions.Item label="会计日期范围">
                  {accounting
                    ? `${accounting.accountingDateFrom ?? '—'} ~ ${accounting.accountingDateTo ?? '—'}`
                    : '—'}
                </Descriptions.Item>
                <Descriptions.Item label="会计事件">
                  {accounting?.accountingEventId != null ? (
                    <Typography.Text code>#{accounting.accountingEventId}</Typography.Text>
                  ) : (
                    '—'
                  )}
                </Descriptions.Item>
                <Descriptions.Item label="固定版本 release_id">
                  {accounting?.releaseId != null ? (
                    <Typography.Text code>#{accounting.releaseId}</Typography.Text>
                  ) : (
                    '—'
                  )}
                </Descriptions.Item>
                <Descriptions.Item label="版本来源">
                  <Tag color={detail?.scheduledJobId != null ? 'blue' : 'default'}>{versionSource}</Tag>
                </Descriptions.Item>
              </Descriptions>
            </div>
          ) : null}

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

          {/* 逐条结果（工单 09b）：key 随批次重置内部分页/筛选状态 */}
          {batchId != null ? <BatchItemsTable key={batchId} batchId={batchId} /> : null}
        </Space>
      ) : null}
    </Drawer>
  );
}

export default BatchDetailDrawer;
