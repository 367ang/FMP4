import { Typography } from 'antd';

/**
 * 错误展示（§4.2 第 6 条、§10.1；形态对齐 reference.html `.error-block`）：
 * - 展示统一错误体的 code / message / details / traceId；
 * - 记录级错误展示完整 remark 与规则路径（rulePath）；
 * - 系统错误展示 traceId 便于排查；
 * - type=warning 时用警示色（不影响错误语义的阻断判断）。
 */
export interface ErrorAlertProps {
  /** 错误码（统一错误体 code） */
  code?: string;
  /** 错误消息（统一错误体 message） */
  message: string;
  /** 结构化错误详情（统一错误体 details），原样 key/value 列出 */
  details?: Record<string, unknown>;
  /** 记录级错误明细（如 details.errors 提取后的可读列表），按条展示 */
  errorMessages?: string[];
  /** 链路追踪 ID（统一错误体 traceId） */
  traceId?: string;
  /** 记录级错误的完整 remark */
  remark?: string;
  /** 规则路径（命中/未命中的条件组、分类、分录规则链） */
  rulePath?: string;
  /** 语义类型，默认 error */
  type?: 'error' | 'warning';
  /** 是否显示关闭按钮；传入 onClose 时默认 true */
  closable?: boolean;
  /** 关闭回调 */
  onClose?: () => void;
}

function ErrorAlert({
  code,
  message,
  details,
  errorMessages,
  traceId,
  remark,
  rulePath,
  type = 'error',
  closable,
  onClose,
}: ErrorAlertProps) {
  const showClose = onClose ? (closable ?? true) : closable;

  return (
    <div
      className={type === 'warning' ? 'fmp4-error-block is-warning' : 'fmp4-error-block'}
      role="alert"
    >
      <div className="fmp4-error-title">
        {code ? <span className="fmp4-mono">{code}</span> : null}
        {code ? ' ' : ''}
        {message}
      </div>
      {errorMessages && errorMessages.length > 0 ? (
        <ul className="fmp4-error-detail" style={{ margin: 0, paddingLeft: 20 }}>
          {errorMessages.map((item, index) => (
            <li key={index}>{item}</li>
          ))}
        </ul>
      ) : null}
      {remark ? (
        <div className="fmp4-error-detail">
          <strong>remark：</strong>
          {remark}
        </div>
      ) : null}
      {rulePath ? (
        <div className="fmp4-error-detail">
          <strong>规则路径：</strong>
          <span className="fmp4-mono">{rulePath}</span>
        </div>
      ) : null}
      {details && Object.keys(details).length > 0 ? (
        <div className="fmp4-error-detail">
          <strong>details：</strong>
          <pre style={{ margin: '4px 0 0', whiteSpace: 'pre-wrap', fontSize: 12 }}>
            {JSON.stringify(details, null, 2)}
          </pre>
        </div>
      ) : null}
      {traceId ? (
        <div className="fmp4-error-trace">
          traceId：
          <Typography.Text className="fmp4-mono" copyable>
            {traceId}
          </Typography.Text>
        </div>
      ) : null}
      {showClose ? (
        <button type="button" className="fmp4-error-close" aria-label="关闭错误提示" onClick={onClose}>
          ×
        </button>
      ) : null}
    </div>
  );
}

export default ErrorAlert;
