import { useEffect, useRef, useState } from 'react';

import ErrorAlert from '@/components/ErrorAlert';
import StatusTag from '@/components/StatusTag';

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
  /** 可选进度（如批次已处理条数）；不传时运行中显示不确定进度条 */
  progress?: { done: number; total: number };
}

const TERMINAL: ReadonlySet<BatchStatus> = new Set(['success', 'failure']);

function BatchStatusPoller({
  batchId,
  fetchStatus,
  intervalMs = 2000,
  maxAttempts = 150,
  onChange,
  progress,
}: BatchStatusPollerProps) {
  const [result, setResult] = useState<BatchStatusResult | null>(null);
  const [error, setError] = useState<string | null>(null);
  // 防止 onChange 闭包捕获过期值；仅在状态变化时通知
  const onChangeRef = useRef(onChange);
  useEffect(() => {
    onChangeRef.current = onChange;
  }, [onChange]);

  useEffect(() => {
    if (!batchId) {
      setResult(null);
      setError(null);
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

  const terminal = result ? TERMINAL.has(result.status) : false;
  const running = !terminal;
  const pct =
    progress && progress.total > 0
      ? Math.max(0, Math.min(100, Math.round((progress.done / progress.total) * 100)))
      : null;
  const tone = result?.status === 'failure' ? 'danger' : result?.status === 'success' ? 'success' : 'info';

  return (
    <div className="fmp4-batch">
      <StatusTag status={statusCode(result?.status)} />
      <span className="fmp4-mono">{batchId}</span>
      <div
        className={
          running && pct == null
            ? 'fmp4-progress is-indeterminate'
            : 'fmp4-progress'
        }
        role="progressbar"
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={pct ?? undefined}
      >
        <div
          className="fmp4-progress-fill"
          style={{
            width: pct == null ? (terminal ? '100%' : undefined) : `${pct}%`,
            background: tone === 'danger' ? 'var(--danger)' : tone === 'success' ? 'var(--success)' : undefined,
          }}
        />
      </div>
      <span className="fmp4-pct">
        {pct != null ? `${progress?.done ?? 0} / ${progress?.total ?? 0} · ${pct}%` : ''}
      </span>
      <span style={{ fontSize: 12, color: 'var(--fg-3)' }}>
        {result ? statusLabel(result.status) : '查询中…'}
        {result?.detail ? ` · ${result.detail}` : ''}
        {running ? ' · 自动刷新中…' : ''}
      </span>
      {result?.status === 'failure' ? (
        <div style={{ flexBasis: '100%' }}>
          <ErrorAlert message="批次执行失败" remark={result.detail} />
        </div>
      ) : null}
      {error && !terminal ? (
        <div style={{ flexBasis: '100%' }}>
          <ErrorAlert type="warning" message="轮询异常" remark={error} />
        </div>
      ) : null}
    </div>
  );
}

/** 批次状态 → 全局状态字典编码（§7） */
function statusCode(status: BatchStatus | undefined): string {
  switch (status) {
    case 'pending':
      return 'PENDING';
    case 'running':
      return 'RUNNING';
    case 'success':
      return 'SUCCEEDED';
    case 'failure':
      return 'FAILED';
    default:
      return 'RUNNING';
  }
}

function statusLabel(s: BatchStatus): string {
  switch (s) {
    case 'pending':
      return '批次等待执行';
    case 'running':
      return '批次进行中';
    case 'success':
      return '批次已完成';
    case 'failure':
      return '批次失败';
  }
}

export default BatchStatusPoller;
