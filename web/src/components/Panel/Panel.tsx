import type { ReactNode } from 'react';

/**
 * 面板（设计规范 §8，reference `.panel`）：1px 边框、无阴影、圆角、overflow hidden。
 * - 表格面板：不传 padded（body 无内边距，表格全出血 + 底栏）；
 * - 表单/内容面板：padded，body 16px 内边距；
 * - 需要分节标题时传 title/extra。
 */
export interface PanelProps {
  /** 面板标题（14/600） */
  title?: ReactNode;
  /** 标题右侧附加信息（12 fg-3） */
  extra?: ReactNode;
  /** 是否给 body 加 16px 内边距；默认 false（表格面板） */
  padded?: boolean;
  className?: string;
  children?: ReactNode;
}

function Panel({ title, extra, padded, className, children }: PanelProps) {
  return (
    <section className={className ? `fmp4-panel ${className}` : 'fmp4-panel'}>
      {title || extra ? (
        <div className="fmp4-panel-head">
          <span className="fmp4-panel-title">{title}</span>
          {extra ? <span className="fmp4-panel-extra">{extra}</span> : null}
        </div>
      ) : null}
      <div className={padded ? 'fmp4-panel-body' : 'fmp4-panel-body is-flush'}>{children}</div>
    </section>
  );
}

export default Panel;
