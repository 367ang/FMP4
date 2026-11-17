import { Button, Card, Empty, Input, Radio, Select, Space, Typography } from 'antd';
import type { CSSProperties, ReactNode } from 'react';

import type {
  ConditionFieldMeta,
  ConditionGroupNode,
  ConditionLeafNode,
  ConditionLogic,
  ConditionOperator,
  ConditionTreeNode,
} from './types';
import { isNoValueOperator, OPERATOR_LABELS, operatorsForFieldType } from './types';

/**
 * 条件树编辑器（全局可复用组件，P2-10，概要设计 §4.3）：
 * - 支持 AND/OR 嵌套组与叶子条件；
 * - 字段名从元数据（GET /api/v1/filter-fields）选择，操作符按字段类型过滤；
 * - BETWEEN 两值、IN 多值输入，IS_NULL/NOT_NULL 无需条件值。
 *
 * <p>受控组件：{@code value} 为当前树（根组），变更通过 {@code onChange} 回传。
 * 字段元数据由调用方获取后传入（本组件不直接请求后端，便于复用与测试）。
 */
export interface ConditionTreeEditorProps {
  /** 字段元数据白名单（调用方从 GET /api/v1/filter-fields 获取） */
  fields: ConditionFieldMeta[];
  /** 当前条件树（根组） */
  value: ConditionGroupNode;
  /** 树变更回调 */
  onChange?: (value: ConditionGroupNode) => void;
  /** 是否禁用编辑（如冻结配置只读） */
  disabled?: boolean;
}

/** 树内本地节点 key 序列（不参与持久化） */
let idSeq = 0;
function nextId(): string {
  idSeq += 1;
  return `node-${idSeq}`;
}

function emptyLeaf(): ConditionLeafNode {
  return { kind: 'leaf', id: nextId() };
}

function emptyGroup(): ConditionGroupNode {
  return { kind: 'group', id: nextId(), logic: 'AND', children: [] };
}

/** 替换指定下标子节点，返回新组（不修改入参） */
function replaceChild(
  group: ConditionGroupNode,
  index: number,
  child: ConditionTreeNode,
): ConditionGroupNode {
  const children = group.children.slice();
  children[index] = child;
  return { ...group, children };
}

/** 在 path 指向的组末尾插入子节点（path 为空表示根组） */
function insertChild(
  group: ConditionGroupNode,
  path: number[],
  child: ConditionTreeNode,
): ConditionGroupNode {
  if (path.length === 0) {
    return { ...group, children: [...group.children, child] };
  }
  const [index, ...rest] = path;
  const target = group.children[index];
  if (!target || target.kind !== 'group') return group;
  return replaceChild(group, index, insertChild(target, rest, child));
}

/** 删除 path 指向的子节点 */
function removeChildAt(group: ConditionGroupNode, path: number[]): ConditionGroupNode {
  if (path.length === 1) {
    return { ...group, children: group.children.filter((_, i) => i !== path[0]) };
  }
  const [index, ...rest] = path;
  const target = group.children[index];
  if (!target || target.kind !== 'group') return group;
  return replaceChild(group, index, removeChildAt(target, rest));
}

/** 更新 path 指向的子节点 */
function updateChildAt(
  group: ConditionGroupNode,
  path: number[],
  updater: (node: ConditionTreeNode) => ConditionTreeNode,
): ConditionGroupNode {
  if (path.length === 1) {
    return replaceChild(group, path[0], updater(group.children[path[0]]));
  }
  const [index, ...rest] = path;
  const target = group.children[index];
  if (!target || target.kind !== 'group') return group;
  return replaceChild(group, index, updateChildAt(target, rest, updater));
}

/** 字段选项文案：字段名 + 说明（若有） */
function fieldOptionLabel(field: ConditionFieldMeta): string {
  const note = field.description ?? field.fieldType;
  return note ? `${field.fieldName} · ${note}` : field.fieldName;
}

/** 组逻辑徽章语义色（reference .ctree-op：AND=info、OR=warning，文字始终可见） */
const LOGIC_BADGE_STYLE: Record<ConditionLogic, CSSProperties> = {
  AND: { color: 'var(--info)', background: 'var(--info-bg)', border: '1px solid var(--info-bd)' },
  OR: { color: 'var(--warning)', background: 'var(--warning-bg)', border: '1px solid var(--warning-bd)' },
};

