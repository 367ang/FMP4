import { useMutation } from '@tanstack/react-query';
import { Alert, Button, Drawer, Empty, Form, InputNumber, Space, Spin, Table, Tabs, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useMemo, useState } from 'react';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';

/**
 * 分类样本预览抽屉（规则域私有组件）：两级预览（概要设计 §4.3、任务包 03）。
 * - 分类级：POST /accounting-classes/{id}/preview，从基准视图取样，展示逐规则凭证草稿与错误；
 * - 事件级：POST /accounting-events/{eventId}/preview，联合该事件全部分类逐行预览（零命中/多命中/取值/映射错误）。
 * 预览在后端只读执行，不写正式账。
 */
function ClassPreviewDrawer({
  open,
  onClose,
  classId,
  eventId,
  configLabel,
}: {
  open: boolean;
  onClose: () => void;
  /** 分类 ID；未定义不发起请求 */
  classId?: number;
  /** 所属会计事件 ID（事件级预览用） */
  eventId?: number;
  configLabel?: string;
}) {
  const [classResult, setClassResult] = useState<components['schemas']['ClassPreviewResponse'] | null>(null);
  const [eventResult, setEventResult] = useState<components['schemas']['EventClassPreviewResponse'] | null>(null);
  const [maxRows, setMaxRows] = useState<number>(20);

  const classPreviewMutation = useMutation({
    mutationFn: () =>
      httpClient.post<components['schemas']['ClassPreviewResponse']>(
        `/api/v1/accounting-classes/${classId}/preview`,
        { body: { maxRows } satisfies components['schemas']['ClassPreviewRequest'] },
      ),
    onSuccess: setClassResult,
  });

  const eventPreviewMutation = useMutation({
    mutationFn: () =>
      httpClient.post<components['schemas']['EventClassPreviewResponse']>(
        `/api/v1/accounting-events/${eventId}/preview`,
        { body: {} satisfies components['schemas']['EventClassPreviewRequest'] },
      ),
    onSuccess: setEventResult,
  });

  // 切换分类线或关闭时清空上次预览结果
  useEffect(() => {
    setClassResult(null);
    setEventResult(null);
    classPreviewMutation.reset();
    eventPreviewMutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- 重置预览状态仅在目标变化时执行
  }, [classId, eventId, open]);

  /** 字典数组 → 动态列表格列（fieldCode 并集） */
  const dictColumns = (dicts: Record<string, string>[]): NonNullable<TableProps<Record<string, string>>['columns']> => {
    const keys = Array.from(new Set(dicts.flatMap((dict) => Object.keys(dict))));
    return keys.map((key) => ({
      title: key,
      dataIndex: key,
      key,
      ellipsis: true,
      // 凭证草稿含金额十进制文本，等宽数字展示（设计规范 §5）
      onHeaderCell: () => ({ style: { fontVariantNumeric: 'tabular-nums' } }),
    }));
  };

  const classRows = useMemo(
    () =>
      (classResult?.vouchers ?? []).map((voucher, index) => ({
        key: String(index),
        ...voucher,
      })),
    [classResult],
  );
  const eventRows = useMemo(
    () =>
      (eventResult?.rows ?? []).map((row, index) => {
        const record: Record<string, string> = { key: row.rowKey ?? String(index), __errors: (row.errors ?? []).join('\n') };
        Object.assign(record, row.voucher ?? {});
        return record;
      }),
    [eventResult],
  );

  const classError =
    classPreviewMutation.error instanceof ApiError
      ? classPreviewMutation.error
      : classPreviewMutation.error
        ? new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (classPreviewMutation.error as Error).message })
        : null;
  const eventError =
    eventPreviewMutation.error instanceof ApiError
      ? eventPreviewMutation.error
      : eventPreviewMutation.error
        ? new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (eventPreviewMutation.error as Error).message })
        : null;

  return (
    <Drawer
      title={configLabel ? `样本预览 · ${configLabel}` : '样本预览'}
      open={open}
      onClose={onClose}
      width={920}
      destroyOnHidden
    >
      <Typography.Paragraph type="secondary" style={{ marginBottom: 12 }}>
        预览在后端只读执行，不写正式账（概要设计 §4.3）。展示命中分类的分录取值（凭证草稿）与错误明细。
      </Typography.Paragraph>
      <Tabs
        defaultActiveKey="class"
        items={[
          {
            key: 'class',
            label: '分类级预览',
            children: (
              <Spin spinning={classPreviewMutation.isPending}>
                <Form layout="inline" style={{ marginBottom: 12 }}>
                  <Form.Item label="返回行数上限" extra="默认 20，最大 200">
                    <InputNumber
                      data-testid="class-preview-max-rows"
                      min={1}
                      max={200}
                      value={maxRows}
                      onChange={(value) => setMaxRows(value ?? 20)}
                      style={{ width: 120 }}
                    />
                  </Form.Item>
                  <Form.Item>
                    <Button
                      type="primary"
                      data-testid="class-preview-run"
                      onClick={() => classPreviewMutation.mutate()}
                      disabled={classId === undefined}
                    >
                      执行预览
                    </Button>
                  </Form.Item>
                </Form>
                {classError && (
                  <div style={{ marginBottom: 12 }}>
                    <ErrorAlert
                      code={classError.code}
                      message={classError.message}
                      details={classError.details ?? undefined}
                      traceId={classError.traceId ?? undefined}
                      closable
                      onClose={() => classPreviewMutation.reset()}
                    />
                  </div>
                )}
                {(classResult?.errors ?? []).length > 0 && (
                  <Alert
                    type="warning"
                    showIcon
                    style={{ marginBottom: 12 }}
                    message="预览错误明细"
                    description={
                      <ul style={{ margin: 0, paddingLeft: 20 }}>
                        {(classResult?.errors ?? []).map((error, index) => (
                          <li key={index}>{error}</li>
                        ))}
                      </ul>
                    }
                  />
                )}
                {classResult ? (
                  <>
                    <Typography.Text type="secondary">
                      样本行数：{classResult.sampleCount ?? 0}
                    </Typography.Text>
                    <Table<Record<string, string>>
                      rowKey="key"
                      size="small"
                      columns={dictColumns(classResult.vouchers ?? [])}
                      dataSource={classRows}
                      pagination={false}
                      scroll={{ x: 'max-content' }}
                      style={{ marginTop: 8 }}
                      locale={{ emptyText: <Empty description="无分录草稿" /> }}
                    />
                  </>
                ) : (
                  !classError && <Empty description="点击「执行预览」查看分录取值草稿" />
                )}
              </Spin>
            ),
          },
          {
            key: 'event',
            label: '事件级预览',
            children: (
              <Spin spinning={eventPreviewMutation.isPending}>
                <Space style={{ marginBottom: 12 }}>
                  <Button
                    type="primary"
                    data-testid="event-preview-run"
                    onClick={() => eventPreviewMutation.mutate()}
                    disabled={eventId === undefined}
                  >
                    执行预览
                  </Button>
                  <Typography.Text type="secondary">联合该事件全部分类逐行预览</Typography.Text>
                </Space>
                {eventError && (
                  <div style={{ marginBottom: 12 }}>
                    <ErrorAlert
                      code={eventError.code}
                      message={eventError.message}
                      details={eventError.details ?? undefined}
                      traceId={eventError.traceId ?? undefined}
                      closable
                      onClose={() => eventPreviewMutation.reset()}
                    />
                  </div>
                )}
                {eventResult ? (
                  <>
                    <Typography.Text type="secondary">样本行数：{eventResult.totalRows ?? 0}</Typography.Text>
                    <Table<Record<string, string>>
                      rowKey="key"
                      size="small"
                      columns={[...dictColumns((eventResult.rows ?? []).map((row) => row.voucher ?? {})), { title: '错误明细', dataIndex: '__errors', key: '__errors', ellipsis: true, render: (v: string | undefined) => v || '—' }]}
                      dataSource={eventRows}
                      pagination={false}
                      scroll={{ x: 'max-content' }}
                      style={{ marginTop: 8 }}
                      locale={{ emptyText: <Empty description="无预览行" /> }}
                    />
                  </>
                ) : (
                  !eventError && <Empty description="点击「执行预览」查看逐行预览" />
                )}
              </Spin>
            ),
          },
        ]}
      />
    </Drawer>
  );
}

export default ClassPreviewDrawer;
