import { Alert, Typography } from 'antd';

/**
 * 错误展示（§4.2 第 6 条、§10.1）：
 * - 展示统一错误体的 code / message / details / traceId；
 * - 记录级错误展示完整 remark 与规则路径（rulePath）；
 * - 系统错误展示 traceId 便于排查。
 */
export interface ErrorAlertProps {
  /** 错误码（统一错误体 code） */
  code?: string;
  /** 错误消息（统一错误体 message） */
  message: string;
  /** 结构化错误详情（统一错误体 details），原样 key/value 列出 */
  details?: Record<string, unknown>;
  /** 链路追踪 ID（统一错误体 traceId） */
  traceId?: string;
  /** 记录级错误的完整 remark */
  remark?: string;
  /** 规则路径（命中/未命中的条件组、分类、分录规则链） */
  rulePath?: string;
  /** Alert 类型，默认 error */
  type?: 'error' | 'warning';
  /** 是否显示关闭按钮；传入 onClose 时默认 true */
  closable?: boolean;
  /** 关闭回调；传入后向 AntD Alert 透传 closable 与 onClose */
  onClose?: () => void;
}

function ErrorAlert({
  code,
  message,
  details,
  traceId,
  remark,
  rulePath,
  type = 'error',
  closable,
  onClose,
}: ErrorAlertProps) {
  return (
    <Alert
      type={type}
      showIcon
      closable={onClose ? (closable ?? true) : closable}
      onClose={onClose}
      message={
        <span>
          {code ? <Typography.Text code>{code}</Typography.Text> : null}
          {code ? ' ' : ''}
          {message}
        </span>
      }
      description={
        <div>
          {remark ? (
            <div>
              <Typography.Text strong>remark：</Typography.Text>
              <Typography.Text>{remark}</Typography.Text>
            </div>
          ) : null}
          {rulePath ? (
            <div>
              <Typography.Text strong>规则路径：</Typography.Text>
              <Typography.Text code>{rulePath}</Typography.Text>
            </div>
          ) : null}
          {details && Object.keys(details).length > 0 ? (
            <div>
              <Typography.Text strong>details：</Typography.Text>
              <pre style={{ margin: '4px 0 0', whiteSpace: 'pre-wrap' }}>
                {JSON.stringify(details, null, 2)}
              </pre>
            </div>
          ) : null}
          {traceId ? (
            <div>
              <Typography.Text strong>traceId：</Typography.Text>
              <Typography.Text code copyable>
                {traceId}
              </Typography.Text>
            </div>
          ) : null}
        </div>
      }
    />
  );
}

export default ErrorAlert;
