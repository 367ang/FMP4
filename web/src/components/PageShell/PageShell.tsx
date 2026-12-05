import type { ReactNode } from 'react';

/**
 * 页面骨架（设计规范 §8）：页头（20/600 标题 + 13 fg-3 描述）+ 内容区。
 * 页面一律用它包住内容，替代“页面级 Card + Typography.Title”的旧写法。
 */
export interface PageShellProps {
  /** 页面标题（h1，20px/600） */
  title: ReactNode;
  /** 页面描述（13px，--fg-3）；原页面里的 Typography.Paragraph 提示迁到这里 */
  description?: ReactNode;
  /** 页头右侧附加操作（可选） */
  extra?: ReactNode;
  children?: ReactNode;
}

function PageShell({ title, description, extra, children }: PageShellProps) {
  return (
    <div className="fmp4-page-shell">
      <div className="fmp4-page-head">
        <h1 className="fmp4-page-title">{title}</h1>
        {description ? <p className="fmp4-page-desc">{description}</p> : null}
        {extra ? <div className="fmp4-page-extra">{extra}</div> : null}
      </div>
      {children}
    </div>
  );
}

export default PageShell;
