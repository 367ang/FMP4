import { Typography } from 'antd';

import type { FormatAmountOptions } from './formatAmount';
import { formatAmount } from './formatAmount';

/**
 * 金额文本展示（§4.2 第 2/7 条）：
 * - 仅做格式化展示，不运算；
 * - 输入为十进制字符串，禁止 number；
 * - 右对齐、等宽数字、保留两位小数、千分位分隔。
 */
export interface AmountTextProps extends FormatAmountOptions {
  /** 十进制金额字符串（如 "1234.50"）。null/undefined/'' 显示占位符。 */
  value: string | null | undefined;
  /** 是否使用强调样式（多用于合计） */
  strong?: boolean;
}

function AmountText({ value, strong, ...formatOptions }: AmountTextProps) {
  const text = formatAmount(value, formatOptions);
  return (
    <Typography.Text
      strong={strong}
      style={{
        display: 'inline-block',
        textAlign: 'right',
        fontVariantNumeric: 'tabular-nums',
        minWidth: '8ch',
      }}
      data-testid="amount-text"
    >
      {text}
    </Typography.Text>
  );
}

export default AmountText;
