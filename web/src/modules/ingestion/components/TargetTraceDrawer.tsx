import { useQuery } from '@tanstack/react-query';
import { Alert, Collapse, Descriptions, Drawer, Empty, Spin, Tag, Timeline, Typography } from 'antd';
import dayjs from 'dayjs';

import { httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import AmountText from '@/components/AmountText';
import StatusTag from '@/components/StatusTag';

/** 目标穿透详情（与后端 TargetRecordDetailResponse 一致，生成类型） */
type TargetDetail = components['schemas']['TargetRecordDetailResponse'];

function fetchTargetDetail(targetId: number): Promise<TargetDetail> {
  return httpClient.get<TargetDetail>(`/api/v1/ingestion/target-records/${targetId}`);
}

function formatDateTime(value?: string): string {
  return value ? dayjs(value).format('YYYY-MM-DD HH:mm:ss') : '—';
}

/** JSON 文本格式化展示（只读）；无法解析时退回原文 */
function prettyJson(text?: string | null): string {
  if (!text) return '';
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch {
    return text;
  }
}

/** 处理历史操作类型展示（INSERT 同步链首次写入 / CORRECTION 显式更正） */
const OPERATION_LABELS: Record<string, string> = {
  INSERT: '首次写入',
  CORRECTION: '显式更正',
};

/**
 * 目标穿透抽屉（ingestion 模块私有，P3-W4-09）：目标 → 来源完整链路只读展示——
 * 目标记录控制字段与金额（AmountText 格式化展示，不参与运算）、来源接口行原始报文
 * 与规范化值、业务唯一键与来源哈希（请求级/行级）、数据规则版本与处理历史时间线。
 * 数据全部来自 `GET /api/v1/ingestion/target-records/{id}`（OpenAPI 生成类型）。
 */
function TargetTraceDrawer({
  targetId,
  open,
  onClose,
}: {
  targetId?: number;
  open: boolean;
  onClose: () => void;
}) {
  const detailQuery = useQuery({
    queryKey: ['targetRecordDetail', targetId],
    queryFn: () => fetchTargetDetail(targetId as number),
    enabled: open && targetId !== undefined,
  });

  const detail = detailQuery.data;
  const target = detail?.target;
  const sourceLine = detail?.sourceLine;

  return (
    <Drawer title="目标穿透" open={open} onClose={onClose} width={920} destroyOnHidden>
      {detailQuery.isLoading ? (
        <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
          <Spin />
        </div>
      ) : detailQuery.isError ? (
        <Alert
          type="error"
          showIcon
          message="目标穿透加载失败"
          description={(detailQuery.error as Error).message}
        />
      ) : !detail || !target ? (
        <Empty description="暂无数据" />
      ) : (
        <>
          {/* 目标记录控制字段 */}
          <Typography.Title level={5} style={{ marginTop: 0 }}>
            目标记录
          </Typography.Title>
          <Descriptions size="small" column={2} bordered>
            <Descriptions.Item label="目标 ID">{target.id ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="目标类型">{target.targetType ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="业务单号">{target.bizNo ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="会计日期">{target.accountingDate ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="入账状态">
              {target.accountingStatus ? <StatusTag status={target.accountingStatus} /> : '—'}
            </Descriptions.Item>
            <Descriptions.Item label="来源版本">{target.sourceVersion ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="金额（本位币）">
              <AmountText value={detail.payOrder?.amount ?? null} />
            </Descriptions.Item>
            <Descriptions.Item label="业务日期">{detail.payOrder?.transDate ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="方向">{detail.payOrder?.direction ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="币种">{detail.payOrder?.currency ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="乐观锁版本">{target.rowVersion ?? '—'}</Descriptions.Item>
            <Descriptions.Item label="当前错误摘要" span={2}>
              {target.remark ?? '—'}
            </Descriptions.Item>
          </Descriptions>

          {/* 哈希链路：请求级 + 行级 + 来源版本 */}
          <Typography.Title level={5}>来源哈希链路</Typography.Title>
          <Descriptions size="small" column={1} bordered>
            <Descriptions.Item label="请求级 payload_hash">
              <Typography.Text copyable={{ text: detail.requestPayloadHash ?? '' }} style={{ maxWidth: 640 }}>
                {detail.requestPayloadHash ?? '—'}
              </Typography.Text>
            </Descriptions.Item>
            <Descriptions.Item label="目标 source_payload_hash">
              <Typography.Text copyable={{ text: target.sourcePayloadHash ?? '' }} style={{ maxWidth: 640 }}>
                {target.sourcePayloadHash ?? '—'}
              </Typography.Text>
            </Descriptions.Item>
          </Descriptions>

          {/* 来源接口行：原始报文 + 规范化值（只读） */}
          <Typography.Title level={5}>来源接口行</Typography.Title>
          {sourceLine ? (
            <>
              <Descriptions size="small" column={2} bordered>
                <Descriptions.Item label="行 ID">{sourceLine.id ?? '—'}</Descriptions.Item>
                <Descriptions.Item label="批次 ID">{sourceLine.batchId ?? '—'}</Descriptions.Item>
                <Descriptions.Item label="接口编码">{sourceLine.interfaceCode ?? '—'}</Descriptions.Item>
                <Descriptions.Item label="行状态">
                  {sourceLine.status ? <StatusTag status={sourceLine.status} /> : '—'}
                </Descriptions.Item>
                <Descriptions.Item label="业务单号">{sourceLine.bizNo ?? '—'}</Descriptions.Item>
                <Descriptions.Item label="source_record_key" span={2}>
                  <Typography.Text copyable={{ text: sourceLine.sourceRecordKey ?? '' }} style={{ maxWidth: 640 }}>
                    {sourceLine.sourceRecordKey ?? '—'}
                  </Typography.Text>
                </Descriptions.Item>
                <Descriptions.Item label="行级 payload_hash" span={2}>
                  <Typography.Text copyable={{ text: sourceLine.payloadHash ?? '' }} style={{ maxWidth: 640 }}>
                    {sourceLine.payloadHash ?? '—'}
                  </Typography.Text>
                </Descriptions.Item>
                <Descriptions.Item label="接收时间">{formatDateTime(sourceLine.receivedAt)}</Descriptions.Item>
              </Descriptions>
              <Collapse
                style={{ marginTop: 16 }}
                defaultActiveKey={['linePayload']}
                items={[
                  {
                    key: 'linePayload',
                    label: '原始报文 line_payload（只读）',
                    children: (
                      <pre data-testid="target-line-payload" style={{ margin: 0, maxHeight: 320, overflow: 'auto' }}>
                        {prettyJson(sourceLine.linePayload)}
                      </pre>
                    ),
                  },
                  {
                    key: 'lineValues',
                    label: '规范化值 line_values（只读）',
                    children: (
                      <pre data-testid="target-line-values" style={{ margin: 0, maxHeight: 320, overflow: 'auto' }}>
                        {prettyJson(sourceLine.lineValues)}
                      </pre>
                    ),
                  },
                ]}
              />
            </>
          ) : (
            <Empty description="来源接口行缺失" />
          )}

          {/* 数据规则版本与处理历史时间线 */}
          <Typography.Title level={5}>数据规则版本与处理历史</Typography.Title>
          {(detail.history ?? []).length === 0 ? (
            <Empty description="无处理历史（08 之前写入的历史目标无 INSERT 记录）" />
          ) : (
            <Timeline
              style={{ marginTop: 8 }}
              items={(detail.history ?? []).map((item) => ({
                key: item.id,
                children: (
                  <div data-testid="target-history-item">
                    <SpaceWrap>
                      <Tag color={item.operation === 'CORRECTION' ? 'blue' : 'green'}>
                        {OPERATION_LABELS[item.operation ?? ''] ?? item.operation ?? '—'}
                      </Tag>
                      <Typography.Text strong>v{item.sourceVersion ?? '—'}</Typography.Text>
                      <Typography.Text type="secondary">{formatDateTime(item.createdAt)}</Typography.Text>
                    </SpaceWrap>
                    <div>
                      <Typography.Text type="secondary">规则：</Typography.Text>
                      {item.dataRuleCode ?? '—'}
                      {item.ruleReleaseVersionNo != null && (
                        <Tag style={{ marginLeft: 4 }}>发布 v{item.ruleReleaseVersionNo}</Tag>
                      )}
                    </div>
                    <div>
                      <Typography.Text type="secondary">输入哈希：</Typography.Text>
                      <Typography.Text copyable={{ text: item.inputLineHash ?? '' }} style={{ maxWidth: 560 }}>
                        {item.inputLineHash ?? '—'}
                      </Typography.Text>
                    </div>
                    <div>
                      <Typography.Text type="secondary">操作人：</Typography.Text>
                      {item.operator ?? '—'}
                    </div>
                  </div>
                ),
              }))}
            />
          )}
        </>
      )}
    </Drawer>
  );
}

/** 时间线行内小工具：水平排列（避免为一次性布局抽组件文件） */
function SpaceWrap({ children }: { children: React.ReactNode }) {
  return <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>{children}</div>;
}

export default TargetTraceDrawer;
