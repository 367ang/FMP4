import { Pagination } from 'antd';

/**
 * 服务端分页条（§4.2 第 2 条；形态对齐 reference.html `.table-footer`）：
 * - 左侧「共 N 条」，右侧分页；
 * - 仅做 UI 展示与翻页回调，取数交给上层（典型场景是结合 URL search params 触发查询）；
 * - 放在 `Panel` 内表格之后，形成面板底栏。
 */
export interface ServerPaginationProps {
  page: number;
  pageSize: number;
  total: number;
  onChange: (page: number, pageSize: number) => void;
  disabled?: boolean;
}

function ServerPagination({ page, pageSize, total, onChange, disabled }: ServerPaginationProps) {
  return (
    <div className="fmp4-table-footer">
      <span className="fmp4-table-total">共 {total} 条</span>
      <Pagination
        size="small"
        current={page}
        pageSize={pageSize}
        total={total}
        showSizeChanger
        showQuickJumper
        disabled={disabled}
        onChange={onChange}
      />
    </div>
  );
}

export default ServerPagination;
