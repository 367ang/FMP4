import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';

import Panel from './Panel';

describe('Panel（面板）', () => {
  it('默认表格面板：无标题、body flush', () => {
    const { container } = render(
      <Panel>
        <table />
      </Panel>,
    );

    expect(container.querySelector('.fmp4-panel')).not.toBeNull();
    expect(container.querySelector('.fmp4-panel-head')).toBeNull();
    expect(container.querySelector('.fmp4-panel-body')?.className).toContain('is-flush');
  });

  it('padded + title/extra：渲染分节头与内边距 body', () => {
    const { container } = render(
      <Panel title="分录行" extra="2 行" padded>
        <span>内容</span>
      </Panel>,
    );

    expect(screen.getByText('分录行')).toBeInTheDocument();
    expect(screen.getByText('2 行')).toBeInTheDocument();
    expect(container.querySelector('.fmp4-panel-body')?.className).not.toContain('is-flush');
  });
});
