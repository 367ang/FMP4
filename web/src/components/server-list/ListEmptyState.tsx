import { Button, Empty } from 'antd';

/**
 * 列表空态两态（《规范》§8.6 / B 端方案 §5.3 第 2 条）：
 * - no-data：从未有数据，文案「暂无数据」+ 可选引导动作；
 * - no-result：筛选无结果，保留当前筛选条件，文案「未找到符合条件的数据」+「清空筛选条件」触发上层 reset。
 * 视觉沿用 antd Empty + skin（skin.css 对 .ant-empty 的既有微调），不引入插画资源文件。
 */
export interface ListEmptyStateNoDataProps {
  type: 'no-data';
  /** 引导动作文案（如「去新建」）；与 onAction 同时提供才渲染按钮 */
  actionLabel?: string;
  /** 引导动作回调 */
  onAction?: () => void;
}

export interface ListEmptyStateNoResultProps {
  type: 'no-result';
  /** 清空筛选条件（一般传 useUrlQueryState.reset） */
  onReset: () => void;
}

export type ListEmptyStateProps = ListEmptyStateNoDataProps | ListEmptyStateNoResultProps;

function ListEmptyState(props: ListEmptyStateProps) {
  if (props.type === 'no-result') {
    return (
      <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="未找到符合条件的数据">
        <Button onClick={props.onReset}>清空筛选条件</Button>
      </Empty>
    );
  }
  return (
    <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无数据">
      {props.actionLabel && props.onAction ? (
        <Button type="primary" onClick={props.onAction}>
          {props.actionLabel}
        </Button>
      ) : null}
      {/* 彩蛋占位（§10：空状态允许、一句、不戏谑账务；no-result 态保持聚焦清空筛选动作，不加 */}
      <div className="fmp4-empty-egg">从第一条配置开始</div>
    </Empty>
  );
}

export default ListEmptyState;
