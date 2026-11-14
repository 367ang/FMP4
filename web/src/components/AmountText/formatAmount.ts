/**
 * 金额格式化工具（§4.2 第 7 条、§10.1）：
 * - 仅以十进制字符串为输入，禁止用 number 做运算；
 * - 千分位分组、保留两位小数；
 * - 不四舍五入（金额展示遵循精度优先，多余位由后端在源头控制）。
 */

export interface FormatAmountOptions {
  /** 货币符号前缀，如 "¥"。默认无符号。 */
  currencySymbol?: string;
  /** 空值占位符。默认 '-' */
  placeholder?: string;
}

/**
 * 校验输入是否合法十进制金额字符串：可选负号 + 数字 + 可选小数部分。
 * 允许：`"1000"`、`"1000.00"`、`"-0.5"`、`"0"`、`" 1000.00 "`（前后空白忽略）。
 * 拒绝：`"abc"`、`"1.2.3"`、`""`、`"NaN"`、`"Infinity"`。
 */
export function isValidAmountString(value: string): boolean {
  return /^-?\d+(\.\d+)?$/.test(value.trim());
}

/**
 * 将十进制字符串规范化为「符号 + 整数部分 + 两位小数」三段。
 * 不在此做千分位插入，便于测试与复用。
 */
function splitAmount(value: string): { negative: boolean; intPart: string; fracPart: string } {
  const trimmed = value.trim();
  const negative = trimmed.startsWith('-');
  const body = negative ? trimmed.slice(1) : trimmed;
  const dot = body.indexOf('.');
  const intRaw = dot === -1 ? body : body.slice(0, dot);
  const fracRaw = dot === -1 ? '' : body.slice(dot + 1);
  // 去除前导零，但保留单个 0
  const intPart = intRaw.replace(/^0+(?=\d)/, '') || '0';
  // 截断或补零到两位（不四舍五入）
  const fracPart = (fracRaw + '00').slice(0, 2);
  return { negative, intPart, fracPart };
}

/** 给整数字符串插入千分位分隔符 */
function addThousandsSeparator(intPart: string): string {
  return intPart.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

/**
 * 格式化十进制金额字符串为「千分位 + 两位小数」展示形式。
 * - 非法输入返回占位符；
 * - 示例：`"0"` → `"0.00"`；`"-1234567.891"` → `"-1,234,567.89"`（截断，不舍入）。
 */
export function formatAmount(
  value: string | null | undefined,
  options: FormatAmountOptions = {},
): string {
  const { currencySymbol = '', placeholder = '-' } = options;
  if (value === null || value === undefined || value === '') return placeholder;
  if (!isValidAmountString(value)) return placeholder;
  const { negative, intPart, fracPart } = splitAmount(value);
  const grouped = addThousandsSeparator(intPart);
  return `${currencySymbol}${negative ? '-' : ''}${grouped}.${fracPart}`;
}
