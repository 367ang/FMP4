import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';

import ConditionTreeEditor from './ConditionTreeEditor';
import type { ConditionFieldMeta, ConditionGroupNode } from './types';
import { createConditionTree, isNoValueOperator, operatorsForFieldType } from './types';

const FIELDS: ConditionFieldMeta[] = [
  { id: 1, fieldName: 'amount', fieldType: 'DECIMAL', description: '金额（本位币）' },
  { id: 2, fieldName: 'direction', fieldType: 'CHAR', description: '借贷方向（DR/CR）' },
  { id: 3, fieldName: 'trans_date', fieldType: 'DATE', description: '业务日期' },
];

function Harness() {
  const [tree, setTree] = useState<ConditionGroupNode>(createConditionTree('AND'));
  return (
    <>
      <ConditionTreeEditor fields={FIELDS} value={tree} onChange={setTree} />
      <output data-testid="tree">{JSON.stringify(tree)}</output>
    </>
  );
}

/** 打开指定 Select 下拉并返回可见面板（jsdom 下用 fireEvent 比 userEvent 快且稳定） */
async function openDropdown(container: HTMLElement, testId: string): Promise<HTMLElement> {
  const selector = within(container)
    .getByTestId(testId)
    .querySelector('.ant-select-selector') as HTMLElement;
  fireEvent.mouseDown(selector);
  return await waitFor(() => {
    const el = document.querySelector('.ant-select-dropdown:not(.ant-select-dropdown-hidden)');
    if (!el) throw new Error('未找到展开的下拉面板');
    return el as HTMLElement;
  });
}

/** 在下拉面板中点击指定选项 */
function pickOption(dropdown: HTMLElement, label: string) {
  fireEvent.click(within(dropdown).getByText(label));
}

/** 读取树 JSON 输出 */
function treeOut(): ConditionGroupNode {
  return JSON.parse(screen.getByTestId('tree').textContent ?? '{}') as ConditionGroupNode;
}

function clickButton(container: HTMLElement, name: RegExp) {
  fireEvent.click(within(container).getByRole('button', { name }));
}

describe('ConditionTreeEditor 嵌套编辑', { timeout: 20000 }, () => {
  it('支持添加/删除嵌套子组与叶子条件', () => {
    render(<Harness />);

    const root = screen.getByTestId('condition-tree');
    expect(screen.queryAllByTestId('condition-group')).toHaveLength(0);
    expect(screen.queryAllByTestId('condition-leaf')).toHaveLength(0);

    // 根组添加子组
    clickButton(root, /添加子组/);
    const childGroup = screen.getByTestId('condition-group');
    expect(screen.getAllByTestId('condition-group')).toHaveLength(1);

    // 子组内添加叶子条件
    clickButton(childGroup, /添加条件/);
    const leaf = screen.getByTestId('condition-leaf');
    expect(screen.getAllByTestId('condition-leaf')).toHaveLength(1);

    // 删除叶子条件（AntD 双字按钮会插入空格，用正则匹配）
    clickButton(leaf, /删\s*除/);
    expect(screen.queryAllByTestId('condition-leaf')).toHaveLength(0);

    // 删除子组
    clickButton(childGroup, /删除子组/);
    expect(screen.queryAllByTestId('condition-group')).toHaveLength(0);
  });

  it('根组逻辑可切换 AND/OR', () => {
    render(<Harness />);

    const root = screen.getByTestId('condition-tree');
    // 组逻辑徽章（AND=info/OR=warning，文字始终可见）跟随 logic 展示
    expect(within(root).getByTestId('logic-badge')).toHaveTextContent('AND');
    // AntD 单选按钮的原生 input 设置了 pointer-events:none，用 fireEvent 直接触发
    fireEvent.click(within(root).getByRole('radio', { name: '或（OR）' }));

    expect(treeOut().logic).toBe('OR');
    expect(within(root).getByTestId('logic-badge')).toHaveTextContent('OR');
  });
});

describe('ConditionTreeEditor 操作符按字段类型过滤', { timeout: 20000 }, () => {
  it('DECIMAL 展示大小比较与 BETWEEN；切到 CHAR 后展示 LIKE/CONTAINS', async () => {
    render(<Harness />);
    clickButton(screen.getByTestId('condition-tree'), /添加条件/);
    const leaf = screen.getByTestId('condition-leaf');

    // DECIMAL：有大小比较与 BETWEEN，无 LIKE/CONTAINS
    pickOption(await openDropdown(leaf, 'field-select'), 'amount · 金额（本位币）');
    let dropdown = await openDropdown(leaf, 'operator-select');
    expect(within(dropdown).getByText('介于')).toBeInTheDocument();
    expect(within(dropdown).getByText('大于')).toBeInTheDocument();
    expect(within(dropdown).queryByText('包含')).not.toBeInTheDocument();
    expect(within(dropdown).queryByText('相似')).not.toBeInTheDocument();
    pickOption(dropdown, '等于');

    // 切到 CHAR：有 LIKE/CONTAINS，无大小比较
    pickOption(await openDropdown(leaf, 'field-select'), 'direction · 借贷方向（DR/CR）');
    dropdown = await openDropdown(leaf, 'operator-select');
    expect(within(dropdown).getByText('包含')).toBeInTheDocument();
    expect(within(dropdown).getByText('相似')).toBeInTheDocument();
    expect(within(dropdown).queryByText('介于')).not.toBeInTheDocument();
    expect(within(dropdown).queryByText('大于')).not.toBeInTheDocument();
  });
});

