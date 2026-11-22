/**
 * 金额十进制字符串精确计算（手工凭证前端预检用）。
 *
 * <p>账务正确性红线 1：禁止浮点参与任何账务计算——本文件只用 BigInt 按分（两位小数）
 * 精确换算与求和；金额在 JSON 中一律十进制字符串传输。
 */

/** 正数十进制字符串（整数或最多两位小数，如 "100"、"100.5"、"100.55"） */
const POSITIVE_AMOUNT_PATTERN = /^\d+(\.\d{1,2})?$/;

/** 十进制字符串 → 分（BigInt）；调用方保证格式合法（先过 isValidPositiveAmount） */
function toCents(value: string): bigint {
  const [intPart, fracPart = ''] = value.split('.');
  return BigInt(intPart) * 100n + BigInt((fracPart + '00').slice(0, 2));
}

/** 分 → 两位小数十进制字符串 */
function centsToAmount(cents: bigint): string {
  const negative = cents < 0n;
  const abs = negative ? -cents : cents;
  return (negative ? '-' : '') + (abs / 100n).toString() + '.' + (abs % 100n).toString().padStart(2, '0');
}

/** 正数十进制字符串校验：非空、格式合法、且大于 0（后端「金额必须为正数」预检，红线 1） */
export function isValidPositiveAmount(value: string | undefined | null): boolean {
  if (!value) return false;
  const trimmed = value.trim();
  return POSITIVE_AMOUNT_PATTERN.test(trimmed) && toCents(trimmed) > 0n;
}

/** 一组（可能含空值/非法值）金额求和，返回两位小数十进制字符串；非法项按 0 计 */
export function sumAmounts(values: (string | undefined | null)[]): string {
  let total = 0n;
  for (const value of values) {
    if (value && POSITIVE_AMOUNT_PATTERN.test(value.trim())) {
      total += toCents(value.trim());
    }
  }
  return centsToAmount(total);
}

/** 两金额之差的绝对值（十进制字符串，两位小数） */
export function amountDifference(a: string, b: string): string {
  const diff = toCents(a) - toCents(b);
  return centsToAmount(diff < 0n ? -diff : diff);
}
