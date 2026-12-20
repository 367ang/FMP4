import { describe, expect, it } from 'vitest';

import { buildAntdTheme } from './antdTheme';

describe('buildAntdTheme（双主题映射）', () => {
  it('亮主题：Geist 色板与紧凑表格 token', () => {
    const theme = buildAntdTheme(false);
    expect(theme.token?.colorPrimary).toBe('#0070f3');
    expect(theme.token?.colorBgLayout).toBe('#ffffff');
    expect(theme.token?.borderRadius).toBe(6);
    // 表头底色 --bg-subtle（§8.4 增补，B2 修订轮）：亮 #fafafa / 暗 #0a0b0c
    expect(theme.components?.Table?.headerBg).toBe('#fafafa');
    expect(theme.components?.Table?.headerSortActiveBg).toBe('#fafafa');
    expect(theme.components?.Table?.cellFontSizeSM).toBe(13);
  });

  it('暗主题：Linear 色板与 8px 圆角', () => {
    const theme = buildAntdTheme(true);
    expect(theme.token?.colorPrimary).toBe('#5e6ad2');
    expect(theme.token?.colorBgLayout).toBe('#08090a');
    expect(theme.token?.colorBgContainer).toBe('#0f1011');
    expect(theme.token?.borderRadius).toBe(8);
  });

  it('主按钮不使用 colorPrimary 作底色：primaryShadow 为 none（底色由 skin.css --btn-bg 承载）', () => {
    for (const isDark of [false, true]) {
      const theme = buildAntdTheme(isDark);
      expect(theme.components?.Button?.primaryShadow).toBe('none');
    }
  });

  it('选中的一级菜单标题用正文色，不用小字号对比度不足的 accent', () => {
    expect(buildAntdTheme(false).components?.Menu?.subMenuItemSelectedColor).toBe('#171717');
    expect(buildAntdTheme(true).components?.Menu?.subMenuItemSelectedColor).toBe('#f7f8f8');
  });
});
