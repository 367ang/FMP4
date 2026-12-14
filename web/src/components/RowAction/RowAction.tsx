import { Button } from 'antd';
import type { ReactNode } from 'react';

/**
 * 行操作语义色档（设计规范 §8.2，2026-12-08 决策采纳）：
 * - view（默认，次要灰 --fg-2，hover 升正文）：只读 / 穿透——详情、分录明细、穿透、样本预览、版本历史、引用查看；
 * - edit：可逆写操作——编辑、修改、复制、字段行/映射行等维护入口、发布、复核、重跑、立即执行；
 * - danger：危险动作（一律 ConfirmDangerModal 二次确认）——删除、停用、冻结、解冻、红冲、回滚。
 *
 * 形态对齐 reference.html `.ops .link`：链接式小按钮、hover 下划线；
 * 红线不变：文字始终在（颜色不作唯一区分），红色只表达「需要关注」。
 */
export type RowActionTone = 'view' | 'edit' | 'danger';

export interface RowActionProps {
  /** 语义色档，默认 view（查看/穿透类） */
  tone?: RowActionTone;
  onClick?: () => void;
  disabled?: boolean;
  /** 悬停说明（可选；disabled 时浏览器可能不展示） */
  title?: string;
  /** 测试锚点（data-testid），可选 */
  testId?: string;
  /** 无障碍名称覆盖（可选；默认取 children 文本） */
  ariaLabel?: string;
  children: ReactNode;
}

function RowAction({ tone = 'view', onClick, disabled, title, testId, ariaLabel, children }: RowActionProps) {
  return (
    <Button
      type="link"
      size="small"
      className={`fmp4-rowaction fmp4-rowaction--${tone}`}
      onClick={onClick}
      disabled={disabled}
      title={title}
      data-testid={testId}
      aria-label={ariaLabel}
    >
      {children}
    </Button>
  );
}

export default RowAction;