interface Handlers {
  addLeaf: (path: number[]) => void;
  addGroup: (path: number[]) => void;
  removeNode: (path: number[]) => void;
  updateNode: (path: number[], updater: (node: ConditionTreeNode) => ConditionTreeNode) => void;
}

function ConditionTreeEditor({ fields, value, onChange, disabled }: ConditionTreeEditorProps) {
  const handlers: Handlers = {
    addLeaf: (path) => onChange?.(insertChild(value, path, emptyLeaf())),
    addGroup: (path) => onChange?.(insertChild(value, path, emptyGroup())),
    removeNode: (path) => onChange?.(removeChildAt(value, path)),
    updateNode: (path, updater) => {
      // path 为空表示更新根组自身（如根组逻辑）
      if (path.length === 0) {
        onChange?.(updater(value) as ConditionGroupNode);
        return;
      }
      onChange?.(updateChildAt(value, path, updater));
    },
  };

  return (
    <GroupView node={value} path={[]} isRoot fields={fields} disabled={disabled} handlers={handlers} />
  );
}

function GroupView({
  node,
  path,
  isRoot,
  fields,
  disabled,
  handlers,
}: {
  node: ConditionGroupNode;
  path: number[];
  isRoot: boolean;
  fields: ConditionFieldMeta[];
  disabled?: boolean;
  handlers: Handlers;
}) {
  return (
    <div data-testid={isRoot ? 'condition-tree' : 'condition-group'}>
      <Card
        size="small"
        title={isRoot ? '条件树' : '子条件组'}
        extra={
          !isRoot ? (
            <Button size="small" danger disabled={disabled} onClick={() => handlers.removeNode(path)}>
              删除子组
            </Button>
          ) : null
        }
      >
        <Space wrap style={{ marginBottom: 8 }}>
          <span
            data-testid="logic-badge"
            style={{
              display: 'inline-flex',
              padding: '1px 8px',
              borderRadius: 'var(--radius)',
              fontSize: 11,
              fontWeight: 600,
              letterSpacing: '0.05em',
              ...LOGIC_BADGE_STYLE[node.logic],
            }}
          >
            {node.logic}
          </span>
          <Typography.Text type="secondary">组内逻辑</Typography.Text>
          <Radio.Group
            size="small"
            optionType="button"
            buttonStyle="solid"
            value={node.logic}
            disabled={disabled}
            onChange={(e) =>
              handlers.updateNode(path, (n) =>
                n.kind === 'group' ? { ...n, logic: e.target.value as ConditionLogic } : n,
              )
            }
            options={[
              { label: '且（AND）', value: 'AND' },
              { label: '或（OR）', value: 'OR' },
            ]}
          />
          <Button size="small" type="dashed" disabled={disabled} onClick={() => handlers.addLeaf(path)}>
            添加条件
          </Button>
          <Button size="small" type="dashed" disabled={disabled} onClick={() => handlers.addGroup(path)}>
            添加子组
          </Button>
        </Space>
        {node.children.length === 0 ? (
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description="暂无条件，点击「添加条件」或「添加子组」"
          />
        ) : (
          <Space direction="vertical" size={8} style={{ width: '100%' }}>
            {node.children.map((child, index) => (
              <TreeNodeView
                key={child.id}
                node={child}
                path={[...path, index]}
                fields={fields}
                disabled={disabled}
                handlers={handlers}
              />
            ))}
          </Space>
        )}
      </Card>
    </div>
  );
}

function TreeNodeView({
  node,
  path,
  fields,
  disabled,
  handlers,
}: {
  node: ConditionTreeNode;
  path: number[];
  fields: ConditionFieldMeta[];
  disabled?: boolean;
  handlers: Handlers;
}) {
  if (node.kind === 'group') {
    return (
      <GroupView
        node={node}
        path={path}
        isRoot={false}
        fields={fields}
        disabled={disabled}
        handlers={handlers}
      />
    );
  }
  return <LeafView node={node} path={path} fields={fields} disabled={disabled} handlers={handlers} />;
}

