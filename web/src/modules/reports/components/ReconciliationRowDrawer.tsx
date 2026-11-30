import { useQuery } from '@tanstack/react-query';
import { Collapse, Descriptions, Drawer, Empty, Space, Tag, Typography } from 'antd';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import AmountText from '@/components/AmountText';
import StatusTag from '@/components/StatusTag';
import VoucherDetailDrawer from '@/components/VoucherDetailDrawer';
import type { ReconciliationRow } from '@/api/reports';
import { useState } from 'react';

/**
 * 对账行详情抽屉（工单 13，reports 模块私有）：行全量字段（业务值/锚点值/账务值/差额、
 * 各跳明细、remark、凭证信息、接口行信息）+ 双向穿透——「查看凭证」打开全局
 * VoucherDetailDrawer（按 voucherId）；「查看原始单据」经既有
 * `GET /api/v1/ingestion/target-records/{id}`（目标穿透详情，含 sourceLine 的
 * line_values 关键字段与 payload 摘要，原单穿透）。
 */

type TargetRecordDetail = components['schemas']['TargetRecordDetailResponse'];

/** 接口行 line_values 关键字段（跳 A 口径：金额/币种/业务单号/交易日期；其余进 payload 摘要） */
const LINE_VALUE_KEYS = ['bizNo', 'amount', 'currency', 'transDate'] as const;

const LINE_VALUE_LABELS: Record<string, string> = {
  bizNo: '业务单号',
  amount: '金额',
  currency: '币种',
  transDate: '交易日期',
};

function prettyJson(text?: string | null): string {
  if (!text) return '';
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch {
    return text;
  }
}

function parseLineValues(lineValues?: string | null): Record<string, string> {
  if (!lineValues) return {};
  try {
    const parsed = JSON.parse(lineValues);
    return parsed != null && typeof parsed === 'object' ? (parsed as Record<string, string>) : {};
  } catch {
    return {};
  }
}

