import { Pagination } from 'antd';

/**
 * 服务端分页条（§4.2 第 2 条）：
 * 仅做 UI 展示与翻页回调，取数交给上层（典型场景是结合 URL search params 触发查询）。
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
    <Pagination
      current={page}
      pageSize={pageSize}
      total={total}
      showSizeChanger
      showTotal={(t) => `共 ${t} 条`}
      disabled={disabled}
      onChange={onChange}
      style={{ marginTop: 16, textAlign: 'right' }}
    />
  );
}

export default ServerPagination;
