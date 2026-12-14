# style-explorations · 前端风格样板

## 定位

前端视觉基调决策用的**风格样板**（Q4，见前端设计美学讨论）：同一张业务页面，五套独立 CSS 渲染，看实物选方向。**不是生产代码**，不依赖 `web/` 构建体系。

- 业务载体：凭证分录列表 + 凭证详情抽屉——刻意覆盖金额右对齐、负数红冲、五种状态徽章、危险操作、traceId 错误块等财务美学关键元素。
- 结构公平性：五个方向共享同一份 HTML（`_template/body.html`），只换 CSS——本身即"token 换肤"（讨论 Q2-b）的直观演示。

## 怎么看

从 [index.html](./index.html) 进入，或直接打开各方向页面（桌面浏览器、≥1280px 宽）：

| # | 文件 | 方向 | 气质 | 参考 |
| --- | --- | --- | --- | --- |
| 01 | [01-geist.html](./01-geist.html) | Geist / Vercel | 冷峻工程极简、全浅色、单一蓝强调、6px 圆角、紧凑 | [vercel.com/geist](https://vercel.com/geist/introduction) |
| 02 | [02-linear.html](./02-linear.html) | Linear | 暗色原生、月光滑面、半透明细边框、indigo 点睛 | [linear.app](https://linear.app) |
| 03 | [03-shadcn.html](./03-shadcn.html) | shadcn/ui | zinc 中性、黑白分明、无品牌色、新极简 | [ui.shadcn.com](https://ui.shadcn.com) |
| 04 | [04-stripe.html](./04-stripe.html) | Stripe Dashboard | 纯白 + indigo、海军蓝正文、淡蓝灰面板、财务标杆 | [stripe.com/dashboard](https://stripe.com/dashboard) |
| 05 | [05-fintech.html](./05-fintech.html) | Ramp / Mercury | 暖纸白、墨黑 + 荧光柠檬、大圆角、宽松亲和 | [ramp.com](https://ramp.com) · [mercury.com](https://mercury.com) |

## 目录结构

```text
style-explorations/
  _template/body.html   # 共享 HTML 骨架（五方向同源）
  styles/*.css          # 各方向 CSS（01-geist … 05-fintech）
  0X-*.html             # 拼装后的独立样板页（骨架 + 对应 CSS）
  index.html            # 索引页
```

## 决策后处理

- **已定稿**（2026-11-16）：视觉基调选定 **Geist 亮 / Linear 暗双主题**（同一设计语言的双主题，非混合壳）；权威规范见 [../会计中台前端设计规范.md](../会计中台前端设计规范.md)，决策记录见 [../../adr/0004-frontend-visual-language.md](../../adr/0004-frontend-visual-language.md)。
- **视觉基准实物**：[reference.html](./reference.html)——按定稿结论生成的双主题组件参考（token 全表、状态字典、密度两档、三态切换、行操作语义色、彩蛋边界），页面开发照它对齐；仅主题切换与示例交互用了少量原生 JS，其余纯 HTML+CSS。
- 落地方向：定稿 token 在 `web/` 的 antd 5 `ConfigProvider` theme 内实现（亮 `defaultAlgorithm`+`#0070f3` / 暗 `darkAlgorithm`+`#5e6ad2`）；未选方向（shadcn、Stripe、Ramp/Mercury）保留作演进参考（token 可换肤，对应讨论 Q2-b）。
- 落地实现（2026-12 第三轮）：`web/src/app/theme/antdTheme.ts`（token）+ `web/src/styles/skin.css`（组件形态）+ `PageShell`/`Panel`（页面骨架）；验收见《[前端设计规范](../会计中台前端设计规范.md)》§13 第 6–10 条。
- 与 `docs/design/prototype/` 的关系：prototype 是早期"Linear 式深色侧栏 + Vercel 式浅色内容区"混合方案；本目录提供了系统候选集并完成定稿，以《前端设计规范》为最终口径。
- 本目录为探索性资产，方向定稿后随规范文档一并更新 `docs/README.md` 索引（已同步）。
