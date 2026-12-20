import { theme as antdTheme } from 'antd';
import type { ThemeConfig } from 'antd';

/**
 * antd 5 双主题映射（设计规范 §4/§12）。
 *
 * 分层约定：
 * - 本文件只放 antd 能表达的 token：seed/alias（字面色值，供 antd 颜色算法派生）+ 组件 token；
 * - token 表达不了的形态（主按钮底色、表格底栏、弹层分栏、徽章三色等）在 `styles/skin.css`；
 * - 主按钮底色走 reference 的 `--btn-bg`（亮 #171717 / 暗 #5e6ad2），不用 `colorPrimary`；
 *   `colorPrimary` 只承担链接、焦点环、选中态、进行中/进度等强调语义。
 *
 * 值以 `docs/design/style-explorations/reference.html` 的 `:root` / `[data-theme="dark"]` 为准。
 */

/** 字体栈（设计规范 §5） */
export const FONT_FAMILY =
  'Inter, -apple-system, "SF Pro Text", "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif';

interface Palette {
  bg: string;
  bgSubtle: string;
  panel: string;
  fg: string;
  fg2: string;
  fg3: string;
  border: string;
  border2: string;
  accent: string;
  accentBright: string;
  accentWeak: string;
  success: string;
  warning: string;
  danger: string;
  info: string;
  radius: number;
  shadowPop: string;
}

const LIGHT: Palette = {
  bg: '#ffffff',
  bgSubtle: '#fafafa',
  panel: '#ffffff',
  fg: '#171717',
  fg2: '#666666',
  fg3: '#999999',
  border: '#eaeaea',
  border2: '#d4d4d4',
  accent: '#0070f3',
  accentBright: '#0070f3',
  accentWeak: 'rgba(0,112,243,0.10)',
  success: '#0e9f6e',
  warning: '#b45309',
  danger: '#ee0000',
  info: '#0070f3',
  radius: 6,
  shadowPop: '0 4px 16px rgba(0,0,0,0.12)',
};

const DARK: Palette = {
  bg: '#08090a',
  bgSubtle: '#0a0b0c',
  panel: '#0f1011',
  fg: '#f7f8f8',
  fg2: '#a8adb8',
  fg3: '#8a8f98',
  border: 'rgba(255,255,255,0.08)',
  border2: 'rgba(255,255,255,0.14)',
  accent: '#5e6ad2',
  accentBright: '#7170ff',
  accentWeak: 'rgba(94,106,210,0.18)',
  success: '#4cb782',
  warning: '#f2c94c',
  danger: '#eb5757',
  info: '#7170ff',
  radius: 8,
  shadowPop: '0 4px 24px rgba(0,0,0,0.6)',
};

