import type { ReactNode } from 'react';

/**
 * 操作列容器（设计规范 §8.2；形态对齐 reference.html `.ops`）：
 * flex + 10px 间距 + nowrap，行内混排 view/edit/danger 三档 RowAction。
 */
function RowActions({ children }: { children: ReactNode }) {
  return <div className="fmp4-ops">{children}</div>;
}

export default RowActions;
