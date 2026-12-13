import { SettingOutlined } from '@ant-design/icons';
import { Button, Checkbox, ConfigProvider, Divider, Dropdown, Space } from 'antd';
import { useState } from 'react';
import type { Key, ReactNode } from 'react';

/**
 * 列显隐设置（《规范》§8.4 / B 端方案 §5.3 第 1 条）：齿轮 Dropdown + Checkbox 控制列显隐；
 * 主标识列与操作列（alwaysVisible）不可隐藏；偏好持久化由 useColumnSettings 承担（键 fmp4-cols.<pageKey>）。
 *
 * 与 antd Table columns 的配合（页面侧用法）：
 *   const { hiddenKeys, toggleColumn, resetToDefault } = useColumnSettings(pageKey, columns);
 *   <TableColumnSettings options={columns} hiddenKeys={hiddenKeys} onToggle={toggleColumn} onResetToDefault={resetToDefault} />
 *   <Table columns={columns.filter((c) => !hiddenKeys.has(String(c.key)))} ... />
 * 即以 hiddenKeys 过滤传入 Table 的 columns，本组件不直接操作 Table。
 */
export interface ColumnSettingsColumn {
  /** 列 key（与 antd Table column.key 对应） */
  key: Key;
  /** 列标题（Checkbox 展示文本） */
  title: ReactNode;
  /** 主标识列/操作列置 true：禁止隐藏（《规范》§8.4） */
  alwaysVisible?: boolean;
}

/** 受控 Props：由 useColumnSettings 返回值驱动（hook 与组件均可单测） */
export interface TableColumnSettingsProps {
  /** 列配置（useColumnSettings 传入的同一数组，或页面直传） */
  options: readonly ColumnSettingsColumn[];
  /** 当前隐藏列 key 集合（String(key) 比较） */
  hiddenKeys: ReadonlySet<string>;
  /** 勾选/取消勾选回调（alwaysVisible 列的 Checkbox 禁用，不会触发） */
  onToggle: (key: Key) => void;
  /** 恢复默认：清空隐藏集（《规范》§8.4） */
  onResetToDefault: () => void;
}

function TableColumnSettings({ options, hiddenKeys, onToggle, onResetToDefault }: TableColumnSettingsProps) {
  const [open, setOpen] = useState(false);

  return (
    <ConfigProvider theme={{ token: { controlHeight: 28 } }}>
      {/* 密度（规范 §6）：操作列表头图标按钮走紧凑档 28px（§8.4，2026-12-13 修订自面板头右侧迁入） */}
      <Dropdown
        trigger={['click']}
        open={open}
        onOpenChange={setOpen}
        menu={{ items: [] }}
        popupRender={() => (
          /* 弹层形态（背景/边框/圆角/阴影/内边距）由 skin `.fmp4-col-settings-pop` 承担（§8.4） */
          <div className="fmp4-col-settings-pop" style={{ minWidth: 160 }}>
            <Space direction="vertical" size={4}>
              {options.map((col) => (
                <Checkbox
                  key={String(col.key)}
                  checked={!hiddenKeys.has(String(col.key))}
                  disabled={col.alwaysVisible}
                  onChange={() => onToggle(col.key)}
                >
                  {col.title}
                </Checkbox>
              ))}
            </Space>
            <Divider style={{ margin: '8px 0' }} />
            <Button
              type="link"
              size="small"
              onClick={() => {
                onResetToDefault();
                setOpen(false);
              }}
            >
              恢复默认
            </Button>
          </div>
        )}
      >
        <Button
          type="text"
          size="small"
          className="fmp4-col-settings-trigger"
          icon={<SettingOutlined />}
          aria-label="列设置"
          title="列设置"
        />
      </Dropdown>
    </ConfigProvider>
  );
}

export default TableColumnSettings;