describe('ConditionTreeEditor 条件值输入', { timeout: 20000 }, () => {
  it('BETWEEN 两个值以半角逗号合入 value', async () => {
    render(<Harness />);
    clickButton(screen.getByTestId('condition-tree'), /添加条件/);
    const leaf = screen.getByTestId('condition-leaf');

    pickOption(await openDropdown(leaf, 'field-select'), 'amount · 金额（本位币）');
    pickOption(await openDropdown(leaf, 'operator-select'), '介于');

    const area = within(leaf).getByTestId('value-area');
    fireEvent.input(within(area).getByTestId('value-min'), { target: { value: '100.00' } });
    fireEvent.input(within(area).getByTestId('value-max'), { target: { value: '200.00' } });

    expect(treeOut().children[0]).toMatchObject({ operator: 'BETWEEN', value: '100.00,200.00' });
  });

  it('IN 多值输入以半角逗号合入 value', async () => {
    render(<Harness />);
    clickButton(screen.getByTestId('condition-tree'), /添加条件/);
    const leaf = screen.getByTestId('condition-leaf');

    pickOption(await openDropdown(leaf, 'field-select'), 'direction · 借贷方向（DR/CR）');
    pickOption(await openDropdown(leaf, 'operator-select'), '属于');

    // AntD tags 输入框按 Enter 提交标签；jsdom 下用原生 setter 写值可避免触发
    // input 事件展开下拉，Enter 提交后再 Escape 关闭下拉，保证每次回车都走 tags 提交分支
    const valueSetter = Object.getOwnPropertyDescriptor(
      window.HTMLInputElement.prototype,
      'value',
    )!.set!;
    const typeTag = (text: string) => {
      const wrap = within(screen.getByTestId('condition-leaf')).getByTestId('value-list');
      const input = wrap.querySelector('input.ant-select-selection-search-input') as HTMLInputElement;
      valueSetter.call(input, text);
      fireEvent.keyDown(input, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13 });
      fireEvent.keyDown(input, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27 });
    };
    typeTag('DR');
    typeTag('CR');

    expect(treeOut().children[0]).toMatchObject({ operator: 'IN', value: 'DR,CR' });
  });

  it('IS_NULL/NOT_NULL 无需条件值且清空 value', async () => {
    render(<Harness />);
    clickButton(screen.getByTestId('condition-tree'), /添加条件/);
    const leaf = screen.getByTestId('condition-leaf');

    pickOption(await openDropdown(leaf, 'field-select'), 'amount · 金额（本位币）');
    pickOption(await openDropdown(leaf, 'operator-select'), '为空');

    expect(
      within(within(leaf).getByTestId('value-area')).getByText('无需条件值（IS_NULL/NOT_NULL）'),
    ).toBeInTheDocument();

    expect(treeOut().children[0]).toMatchObject({ operator: 'IS_NULL' });
    expect((treeOut().children[0] as { value?: string }).value).toBeUndefined();
  });
});

describe('操作符按字段类型过滤（纯函数）', () => {
  it('NUMBER/DECIMAL 支持大小比较与 BETWEEN，不支持 LIKE/CONTAINS', () => {
    for (const fieldType of ['NUMBER', 'DECIMAL'] as const) {
      expect(operatorsForFieldType(fieldType)).toEqual([
        'EQ',
        'NE',
        'GT',
        'GE',
        'LT',
        'LE',
        'BETWEEN',
        'IN',
        'IS_NULL',
        'NOT_NULL',
      ]);
    }
  });

  it('CHAR 支持 LIKE/CONTAINS，不支持大小比较', () => {
    expect(operatorsForFieldType('CHAR')).toEqual([
      'EQ',
      'NE',
      'IN',
      'LIKE',
      'CONTAINS',
      'IS_NULL',
      'NOT_NULL',
    ]);
  });

  it('DATE/BOOLEAN 与未知类型仅通用操作符', () => {
    for (const fieldType of ['DATE', 'BOOLEAN', undefined] as const) {
      expect(operatorsForFieldType(fieldType)).toEqual(['EQ', 'NE', 'IN', 'IS_NULL', 'NOT_NULL']);
    }
  });

  it('空值操作符不需要条件值', () => {
    expect(isNoValueOperator('IS_NULL')).toBe(true);
    expect(isNoValueOperator('NOT_NULL')).toBe(true);
    expect(isNoValueOperator('EQ')).toBe(false);
  });
});
