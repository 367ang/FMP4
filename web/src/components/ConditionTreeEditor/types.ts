/**
 * 条件树编辑器共享类型与操作符过滤表（P2-10，概要设计 §4.3）。
 *
 * <p>操作符按字段类型过滤：NUMBER/DECIMAL 支持 GT/GE/LT/LE/BETWEEN；
 * CHAR 支持 LIKE/CONTAINS；所有类型通用 EQ/NE/IN/IS_NULL/NOT_NULL。
 * BETWEEN 两值、IN 多值均以半角逗号分隔存于 {@link ConditionLeafNode.value}，与后端契约一致。
 */

/** 组内子项间逻辑（与契约 FilterGroup.logic 一致） */
export type ConditionLogic = 'AND' | 'OR';

/** 类型化操作符（与契约 FilterCondition.operator 一致） */
export type ConditionOperator =
  | 'EQ'
  | 'NE'
  | 'GT'
  | 'GE'
  | 'LT'
  | 'LE'
  | 'BETWEEN'
  | 'IN'
  | 'LIKE'
  | 'CONTAINS'
  | 'IS_NULL'
  | 'NOT_NULL';

/** 字段值类型（与契约 FilterFieldMetaResponse.fieldType 一致） */
export type ConditionFieldType = 'CHAR' | 'NUMBER' | 'DECIMAL' | 'DATE' | 'BOOLEAN';

/**
 * 字段元数据（与契约 FilterFieldMetaResponse 一致）。
 * 说明：schema.d.ts 由 openapi-typescript 生成，本票未重新生成；
 * 后续运行 scripts/gen-api.sh 后可替换为 components['schemas']['FilterFieldMetaResponse']。
 */
export interface ConditionFieldMeta {
  id?: number;
  fieldName: string;
  fieldType?: ConditionFieldType;
  description?: string | null;
}

/** 叶子条件（id 为树内本地 key，非后端主键） */
export interface ConditionLeafNode {
  kind: 'leaf';
  id: string;
  fieldName?: string;
  operator?: ConditionOperator;
  /** 条件值：BETWEEN 两值以半角逗号分隔；IN 逗号分隔多值；IS_NULL/NOT_NULL 为空 */
  value?: string;
}

/** 条件组节点（可嵌套；根节点即条件组头，其 logic 与头字段一致） */
export interface ConditionGroupNode {
  kind: 'group';
  id: string;
  logic: ConditionLogic;
  children: ConditionTreeNode[];
}

export type ConditionTreeNode = ConditionLeafNode | ConditionGroupNode;

/** 空值操作符：不需要条件值（账务红线第 7 条：空值只由 IS_NULL/NOT_NULL 处理） */
export const NO_VALUE_OPERATORS: readonly ConditionOperator[] = ['IS_NULL', 'NOT_NULL'];

/** 操作符展示顺序（过滤时保持该顺序） */
const OPERATOR_ORDER: readonly ConditionOperator[] = [
  'EQ',
  'NE',
  'GT',
  'GE',
  'LT',
  'LE',
  'BETWEEN',
  'IN',
  'LIKE',
  'CONTAINS',
  'IS_NULL',
  'NOT_NULL',
];

/** 通用操作符（所有字段类型可用） */
const COMMON_OPERATORS: readonly ConditionOperator[] = ['EQ', 'NE', 'IN', 'IS_NULL', 'NOT_NULL'];

/** NUMBER/DECIMAL 额外支持的大小比较操作符 */
const NUMERIC_OPERATORS: readonly ConditionOperator[] = [
  ...COMMON_OPERATORS,
  'GT',
  'GE',
  'LT',
  'LE',
  'BETWEEN',
];

/** CHAR 额外支持的字符串匹配操作符 */
const CHAR_OPERATORS: readonly ConditionOperator[] = [...COMMON_OPERATORS, 'LIKE', 'CONTAINS'];

export const OPERATOR_LABELS: Record<ConditionOperator, string> = {
  EQ: '等于',
  NE: '不等于',
  GT: '大于',
  GE: '大于等于',
  LT: '小于',
  LE: '小于等于',
  BETWEEN: '介于',
  IN: '属于',
  LIKE: '相似',
  CONTAINS: '包含',
  IS_NULL: '为空',
  NOT_NULL: '不为空',
};

export const FIELD_TYPE_LABELS: Record<ConditionFieldType, string> = {
  CHAR: '字符',
  NUMBER: '整数',
  DECIMAL: '数值',
  DATE: '日期',
  BOOLEAN: '布尔',
};

/** 操作符是否需要条件值 */
export function isNoValueOperator(operator: ConditionOperator): boolean {
  return NO_VALUE_OPERATORS.includes(operator);
}

/**
 * 按字段类型过滤可用操作符：
 * NUMBER/DECIMAL 支持大小比较与 BETWEEN；CHAR 支持 LIKE/CONTAINS；其余类型仅通用操作符。
 */
export function operatorsForFieldType(
  fieldType: ConditionFieldType | undefined,
): ConditionOperator[] {
  if (fieldType === 'NUMBER' || fieldType === 'DECIMAL') {
    return OPERATOR_ORDER.filter((op) => NUMERIC_OPERATORS.includes(op));
  }
  if (fieldType === 'CHAR') {
    return OPERATOR_ORDER.filter((op) => CHAR_OPERATORS.includes(op));
  }
  return OPERATOR_ORDER.filter((op) => COMMON_OPERATORS.includes(op));
}

/** 新建空条件树（根组 + 指定逻辑，无子节点） */
export function createConditionTree(logic: ConditionLogic = 'AND'): ConditionGroupNode {
  return { kind: 'group', id: 'root', logic, children: [] };
}
