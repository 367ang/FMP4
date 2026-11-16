import { Tag } from 'antd';

import { STATUS_DICTIONARY } from './statusDictionary';

/**
 * 状态徽标（设计规范 §7/§8）：
 * - 状态字典内置为全局唯一来源（./statusDictionary），页面禁止另写状态→颜色映射；
 * - 颜色不作唯一状态表达（始终同时显示文字）；
 * - 未命中字典时原样回显 code。
 */
export interface StatusTagProps {
  /** 状态码（如 DRAFT / GENERATED / REV_GENERATED） */
  status: string;
}

function StatusTag({ status }: StatusTagProps) {
  const meta = STATUS_DICTIONARY[status];
  return <Tag color={meta?.color ?? 'default'}>{meta?.label ?? status}</Tag>;
}

export default StatusTag;