/** 构建 antd 主题配置（亮/暗两套；theme 上下文已解析 system） */
export function buildAntdTheme(isDark: boolean): ThemeConfig {
  const p = isDark ? DARK : LIGHT;

  return {
    algorithm: isDark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
    token: {
      colorPrimary: p.accent,
      colorInfo: p.info,
      colorSuccess: p.success,
      colorWarning: p.warning,
      colorError: p.danger,
      // 链接走正文色（reference .link），强调色只留给焦点/选中/进行中
      colorLink: p.fg,
      colorLinkHover: p.fg,
      colorLinkActive: p.fg,
      colorText: p.fg,
      colorTextSecondary: p.fg2,
      colorTextTertiary: p.fg3,
      colorTextQuaternary: p.fg3,
      colorTextPlaceholder: p.fg3,
      colorBorder: p.border2,
      colorBorderSecondary: p.border,
      colorSplit: p.border,
      colorBgBase: p.bg,
      colorBgLayout: p.bg,
      colorBgContainer: p.panel,
      colorBgElevated: p.panel,
      colorBgSpotlight: isDark ? '#1a1b1d' : '#171717',
      colorFillSecondary: isDark ? 'rgba(255,255,255,0.06)' : '#fafafa',
      colorFillTertiary: isDark ? 'rgba(255,255,255,0.04)' : '#f5f5f5',
      colorFillQuaternary: isDark ? 'rgba(255,255,255,0.02)' : '#fafafa',
      borderRadius: p.radius,
      borderRadiusLG: p.radius,
      borderRadiusSM: 4,
      controlHeight: 32,
      fontSize: 14,
      fontFamily: FONT_FAMILY,
      controlOutline: 'transparent',
      controlOutlineWidth: 0,
      boxShadowSecondary: p.shadowPop,
      wireframe: false,
    },
    components: {
      Button: {
        fontWeight: 500,
        contentFontSize: 13,
        contentFontSizeSM: 12,
        contentFontSizeLG: 14,
        primaryShadow: 'none',
        defaultShadow: 'none',
        dangerShadow: 'none',
        defaultBg: p.panel,
        defaultColor: p.fg,
        defaultBorderColor: p.border2,
        defaultHoverBg: p.bgSubtle,
        defaultHoverColor: p.fg,
        defaultHoverBorderColor: p.border2,
        defaultActiveBg: p.bgSubtle,
        defaultActiveColor: p.fg,
        defaultActiveBorderColor: p.border2,
        dangerColor: p.danger,
        textTextColor: p.fg2,
        textTextHoverColor: p.fg,
        textTextActiveColor: p.fg,
        textHoverBg: p.bgSubtle,
        linkHoverBg: 'transparent',
        paddingInline: 12,
        paddingInlineSM: 10,
        paddingInlineLG: 16,
      },
      Table: {
        // 表头底色 --bg-subtle（§8.4 增补，B2 修订轮）：亮 #fafafa / 暗 #0a0b0c
        headerBg: p.bgSubtle,
        headerColor: p.fg2,
        headerSplitColor: 'transparent',
        // 排序激活/悬浮底色与表头同值，避免色块断层；激活列文字由 skin 升为 --fg 加重
        headerSortActiveBg: p.bgSubtle,
        headerSortHoverBg: p.bgSubtle,
        bodySortBg: 'transparent',
        rowHoverBg: p.bgSubtle,
        rowSelectedBg: p.accentWeak,
        rowSelectedHoverBg: p.accentWeak,
        borderColor: p.border,
        headerBorderRadius: 0,
        cellFontSize: 13,
        cellFontSizeMD: 13,
        cellFontSizeSM: 13,
        cellPaddingBlock: 8,
        cellPaddingInline: 14,
        cellPaddingBlockMD: 8,
        cellPaddingInlineMD: 14,
        cellPaddingBlockSM: 8,
        cellPaddingInlineSM: 14,
        footerBg: 'transparent',
        footerColor: p.fg2,
        stickyScrollBarBg: p.fg3,
      },
      Menu: {
        itemBg: p.bgSubtle,
        subMenuItemBg: p.bgSubtle,
        itemColor: p.fg2,
        itemHoverColor: p.fg,
        itemHoverBg: isDark ? 'rgba(255,255,255,0.03)' : 'rgba(0,0,0,0.02)',
        itemSelectedColor: p.fg,
        subMenuItemSelectedColor: p.fg,
        itemSelectedBg: p.panel,
        itemActiveBg: p.panel,
        itemHeight: 30,
        itemMarginInline: 0,
        itemMarginBlock: 1,
        itemBorderRadius: p.radius,
        itemPaddingInline: 8,
        iconSize: 14,
        iconMarginInlineEnd: 8,
        collapsedIconSize: 14,
        groupTitleColor: p.fg3,
        groupTitleFontSize: 11,
        groupTitleLineHeight: 1.5,
      },
      Tabs: {
        titleFontSize: 13,
        horizontalItemGutter: 4,
        horizontalItemPadding: '8px 12px',
        horizontalItemMargin: '0',
        itemColor: p.fg2,
        itemHoverColor: p.fg,
        itemSelectedColor: p.fg,
        itemActiveColor: p.fg,
        inkBarColor: isDark ? p.accentBright : p.fg,
      },
      Modal: {
        contentBg: p.panel,
        headerBg: p.panel,
        footerBg: p.panel,
        titleFontSize: 14,
        titleColor: p.fg,
        titleLineHeight: 1.5,
      },
      Drawer: {
        footerPaddingBlock: 12,
        footerPaddingInline: 16,
      },
      Card: {
        headerBg: 'transparent',
        headerFontSize: 14,
        headerHeight: 48,
        headerPadding: 16,
        bodyPadding: 16,
        bodyPaddingSM: 12,
        headerPaddingSM: 12,
        extraColor: p.fg2,
      },
      Form: {
        labelColor: p.fg2,
        labelFontSize: 13,
        labelHeight: 32,
        verticalLabelPadding: '0 0 6px',
        itemMarginBottom: 16,
      },
      Pagination: {
        itemBg: 'transparent',
        itemSize: 28,
        itemSizeSM: 24,
        itemActiveBg: 'transparent',
        itemLinkBg: 'transparent',
        itemInputBg: p.panel,
      },
      Descriptions: {
        labelBg: p.bgSubtle,
        labelColor: p.fg3,
        contentColor: p.fg,
        titleColor: p.fg,
        titleMarginBottom: 12,
        itemPaddingBottom: 8,
        itemPaddingEnd: 16,
        colonMarginRight: 8,
      },
      Alert: {
        defaultPadding: '10px 14px',
        withDescriptionPadding: '12px 14px',
        withDescriptionIconSize: 16,
      },
      Layout: {
        headerBg: p.bg,
        bodyBg: p.bg,
        siderBg: p.bgSubtle,
        headerHeight: 48,
        headerPadding: '0 24px',
        headerColor: p.fg,
      },
      Tag: {
        defaultBg: p.bgSubtle,
        defaultColor: p.fg2,
      },
      Message: {
        contentBg: p.panel,
        contentPadding: '8px 12px',
      },
    },
  };
}
