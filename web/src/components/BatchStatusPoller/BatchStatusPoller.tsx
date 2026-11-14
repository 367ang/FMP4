import { Alert, Space, Spin, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

/**
 * 批次状态轮询（§4.2 第 5 条）：
 * - 异步动作返回 batchId 后调用本组件轮询其状态；
 * - 状态到达终态（success/failure）后停止；
 * - 卸载组件即清理定时器，不泄漏。
 */
export type BatchStatus = 'pending' | 'running' | 'success' | 'failure';

export interface BatchStatusResult {
  status: BatchStatus;
  /** 成功条数等附加信息（可选） */
  detail?: string;
}

export interface BatchStatusPollerProps {
  /** 批次号；为 null 时不轮询 */
  batchId: string | null;
  /** 拉取一次状态的函数；由调用方注入（便于走生成的 API 客户端） */
  fetchStatus: (batchId: string, signal: AbortSignal) => Promise<BatchStatusResult>;
  /** 轮询间隔（毫秒），默认 2000 */
  intervalMs?: number;
  /** 最大轮询次数（避免无限轮询）；默认 150 次 ≈ 5 分钟 */
  maxAttempts?: number;
  /** 状态变化回调（终态时必触发一次） */
  onChange?: (result: BatchStatusResult) => void;
}

const TERMINAL: ReadonlySet<BatchStatus> = new Set(['success', 'failure']);

function BatchStatusPoller({
  batchId,
  fetchStatus,
  intervalMs = 2000,
  maxAttempts = 150,
  onChange,
}: BatchStatusPollerProps) {
  const [result, setResult] = useState<BatchStatusResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [attempts, setAttempts] = useState(0);
  // 防止 onChange 闭包捕获过期值；仅在状态变化时通知
  const onChangeRef = useRef(onChange);
  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);

  useEffect(() => {
    if (!batchId) {
      setResult(null);
      setError(null);
      setAttempts(0);
      return;
    }
    const controller = new AbortController();
    let cancelled = false;
    let timer: ReturnType<typeof setTimeout> | null = null;

    const tick = async (attempt: number) => {
      if (cancelled) return;
      try {
        const r = await fetchStatus(batchId, controller.signal);
        if (cancelled) return;
        setResult(r);
        setAttempts(attempt);
        onChangeRef.current?.(r);
        if (TERMINAL.has(r.status)) return;
        if (attempt >= maxAttempts) {
          setError(`轮询已达最大次数 ${maxAttempts}，状态仍未到达终态`);
          return;
        }
        timer = setTimeout(() => void tick(attempt + 1), intervalMs);
      } catch (e) {
        if (cancelled) return;
        // 网络/服务错误：继续轮询（可恢复），但记录提示
        setError(e instanceof Error ? e.message : String(e));
        if (attempt >= maxAttempts) return;
        timer = setTimeout(() => void tick(attempt + 1), intervalMs);
      }
    };

    void tick(1);
    return () => {
      cancelled = true;
      controller.abort();
      if (timer) clearTimeout(timer);
    };
  }, [batchId, fetchStatus, intervalMs, maxAttempts]);

  if (!batchId) return null;

  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space>
        {result && TERMINAL.has(result.status) ? null : <Spin size="small" />}
        <Typography.Text>
          批次 <Typography.Text code>{batchId}</Typography.Text>
          {result ? ` · ${statusLabel(result.status)}` : ' · 查询中…'}
          {result?.detail ? ` · ${result.detail}` : ''}
        </Typography.Text>
      </Space>
      {result?.status === 'success' ? (
        <Alert type="success" showIcon message="批次已完成" />
      ) : null}
      {result?.status === 'failure' ? (
        <Alert type="error" showIcon message="批次失败" description={result.detail} />
      ) : null}
      {error && !(result && TERMINAL.has(result.status)) ? (
        <Alert type="warning" showIcon message="轮询异常" description={error} />
      ) : null}
      {attempts > 0 ? (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          已轮询 {attempts} 次
        </Typography.Text>
      ) : null}
    </Space>
  );
}

function statusLabel(s: BatchStatus): string {
  switch (s) {
    case 'pending':
      return '待执行';
    case 'running':
      return '执行中';
    case 'success':
      return '成功';
    case 'failure':
      return '失败';
  }
}

export default BatchStatusPoller;
