import '@testing-library/jest-dom/vitest';
import { configure } from '@testing-library/react';

// AntD 组件测试在 jsdom 下整体偏慢，且全量并发时偶发超过 findBy*/waitFor 默认 1s 超时；
// 统一放宽异步查询超时，避免偶发超时导致的假失败。
configure({ asyncUtilTimeout: 10000 });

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