function LeafView({
  node,
  path,
  fields,
  disabled,
  handlers,
}: {
  node: ConditionLeafNode;
  path: number[];
  fields: ConditionFieldMeta[];
  disabled?: boolean;
  handlers: Handlers;
}) {
  const fieldMeta = fields.find((field) => field.fieldName === node.fieldName);
  const operatorOptions = operatorsForFieldType(fieldMeta?.fieldType).map((operator) => ({
    value: operator,
    label: OPERATOR_LABELS[operator],
  }));

  return (
    <div data-testid="condition-leaf">
      <Card size="small">
        <Space wrap align="start">
          <div data-testid="field-select">
            <Typography.Text type="secondary">字段</Typography.Text>{' '}
            <Select
              size="small"
              showSearch
              optionFilterProp="label"
              placeholder="选择字段"
              style={{ minWidth: 220 }}
              value={node.fieldName}
              disabled={disabled}
              options={fields.map((field) => ({
                value: field.fieldName,
                label: fieldOptionLabel(field),
              }))}
              onChange={(fieldName: string) =>
                handlers.updateNode(path, (n) =>
                  n.kind === 'leaf'
                    ? { ...n, fieldName, operator: undefined, value: undefined }
                    : n,
                )
              }
            />
          </div>
          <div data-testid="operator-select">
            <Typography.Text type="secondary">操作符</Typography.Text>{' '}
            <Select
              size="small"
              placeholder="选择操作符"
              style={{
                minWidth: 120,
                fontFamily: 'ui-monospace, "SF Mono", Menlo, monospace',
                fontSize: 12,
              }}
              value={node.operator}
              disabled={disabled}
              options={operatorOptions}
              onChange={(operator: ConditionOperator) =>
                handlers.updateNode(path, (n) =>
                  n.kind === 'leaf' ? { ...n, operator, value: undefined } : n,
                )
              }
            />
          </div>
          <ValueEditor node={node} path={path} disabled={disabled} handlers={handlers} />
          <Button size="small" danger disabled={disabled} onClick={() => handlers.removeNode(path)}>
            删除
          </Button>
        </Space>
      </Card>
    </div>
  );
}

function ValueEditor({
  node,
  path,
  disabled,
  handlers,
}: {
  node: ConditionLeafNode;
  path: number[];
  disabled?: boolean;
  handlers: Handlers;
}): ReactNode {
  const setValue = (value: string | undefined) =>
    handlers.updateNode(path, (n) => (n.kind === 'leaf' ? { ...n, value } : n));

  if (node.operator === 'BETWEEN') {
    const [min = '', max = ''] = (node.value ?? '').split(',');
    return (
      <div data-testid="value-area">
        <Space>
          <Input
            data-testid="value-min"
            size="small"
            placeholder="最小值"
            style={{ width: 120, fontVariantNumeric: 'tabular-nums' }}
            value={min}
            disabled={disabled}
            onChange={(e) => setValue([e.target.value, max].join(','))}
          />
          <Typography.Text type="secondary">至</Typography.Text>
          <Input
            data-testid="value-max"
            size="small"
            placeholder="最大值"
            style={{ width: 120, fontVariantNumeric: 'tabular-nums' }}
            value={max}
            disabled={disabled}
            onChange={(e) => setValue([min, e.target.value].join(','))}
          />
        </Space>
      </div>
    );
  }

  if (node.operator === 'IN') {
    return (
      <div data-testid="value-area">
        <div data-testid="value-list">
          <Select
            mode="tags"
            size="small"
            placeholder="输入值后回车"
            style={{ minWidth: 220, fontVariantNumeric: 'tabular-nums' }}
            value={(node.value ?? '').split(',').filter(Boolean)}
            disabled={disabled}
            onChange={(values: string[]) => setValue(values.join(','))}
          />
        </div>
      </div>
    );
  }

  if (node.operator && isNoValueOperator(node.operator)) {
    return (
      <div data-testid="value-area">
        <Typography.Text type="secondary">无需条件值（IS_NULL/NOT_NULL）</Typography.Text>
      </div>
    );
  }

  if (node.operator) {
    return (
      <div data-testid="value-area">
        <Input
          data-testid="value-single"
          size="small"
          placeholder="条件值"
          style={{ width: 160, fontVariantNumeric: 'tabular-nums' }}
          value={node.value ?? ''}
          disabled={disabled}
          onChange={(e) => setValue(e.target.value)}
        />
      </div>
    );
  }

  return (
    <div data-testid="value-area">
      <Typography.Text type="secondary">请先选择操作符</Typography.Text>
    </div>
  );
}

export default ConditionTreeEditor;
