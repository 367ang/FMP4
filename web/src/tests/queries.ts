import { waitFor } from '@testing-library/react';

/**
 * 轻量按钮查询：按 textContent / aria-label 直接匹配 <button>，替代
 * getByRole('button', { name })。jsdom 下 getByRole 的 accessible-name 计算会遍历全 DOM
 * 并逐个 getComputedStyle（CPU profile 占 top10 慢测试的大头），直查文本没有这个成本。
 */
export type ButtonName = string | RegExp;

function matches(el: HTMLElement, name: ButtonName): boolean {
  const text = el.textContent ?? '';
  const label = el.getAttribute('aria-label') ?? '';
  if (typeof name === 'string') {
    const normalized = name.replace(/\s+/g, '');
    return text.replace(/\s+/g, '').includes(normalized) || label.replace(/\s+/g, '').includes(normalized);
  }
  return name.test(text) || name.test(label);
}

export function allButtons(root: ParentNode, name: ButtonName): HTMLElement[] {
  return Array.from(root.querySelectorAll<HTMLElement>('button')).filter((b) => matches(b, name));
}

export function button(root: ParentNode, name: ButtonName): HTMLElement {
  const found = allButtons(root, name);
  if (found.length === 0) throw new Error(`找不到按钮：${String(name)}`);
  return found[0];
}

export function queryButton(root: ParentNode, name: ButtonName): HTMLElement | null {
  return allButtons(root, name)[0] ?? null;
}

export function queryAllButtons(root: ParentNode, name: ButtonName): HTMLElement[] {
  return allButtons(root, name);
}

export async function findButton(
  root: ParentNode,
  name: ButtonName,
  options?: { timeout?: number },
): Promise<HTMLElement> {
  let found: HTMLElement | undefined;
  await waitFor(
    () => {
      found = allButtons(root, name)[0];
      if (!found) throw new Error(`找不到按钮：${String(name)}`);
    },
    options?.timeout !== undefined ? { timeout: options.timeout } : undefined,
  );
  return found!;
}

export async function findAllButtons(root: ParentNode, name: ButtonName): Promise<HTMLElement[]> {
  return allButtons(root, name);
}
