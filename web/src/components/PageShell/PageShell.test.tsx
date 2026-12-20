import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import PageShell from './PageShell';

describe('PageShell（页面骨架）', () => {
  it('渲染 h1 标题与描述，并承载子内容', () => {
    render(
      <PageShell title="凭证查询" description="查询日期跨度最多 31 天">
        <div>内容</div>
      </PageShell>,
    );

    expect(screen.getByRole('heading', { level: 1, name: '凭证查询' })).toBeInTheDocument();
    expect(screen.getByText('查询日期跨度最多 31 天')).toBeInTheDocument();
    expect(screen.getByText('内容')).toBeInTheDocument();
  });

  it('可选 extra 渲染在页头右侧', () => {
    render(
      <PageShell title="科目余额表" extra={<button type="button">导出</button>}>
        <div>内容</div>
      </PageShell>,
    );

    expect(screen.getByRole('button', { name: '导出' })).toBeInTheDocument();
  });

  it('可选 className 与基础类名合并，供页面级页头排布覆盖', () => {
    const { container } = render(
      <PageShell className="fmp4-subject-page" title="科目管理">
        <div>内容</div>
      </PageShell>,
    );

    expect(container.firstChild).toHaveClass('fmp4-page-shell', 'fmp4-subject-page');
  });
});
