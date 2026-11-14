import { Tag } from 'antd';

/**
 * 状态徽标（§4.2 第 2 条）：
 * - 颜色映射可配置，不硬编码业务字典；
 * - 颜色不作为唯一状态表达（始终同时显示文字）。
 */
export interface StatusMeta {
  /** 展示文案 */
  label: string;
  /** AntD Tag 颜色（预设色或十六进制） */
  color?: string;
}

export interface StatusTagProps {
  /** 状态码（如 NEW / GENERATED / GENERATED_ERROR / REV_GENERATED 等） */
  status: string;
  /** 状态字典：code → 展示元数据。未命中时使用默认样式回显 code。 */
  mapping: Record<string, StatusMeta>;
}

function StatusTag({ status, mapping }: StatusTagProps) {
  const meta = mapping[status];
  const label = meta?.label ?? status;
  const color = meta?.color ?? 'default';
  return <Tag color={color}>{label}</Tag>;
}

export default StatusTag;
