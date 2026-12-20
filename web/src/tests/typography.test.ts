/// <reference types="node" />
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import { describe, expect, it } from 'vitest';

const globalCss = readFileSync(resolve(process.cwd(), 'src/styles/global.css'), 'utf8');
const skinCss = readFileSync(resolve(process.cwd(), 'src/styles/skin.css'), 'utf8');

function ruleBody(css: string, selector: string): string {
  const start = css.indexOf(`${selector} {`);
  expect(start).toBeGreaterThanOrEqual(0);
  const end = css.indexOf('}', start);
  return css.slice(start, end + 1);
}

describe('字号阶梯（设计规范 §5）', () => {
  it('global.css 定义六档语义字号 token', () => {
    const tokens: Record<string, string> = {
      '--text-hint': '11px',
      '--text-aux': '12px',
      '--text-data': '13px',
      '--text-body': '14px',
      '--text-section': '15px',
      '--text-page-title': '20px',
    };
    for (const [token, value] of Object.entries(tokens)) {
      expect(globalCss).toContain(`${token}: ${value};`);
    }
  });

  it('导航一级、二级、浮层与面包屑取 13px 数据档，一级默认 --fg-2 且无中文字距', () => {
    const submenuTitle = ruleBody(skinCss, '.fmp4-nav .ant-menu-submenu-title');
    expect(submenuTitle).toContain('font-size: var(--text-data);');
    expect(submenuTitle).toContain('color: var(--fg-2);');
    expect(submenuTitle).toContain('letter-spacing: normal;');

    for (const selector of [
      '.fmp4-nav .ant-menu-item',
      '.fmp4-nav-popup .ant-menu-item',
      'body.fmp4-skin .ant-breadcrumb',
    ]) {
      expect(ruleBody(skinCss, selector)).toContain('font-size: var(--text-data);');
    }
  });

  it('皮肤层字号使用语义 token，不再散落 11–15px 与 20px 字面量', () => {
    const literals = (skinCss.match(/font-size:\s*[^;]+;/g) ?? []).map((value) =>
      value.replace('font-size:', '').replace(';', '').trim(),
    );
    // 两处 16px 为既有特殊值：错误块关闭符号（字号兼作图标的尺寸）与登录页品牌标题。
    expect(literals.filter((value) => !value.startsWith('var('))).toEqual(['16px', '16px']);
  });
});
