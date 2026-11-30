import { useQuery } from '@tanstack/react-query';
import { Descriptions, Drawer, Spin, Table, Tag, Tooltip, Typography } from 'antd';
import type { TableProps } from 'antd';

import { getBatchJobDetail } from '@/api/jobs';
import {
  getPeriodCloseCheck,
  getPeriodCloseCheckItems,
  type PeriodCloseCheckItem,
} from '@/api/periodClose';
import StatusTag from '@/components/StatusTag';
import { STATUS_DICTIONARY } from '@/components/StatusTag/statusDictionary';

/**
 * 关账检查详情抽屉（工单 14）：运行全量 + 不可变检查快照摘要 + 六项检查结果表
 * （类型/状态/计数/异常摘要）+ 批次号与批次状态（reporting 不读 batch_job——批次状态
 * 经 job 模块既有批次详情端点组合，运行未到终态时 2s 轮询，终态即停）。
 *
 * 状态渲染口径（§7 状态字典）：阻断异常红色（check:EXCEPTION）、提示项中性灰
 * （advisory > 0 的 PASSED 行）、通过绿色；借贷不平/回滚投影两类标注
 * 「正常不出现，出现即 S1」。
 */

/** 六类检查类型中文文案（含归期/口径提示） */
const CHECK_TYPE_LABELS: Record<string, string> = {
  UNREVIEWED_VOUCHERS: '未复核手工凭证',
  UNBALANCED_VOUCHERS: '借贷不平凭证',
  ROLLBACK_PROJECTION_MISMATCH: '回滚投影不一致',
  GENERATED_ERROR_RECORDS: '生成失败记录',
  INTERFACE_FAILED_LINES: '接口失败行',
  UNGENERATED_RECORDS: '未生成记录（提示项）',
};

/** 账务一致性类（数据库触发器兜底下正常不出现，出现即 S1；工单 14 页面验收） */
const S1_NOTICE_TYPES = new Set(['UNBALANCED_VOUCHERS', 'ROLLBACK_PROJECTION_MISMATCH']);

function checkTypeLabel(type: string): string {
  return CHECK_TYPE_LABELS[type] ?? type;
}

/** 逐项状态渲染：EXCEPTION 红；PASSED 且命中提示项灰（提示项不计入异常、不阻断通过） */
function ItemStatusCell({ item }: { item: PeriodCloseCheckItem }) {
  if (item.status === 'EXCEPTION') {
    return <StatusTag status="check:EXCEPTION" />;
  }
  if (item.status === 'PASSED' && (item.advisory ?? 0) > 0) {
    return <Tag>提示 {item.advisory}</Tag>;
  }
  if (item.status === 'PASSED') {
    return <StatusTag status="check:PASSED" />;
  }
  return <StatusTag status={item.status ?? ''} />;
}

function formatDuration(startedAt: string | null | undefined, finishedAt: string | null | undefined): string {
  if (!startedAt || !finishedAt) return '—';
  const ms = new Date(finishedAt).getTime() - new Date(startedAt).getTime();
  if (!Number.isFinite(ms) || ms < 0) return '—';
  return ms < 1000 ? '<1 秒' : `${Math.round(ms / 1000)} 秒`;
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '—';
  return new Date(value).toLocaleString('zh-CN', { hour12: false });
}

interface ItemRow extends PeriodCloseCheckItem {
  key: string;
}

