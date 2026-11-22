import { Tag } from 'antd';

import { STATUS_DICTIONARY } from './statusDictionary';

/**
 * 状态徽标（设计规范 §7/§8）：
 * - 状态字典内置为全局唯一来源（./statusDictionary），页面禁止另写状态→颜色映射；
 * - 颜色不作唯一状态表达（始终同时显示文字）；
 * - 未命中字典时原样回显 code；
 * - kind 提供域上下文前缀（如 'review'），解决跨域同码异义（批次 PENDING vs 复核 PENDING）：
 *   先查 `${kind}:${status}` 再回退裸 code。
 */
export interface StatusTagProps {
  /** 状态码（如 DRAFT / GENERATED / REV_GENERATED） */
  status: string;
  /** 域上下文（如 review / reversal），查 `${kind}:${status}` 优先 */
  kind?: string;
}

function StatusTag({ status, kind }: StatusTagProps) {
  const meta =
    (kind ? STATUS_DICTIONARY[`${kind}:${status}`] : undefined) ?? STATUS_DICTIONARY[status];
  // 胶囊形徽章（reference.html .badge：border-radius 999px）
  return <Tag color={meta?.color ?? 'default'} style={{ borderRadius: 999 }}>{meta?.label ?? status}</Tag>;
}

export default StatusTag;
