import '@testing-library/jest-dom/vitest';
import { configure } from '@testing-library/react';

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