function PeriodCloseDetailDrawer({ runId, onClose }: { runId: number | null; onClose: () => void }) {
  const detailQuery = useQuery({
    queryKey: ['periodCloseCheckDetail', runId],
    queryFn: () => getPeriodCloseCheck(runId as number),
    enabled: runId !== null,
  });
  const itemsQuery = useQuery({
    queryKey: ['periodCloseCheckItems', runId],
    queryFn: () => getPeriodCloseCheckItems(runId as number),
    enabled: runId !== null,
  });

  const detail = detailQuery.data;
  // 批次状态（前端组合，reporting 不读 batch_job）：批次号存在即查询展示；
  // 运行未到终态时 2s 轮询批次进度，终态即停
  const runPending = detail?.status === 'PENDING' || detail?.status === 'RUNNING';
  const batchQuery = useQuery({
    queryKey: ['periodCloseCheckBatch', detail?.batchId],
    queryFn: () => getBatchJobDetail(detail?.batchId as number),
    enabled: detail?.batchId != null,
    refetchInterval: runPending ? 2000 : false,
  });

  const itemRows: ItemRow[] = (itemsQuery.data ?? []).map((item) => ({ ...item, key: item.checkType ?? '' }));

  const itemColumns: TableProps<ItemRow>['columns'] = [
    {
      title: '检查类型',
      dataIndex: 'checkType',
      key: 'checkType',
      width: 200,
      render: (v: string | undefined) => (
        <span>
          {checkTypeLabel(v ?? '')}
          {v && S1_NOTICE_TYPES.has(v) ? (
            <Typography.Text type="secondary" style={{ marginLeft: 6, fontSize: 12 }}>
              （正常不出现，出现即 S1）
            </Typography.Text>
          ) : null}
        </span>
      ),
    },
    { title: '状态', key: 'status', width: 110, render: (_, row) => <ItemStatusCell item={row} /> },
    { title: '扫描对象', dataIndex: 'total', key: 'total', width: 90, align: 'right' },
    { title: '通过', dataIndex: 'passed', key: 'passed', width: 80, align: 'right' },
    {
      title: '异常',
      dataIndex: 'exception',
      key: 'exception',
      width: 80,
      align: 'right',
      render: (v: number | undefined) =>
        v && v > 0 ? <Typography.Text type="danger">{v}</Typography.Text> : v ?? 0,
    },
    {
      // 提示项命中数：提示项不计入异常、不阻断通过（GLOSSARY「提示项」），中性灰表达
      title: '提示',
      dataIndex: 'advisory',
      key: 'advisory',
      width: 80,
      align: 'right',
      render: (v: number | undefined) =>
        v && v > 0 ? <Typography.Text type="secondary">{v}</Typography.Text> : v ?? 0,
    },
    {
      title: '异常摘要',
      dataIndex: 'resultMessage',
      key: 'resultMessage',
      ellipsis: { showTitle: false },
      render: (v: string | null | undefined) =>
        v ? (
          <Tooltip title={v}>
            <Typography.Text>{v}</Typography.Text>
          </Tooltip>
        ) : (
          '—'
        ),
    },
  ];

  return (
    <Drawer title="关账检查详情" width={860} open={runId !== null} onClose={onClose} destroyOnHidden>
      {detail ? (
        <>
          <Descriptions
            size="small"
            column={2}
            bordered
            items={[
              { key: 'period', label: '检查期间', children: detail.period ?? '—' },
              { key: 'status', label: '检查结论', children: <StatusTag status={detail.status ?? ''} /> },
              {
                key: 'batch',
                label: '批次号',
                children: (
                  <span>
                    <Typography.Text code>#{detail.batchId ?? '—'}</Typography.Text>
                    {runPending ? (
                      <span style={{ marginLeft: 8 }}>
                        <Spin size="small" style={{ marginRight: 6 }} />
                        批次进行中
                        {batchQuery.data?.status ? `（${STATUS_DICTIONARY[batchQuery.data.status]?.label ?? batchQuery.data.status}）` : ''}
                      </span>
                    ) : (
                      <span style={{ marginLeft: 8 }}>
                        {batchQuery.data?.status
                          ? `批次${STATUS_DICTIONARY[batchQuery.data.status]?.label ?? batchQuery.data.status}`
                          : ''}
                      </span>
                    )}
                  </span>
                ),
              },
              {
                key: 'duration',
                label: '耗时',
                children: formatDuration(detail.startedAt, detail.finishedAt),
              },
              { key: 'createdBy', label: '发起人', children: detail.createdBy ?? '—' },
              { key: 'createdAt', label: '发起时间', children: formatDateTime(detail.createdAt) },
              { key: 'startedAt', label: '开始时间', children: formatDateTime(detail.startedAt) },
              { key: 'finishedAt', label: '完成时间', children: formatDateTime(detail.finishedAt) },
              { key: 'requestId', label: '幂等键', children: detail.requestId ?? '—' },
            ]}
          />
          {detail.status === 'HAS_EXCEPTIONS' ? (
            <Typography.Paragraph type="danger" style={{ marginTop: 12, marginBottom: 0 }}>
              存在未处理异常，期间账务尚未闭环；全部处理后须重新执行检查才可通过。
            </Typography.Paragraph>
          ) : null}
          {detail.status === 'CHECK_PASSED' ? (
            <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>
              检查通过（仅代表检查时点的闭环，一期不自动锁定期间；提示项不计入异常、不阻断通过）。
            </Typography.Paragraph>
          ) : null}
          {detail.snapshot ? (
            <>
              <Typography.Title level={5} style={{ marginTop: 16 }}>
                检查快照（不可变）
              </Typography.Title>
              <Descriptions
                size="small"
                column={3}
                bordered
                items={[
                  { key: 'period', label: '期间', children: detail.snapshot.period ?? '—' },
                  { key: 'range', label: '期间边界', children: `${detail.snapshot.periodStart} ~ ${detail.snapshot.periodEnd}` },
                  { key: 'voucherCount', label: '凭证数', children: detail.snapshot.voucherCount ?? 0 },
                  { key: 'manualVoucherCount', label: '手工凭证数', children: detail.snapshot.manualVoucherCount ?? 0 },
                  { key: 'targetRecordCount', label: '目标记录数', children: detail.snapshot.targetRecordCount ?? 0 },
                  { key: 'interfaceLineCount', label: '接口行数', children: detail.snapshot.interfaceLineCount ?? 0 },
                ]}
              />
            </>
          ) : (
            <Typography.Paragraph type="secondary" style={{ marginTop: 12 }}>
              检查快照尚未生成（批次未开始处理）。
            </Typography.Paragraph>
          )}
          <Typography.Title level={5} style={{ marginTop: 16 }}>
            六项检查结果
          </Typography.Title>
          <Table<ItemRow>
            size="small"
            rowKey="key"
            columns={itemColumns}
            dataSource={itemRows}
            loading={itemsQuery.isFetching}
            pagination={false}
            locale={{ emptyText: '检查尚未开始' }}
          />
        </>
      ) : (
        <div style={{ textAlign: 'center', padding: 48 }}>
          <Spin />
        </div>
      )}
    </Drawer>
  );
}

export default PeriodCloseDetailDrawer;