function ReconciliationRowDrawer({
  row,
  onClose,
}: {
  row: ReconciliationRow | undefined;
  onClose: () => void;
}) {
  const [voucherId, setVoucherId] = useState<number | undefined>(undefined);

  // 原单穿透：目标穿透详情（既有端点，含 sourceLine 的 payload/values，一次调用）
  const linesQuery = useQuery({
    queryKey: ['ingestion.target-records', row?.targetRecordId, 'reconciliation-drawer'],
    queryFn: () =>
      httpClient.get<TargetRecordDetail>(`/api/v1/ingestion/target-records/${row?.targetRecordId}`),
    enabled: row != null && !row.manualVoucher && row.targetRecordId != null,
  });
  const sourceLine = linesQuery.data?.sourceLine;
  const lineValues = parseLineValues(sourceLine?.lineValues);

  if (row == null) {
    return <Drawer title="对账行详情" open={false} onClose={onClose} width={760} />;
  }

  return (
    <>
      <Drawer title="对账行详情" open={row != null} onClose={onClose} width={760} destroyOnHidden>
        <Descriptions size="small" column={2} bordered>
          <Descriptions.Item label="业务单号">
            {row.manualVoucher ? <Tag color="default" style={{ borderRadius: 999 }}>财务自录</Tag> : (row.bizNo ?? '—')}
          </Descriptions.Item>
          <Descriptions.Item label="会计日期">{row.accountingDate ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="状态">
            <Space size={4} wrap>
              {row.accountingStatusLabel ?? <StatusTag status={row.accountingStatus ?? ''} />}
              {row.rolledBack ? <Tag color="default" style={{ borderRadius: 999 }}>已回滚</Tag> : null}
            </Space>
          </Descriptions.Item>
          <Descriptions.Item label="冲销状态">
            <StatusTag status={row.reversalStatus ?? ''} kind="reversal" />
          </Descriptions.Item>
          <Descriptions.Item label="业务值（跳 A）">
            <AmountText value={row.businessValue ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="锚点值（目标列）">
            <AmountText value={row.anchorValue ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="账务值（正向凭证借方合计）">
            <AmountText value={row.voucherValue ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="差额（业务值 − 账务值）">
            <AmountText value={row.varianceAmount ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="业务币种（接口）">{row.businessCurrency ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="目标币种">{row.anchorCurrency ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="借方发生合计">
            <AmountText value={row.debitAmount ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="贷方发生合计">
            <AmountText value={row.creditAmount ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="净额">
            <AmountText value={row.netAmount ?? null} />
          </Descriptions.Item>
          <Descriptions.Item label="正向凭证号">{row.voucherNo ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="处理说明" span={2}>
            <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
              {row.remark ?? '—'}
            </Typography.Paragraph>
          </Descriptions.Item>
        </Descriptions>

        <Space size={8} wrap style={{ marginTop: 16 }}>
          {/* 凭证穿透：全局凭证明细抽屉 */}
          <a
            data-testid="drawer-open-voucher"
            onClick={() => {
              if (row.voucherId != null) setVoucherId(row.voucherId);
            }}
            style={row.voucherId == null ? { pointerEvents: 'none', color: 'rgba(0,0,0,0.25)' } : undefined}
          >
            查看凭证
          </a>
          {/* 原单穿透：接口行（本抽屉内展示，取自既有目标穿透详情端点，含 sourceLine） */}
          {row.manualVoucher ? (
            <Typography.Text type="secondary">原始单据：手工凭证无上游业务流水（财务自录）</Typography.Text>
          ) : (
            <span data-testid="drawer-source-line-anchor">原始单据（见下方来源接口行）</span>
          )}
        </Space>

        {/* 来源接口行（原单穿透展示：关键字段 + payload/values 摘要） */}
        {!row.manualVoucher ? (
          <>
            <Typography.Title level={5} style={{ marginTop: 16 }}>
              来源接口行（原单穿透）
            </Typography.Title>
            {linesQuery.isLoading ? (
              <Typography.Text type="secondary">加载中…</Typography.Text>
            ) : !sourceLine ? (
              <Empty description="未找到来源接口行" />
            ) : (
              <>
                <Descriptions size="small" column={2} bordered>
                  <Descriptions.Item label="行 ID">{sourceLine.id ?? '—'}</Descriptions.Item>
                  <Descriptions.Item label="接口编码">{sourceLine.interfaceCode ?? '—'}</Descriptions.Item>
                  <Descriptions.Item label="行状态">
                    {sourceLine.status ? <StatusTag status={sourceLine.status} /> : '—'}
                  </Descriptions.Item>
                  <Descriptions.Item label="接收单号">{sourceLine.bizNo ?? '—'}</Descriptions.Item>
                  {LINE_VALUE_KEYS.map((key) => (
                    <Descriptions.Item key={key} label={LINE_VALUE_LABELS[key]}>
                      {lineValues[key] ?? '—'}
                    </Descriptions.Item>
                  ))}
                </Descriptions>
                <Collapse
                  style={{ marginTop: 12 }}
                  // 摘要面板默认展开（穿透信息是详情抽屉的主内容，不要求用户再点一次）
                  defaultActiveKey={['linePayload', 'lineValues']}
                  items={[
                    {
                      key: 'linePayload',
                      label: '原始报文 line_payload（摘要）',
                      children: (
                        <pre data-testid="drawer-line-payload" style={{ margin: 0, maxHeight: 240, overflow: 'auto' }}>
                          {prettyJson(sourceLine.linePayload)}
                        </pre>
                      ),
                    },
                    {
                      key: 'lineValues',
                      label: '规范化值 line_values（摘要）',
                      children: (
                        <pre data-testid="drawer-line-values" style={{ margin: 0, maxHeight: 240, overflow: 'auto' }}>
                          {prettyJson(sourceLine.lineValues)}
                        </pre>
                      ),
                    },
                  ]}
                />
              </>
            )}
          </>
        ) : null}
      </Drawer>
      <VoucherDetailDrawer
        voucherId={voucherId}
        onClose={() => setVoucherId(undefined)}
        onOpenVoucher={(id) => setVoucherId(id)}
      />
    </>
  );
}

export default ReconciliationRowDrawer;
