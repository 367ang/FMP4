import { Space, Typography } from 'antd';

import AmountText from '@/components/AmountText';

/**
 * 科目余额表与科目明细账两页共用的展示件（工单 05 收口提取）：
 * 方向字典（与后端 BalanceDirection.label() 逐字一致，由 IT 对齐）、
 * 余额单元格（「方向 + 绝对金额」）、科目单元格（「编码 名称」）。
 */

/** 余额方向字典：DEBIT 借 / CREDIT 贷 / ZERO 平 */
export const DIRECTION_LABEL: Record<string, string> = { DEBIT: '借', CREDIT: '贷', ZERO: '平' };

/** 余额单元格：「方向 + 绝对金额」（AmountText 右对齐格式化） */
export function balanceCell(direction: string | undefined, amount: string | null | undefined) {
  return (
    <Space size={4}>
      <Typography.Text type="secondary">{DIRECTION_LABEL[direction ?? 'ZERO'] ?? '平'}</Typography.Text>
      <AmountText value={amount ?? null} />
    </Space>
  );
}

/** 科目单元格：「编码 名称」（无编码为空） */
export function subjectCell(code: string | null | undefined, name: string | null | undefined) {
  if (!code) return null;
  return (
    <span>
      <Typography.Text>{code}</Typography.Text>{' '}
      <Typography.Text type="secondary">{name}</Typography.Text>
    </span>
  );
}
