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
  /**
   * 固定可视区模式（§8.4 增补，B2 修订轮）：页面占满视口剩余高度、页面级不出现纵向滚动，
   * 表格体在面板内滚动、分页底栏钉在面板底部；布局样式见 skin.css `.fmp4-page-shell--fill`。
  */
  fill?: boolean;
  /** 页面级布局扩展（可选）：用于个别页面调整页头排布等 */
  className?: string;
  children?: ReactNode;
}

function PageShell({ title, description, extra, fill, className, children }: PageShellProps) {
  const shellClassName = ['fmp4-page-shell', fill ? 'fmp4-page-shell--fill' : '', className].filter(Boolean).join(' ');

  return (
    <div className={shellClassName}>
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
