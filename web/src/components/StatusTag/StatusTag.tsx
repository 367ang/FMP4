import { STATUS_DICTIONARY } from './statusDictionary';

/**
 * 状态徽标（设计规范 §7/§8）：
 * - 状态字典内置为全局唯一来源（./statusDictionary），页面禁止另写状态→颜色映射；
 * - 颜色不作唯一状态表达（始终同时显示文字）；
 * - 未命中字典时原样回显 code，并按中性灰展示；
 * - kind 提供域上下文前缀（如 'review'），解决跨域同码异义（批次 PENDING vs 复核 PENDING）：
 *   先查 `${kind}:${status}` 再回退裸 code。
 *
 * 形态对齐 reference.html `.badge`：12px 三色胶囊（底/边/前景），色值在 `styles/skin.css`。
 */
export interface StatusTagProps {
  /** 状态码（如 DRAFT / GENERATED / REV_GENERATED） */
  status: string;
  /** 域上下文（如 review / reversal），查 `${kind}:${status}` 优先 */
  kind?: string;
  /** 是否在文字前显示状态圆点（颜色不单独表达语义，仍保留文字） */
  dot?: boolean;
}

function StatusTag({ status, kind, dot }: StatusTagProps) {
  const meta =
    (kind ? STATUS_DICTIONARY[`${kind}:${status}`] : undefined) ?? STATUS_DICTIONARY[status];
  const tone = meta?.tone ?? 'muted';
  // 空值占位（如 reversal:NONE）不套胶囊，避免表格里出现大量灰点
  if (meta?.label === '—') {
    return <span className="fmp4-muted-text">—</span>;
  }
  return (
    <span className={`fmp4-badge fmp4-badge--${tone}${dot ? ' fmp4-badge--dot' : ''}`} data-testid="status-tag">
      {meta?.label ?? status}
    </span>
  );
}

export default StatusTag;
