import { useMutation } from '@tanstack/react-query';
import { Alert, Button, Drawer, Empty, Form, Input, Space, Spin, Table, Typography } from 'antd';
import type { TableProps } from 'antd';
import { useEffect, useState } from 'react';

import { ApiError, httpClient } from '@/api/client';
import type { components } from '@/api/schema';
import ErrorAlert from '@/components/ErrorAlert';

type PreviewResponse = components['schemas']['EventSourcePreviewResponse'];

/**
 * 事件来源样本预览抽屉（规则域私有组件）：调用 POST /event-sources/{id}/preview，
 * 在后端只读事务中执行（模式一经 FilterEvaluator 求值过滤；模式二经只读账号/语句超时/行数上限执行），
 * 展示解析列与样本行（概要设计 §5.4 安全框架第 8 项），不写正式账。
 */
function EventSourcePreviewDrawer({
  open,
  onClose,
  sourceId,
  sourceMode,
  configLabel,
}: {
  open: boolean;
  onClose: () => void;
  /** 已保存事件来源 ID；未定义不发起请求 */
  sourceId?: number;
  /** 来源模式（TARGET_TABLE/SQL_VIEW）；模式二支持绑定变量值输入 */
  sourceMode?: string;
  configLabel?: string;
}) {
  const [paramsText, setParamsText] = useState('');
  const [result, setResult] = useState<PreviewResponse | null>(null);

  const previewMutation = useMutation({
    mutationFn: (payload: components['schemas']['EventSourcePreviewRequest']) =>
      httpClient.post<PreviewResponse>(`/api/v1/event-sources/${sourceId}/preview`, { body: payload }),
    onSuccess: setResult,
  });

  // 切换配置线或关闭时清空上一次预览结果，避免展示上一条配置的内容
  useEffect(() => {
    setParamsText('');
    setResult(null);
  }, [sourceId, open]);

  /** 绑定变量值按 SQL 占位符顺序，逗号分隔输入（空 = 无参）；值本身含逗号时请转义为占位符形式 */
  const handleRun = () => {
    if (sourceId === undefined) return;
    const params = paramsText
      .split(',')
      .map((item) => item.trim())
      .filter((item) => item !== '');
    previewMutation.mutate({ params: params.length > 0 ? params : undefined });
  };

  const columns = result?.columns ?? [];
  const dynamicColumns: TableProps<Record<string, string>>['columns'] = columns.map((column, index) => ({
    title: column,
    dataIndex: String(index),
    key: column,
    ellipsis: true,
    // 预览列含金额十进制文本/日期，统一等宽数字展示（设计规范 §5）
    style: { fontVariantNumeric: 'tabular-nums' },
    onHeaderCell: () => ({ style: { fontVariantNumeric: 'tabular-nums' } }),
  }));
  const rows = (result?.rows ?? []).map((row, rowIndex) => {
    const record: Record<string, string> = { key: String(rowIndex) };
    row.forEach((cell, index) => {
      record[String(index)] = cell;
    });
    return record;
  });

  const previewError =
    previewMutation.error instanceof ApiError
      ? previewMutation.error
      : previewMutation.error
        ? new ApiError(0, { code: 'COMMON_INTERNAL_ERROR', message: (previewMutation.error as Error).message })
        : null;

  return (
    <Drawer
      title={configLabel ? `样本预览 · ${configLabel}` : '样本预览'}
      open={open}
      onClose={onClose}
      width={880}
    >
      <Spin spinning={previewMutation.isPending}>
        <Typography.Paragraph type="secondary" style={{ marginBottom: 12 }}>
          预览在后端只读事务中执行，不写任何表（概要设计 §5.4）。样本行每行为字符串值：金额十进制文本、日期 yyyy-MM-dd。
        </Typography.Paragraph>
        {sourceMode === 'SQL_VIEW' && (
          <Form layout="vertical" style={{ marginBottom: 12 }}>
            <Form.Item label="绑定变量值（按 SQL 占位符顺序，逗号分隔；无参可留空）">
              <Input
                data-testid="preview-params"
                allowClear
                placeholder="如 value1, value2"
                value={paramsText}
                onChange={(event) => setParamsText(event.target.value)}
                style={{ fontVariantNumeric: 'tabular-nums' }}
              />
            </Form.Item>
          </Form>
        )}
        <Space style={{ marginBottom: 12 }}>
          <Button
            type="primary"
            data-testid="preview-run"
            onClick={handleRun}
            loading={previewMutation.isPending}
            disabled={sourceId === undefined}
          >
            执行预览
          </Button>
          <Button onClick={() => setResult(null)} disabled={previewMutation.isPending}>
            清空结果
          </Button>
        </Space>

        {previewError && (
          <div style={{ marginBottom: 12 }}>
            <ErrorAlert
              code={previewError.code}
              message={previewError.message}
              details={previewError.details ?? undefined}
              traceId={previewError.traceId ?? undefined}
              closable
              onClose={() => previewMutation.reset()}
            />
          </div>
        )}

        {result?.truncated && (
          <Alert
            type="warning"
            showIcon
            style={{ marginBottom: 12 }}
            message="结果已达返回行数上限，样本可能被截断"
          />
        )}

        {result ? (
          <Table<Record<string, string>>
            rowKey="key"
            size="small"
            columns={dynamicColumns}
            dataSource={rows}
            pagination={false}
            scroll={{ x: 'max-content' }}
            locale={{ emptyText: <Empty description="无样本行" /> }}
          />
        ) : (
          !previewError && <Empty description="点击「执行预览」查看解析字段与样本行" />
        )}
      </Spin>
    </Drawer>
  );
}

export default EventSourcePreviewDrawer;
