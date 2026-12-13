import { Button, ConfigProvider } from 'antd';
import { useState } from 'react';
import type { ReactNode } from 'react';

/**
 * 统一查询工具条（N5；reference.html 的紧凑档按钮行）：
 * 查询 / 重置 / 导出三枚按钮；导出可选——未传 onExport 时不显示。
 * 筛选字段（DayRangePicker、输入框等）由调用方以 children 注入。
 *
 * 密度（规范 §6）：工具条内控件走紧凑档 28px，通过嵌套 ConfigProvider 覆盖 controlHeight，
 * 不污染表单/配置器的默认档 32px。
 */
export interface ListToolbarProps {
  /** 提交查询 */
  onSearch: () => void;
  /** 重置：清空条件并恢复默认期间，由上层落地（一般对应 useUrlQueryState.reset） */
  onReset: () => void;
  /** 触发导出；不传则不显示导出按钮 */
  onExport?: () => void;
  /** 导出禁用（如事件账务未选事件）：按钮渲染为禁用态（不渲染 = 行为退化，故仍占位） */
  exportDisabled?: boolean;
  /** 查询中：查询按钮 loading、重置与导出禁用 */
  loading?: boolean;
  /** 导出中：导出按钮 loading */
  exporting?: boolean;
  /** 筛选字段（如 DayRangePicker / MonthRangePicker / 输入项） */
  children?: ReactNode;
  /**
   * 低频筛选条件（§8.3：控件 ≥6 启用折叠）：未传时行为与现有完全一致；
   * 传入后在按钮组后渲染「展开筛选/收起筛选」切换按钮，展开时本区显示低频条件。
   */
  advanced?: ReactNode;
}

function ListToolbar({ onSearch, onReset, onExport, exportDisabled, loading, exporting, children, advanced }: ListToolbarProps) {
  const [advancedOpen, setAdvancedOpen] = useState(false);

  return (
    <ConfigProvider theme={{ token: { controlHeight: 28 } }}>
      <div className="fmp4-toolbar">
        {children}
        <Button type="primary" onClick={onSearch} loading={loading}>
          查询
        </Button>
        <Button onClick={onReset} disabled={loading}>
          重置
        </Button>
        {onExport ? (
          <Button onClick={onExport} loading={exporting} disabled={exportDisabled || loading}>
            导出
          </Button>
        ) : null}
        {advanced ? (
          <>
            <Button onClick={() => setAdvancedOpen((open) => !open)}>
              {advancedOpen ? '收起筛选' : '展开筛选'}
            </Button>
            {advancedOpen ? advanced : null}
          </>
        ) : null}
      </div>
    </ConfigProvider>
  );
}

export default ListToolbar;
