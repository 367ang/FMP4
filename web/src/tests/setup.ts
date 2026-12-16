import '@testing-library/jest-dom/vitest';
import { StyleContext } from '@ant-design/cssinjs';
import { vi } from 'vitest';
import { configure } from '@testing-library/react';

// AntD cssinjs 默认向 document 注入大量 <style>（单测里一个 Button 就有 3 张表 457 条规则），
// jsdom 的 getComputedStyle 会对每条规则做选择器匹配（CPU profile 占 ~56%，是 jsdom 测试
// 的最大底噪）。测试内统一让 cssinjs 走 mock='server' 分支：只算样式字符串、不注入 <style>。
(StyleContext as unknown as { _currentValue: { mock?: 'server' | 'client' } })._currentValue.mock = 'server';

// AntD 组件测试在 jsdom 下整体偏慢；全量并发时 CPU 争抢会把 findBy*/waitFor 的异步等待
// 拖过预算，表现为「单独跑绿、全量偶发红」的伪隔离假失败（如凭证查询复核确认、条件组
// 渲染标题）。统一放宽异步查询超时至 20s（testing-library 默认 1s），避免偶发超时。
configure({ asyncUtilTimeout: 20000 });

// jsdom 未实现带伪元素参数的 getComputedStyle，而 rc-table/rc-util 会用
// getComputedStyle(elt, '::-webkit-scrollbar') 探测滚动条宽度并抛出 not-implemented；
// 全局忽略伪元素参数，避免每个测试文件重复打补丁。
const originalGetComputedStyle = window.getComputedStyle.bind(window);
window.getComputedStyle = ((elt: Element) => originalGetComputedStyle(elt)) as typeof window.getComputedStyle;

// AntD 组件（如 Menu）依赖 matchMedia，jsdom 未实现，此处补齐
if (!window.matchMedia) {
  window.matchMedia = ((query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false,
  })) as typeof window.matchMedia;
}

// vi.waitFor/vi.waitUntil 默认超时仅 1s：全量并发/同机其他负载（e2e、构建）下，下拉挂载、
// 请求断言等轮询会被拖过默认预算，表现为偶发假失败。统一放宽默认轮询预算至 20s
//（interval 250ms），调用方仍可用显式 options 覆盖。
interface WaitForOptions {
  timeout?: number;
  interval?: number;
}
type WaitForFn = (callback: () => unknown, options?: WaitForOptions) => Promise<unknown>;
const originalWaitFor = vi.waitFor.bind(vi) as WaitForFn;
const originalWaitUntil = vi.waitUntil.bind(vi) as WaitForFn;
// vitest 4 第二参数支持 number | Options：归一为 Options 再合并默认预算
const normalizeWaitOptions = (options?: number | WaitForOptions): WaitForOptions =>
  typeof options === 'number' ? { timeout: options } : (options ?? {});
vi.waitFor = ((callback, options) =>
  originalWaitFor(callback, { timeout: 20000, interval: 250, ...normalizeWaitOptions(options) })) as typeof vi.waitFor;
vi.waitUntil = ((callback, options) =>
  originalWaitUntil(callback, { timeout: 20000, interval: 250, ...normalizeWaitOptions(options) })) as typeof vi.waitUntil;
