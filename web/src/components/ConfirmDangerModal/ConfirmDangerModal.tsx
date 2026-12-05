import { Button, Modal } from 'antd';
import type { ReactNode } from 'react';
import { useEffect, useRef, useState } from 'react';

/**
 * 危险动作二次确认（§4.2 第 4 条；形态对齐 reference.html `.modal`）：
 * - 回滚、红冲、删除、冻结/解冻必须二次确认；
 * - 展示影响范围（必填）；
 * - 提交后禁用按钮，防重复点击；
 * - 底部为 ghost 取消 + 描边危险确认（不是实心红）。
 *
 * 复用方式：通过 `open` 控制显隐；`onConfirm` 可为异步函数，期间按钮 loading。
 */
export interface ConfirmDangerModalProps {
  open: boolean;
  /** 标题，例如「确认红冲该凭证？」 */
  title: string;
  /** 动作描述，如「将对凭证 V2026-0001 执行红冲」 */
  description?: ReactNode;
  /** 影响范围描述（必填）：用于让操作者确认波及面 */
  impact: ReactNode;
  /** 确认按钮文案，默认「确认执行」 */
  confirmText?: string;
  /** 取消回调 */
  onCancel: () => void;
  /** 确认回调；支持异步 */
  onConfirm: () => void | Promise<void>;
}

function ConfirmDangerModal({
  open,
  title,
  description,
  impact,
  confirmText = '确认执行',
  onCancel,
  onConfirm,
}: ConfirmDangerModalProps) {
  const [submitting, setSubmitting] = useState(false);
  const mountedRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  // open 关闭时重置提交态，避免下次打开仍 loading
  useEffect(() => {
    if (!open) setSubmitting(false);
  }, [open]);

  const handleConfirm = async () => {
    if (submitting) return;
    setSubmitting(true);
    try {
      await onConfirm();
    } finally {
      if (mountedRef.current) setSubmitting(false);
    }
  };

  return (
    <Modal
      open={open}
      title={title}
      width={440}
      onCancel={onCancel}
      maskClosable={!submitting}
      closable={!submitting}
      destroyOnHidden
      footer={[
        <Button key="cancel" onClick={onCancel} disabled={submitting}>
          取消
        </Button>,
        <Button
          key="confirm"
          danger
          loading={submitting}
          disabled={submitting}
          onClick={handleConfirm}
        >
          {confirmText}
        </Button>,
      ]}
    >
      {description ? <p style={{ margin: '0 0 12px' }}>{description}</p> : null}
      <p style={{ margin: '0 0 8px', fontWeight: 600, color: 'var(--fg)' }}>影响范围</p>
      <div className="fmp4-impact">{impact}</div>
      <p className="fmp4-error-detail" style={{ margin: '12px 0 0' }}>
        危险动作执行后不可在页面内撤销，请确认已了解影响。
      </p>
    </Modal>
  );
}

export default ConfirmDangerModal;
