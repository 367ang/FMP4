# ADR-0004：前端视觉语言采用 Geist 亮 / Linear 暗双主题

- 状态：已接受
- 日期：2026-11-16
- 关联文档：`docs/design/会计中台前端设计规范.md`（视觉细则）· `docs/design/style-explorations/reference.html`（视觉基准实物）

## 背景

前端视觉基调存在三条基线：`web/` 采用 Ant Design 5 裸默认气质（`ConfigProvider` 仅设 locale，零 token 定制）；`docs/design/prototype/` 是"Linear 式深色侧栏 + Vercel 式浅色内容区"的自研 UI；而系统定位是财务团队全天驻留的企业中后台，视觉必须服务账务可读性。经前端设计美学研讨（Q1–Q15），对五套欧美中后台候选样板（Geist、Linear、shadcn/ui、Stripe Dashboard、Ramp/Mercury）逐一对比后，需对正式基线拍板。

## 决策

采用**同一设计语言的双主题**：亮主题 Geist（日间）+ 暗主题 Linear（夜间），组件骨架仍为 Ant Design 5。

- 语义 token 双值（亮/暗各一套），强调色随主题走：亮 `#0070f3` / 暗 `#5e6ad2`。
- 密度两档：财务列表紧凑档（控件 28px、行高约 36px）/ 配置器默认档（控件 32px、行高约 48px）。
- 主题三态切换（亮 / 暗 / 跟随系统），默认跟随系统，偏好存 `localStorage`。
- 状态色统一字典，红线：负数金额用红、"已红冲/已回滚"徽章用中性灰。

## 理由

1. 财务用户全天驻留，视觉一致性即操作效率；"一套语言、两个主题"比多风格拼凑更不易误读，也比全暗/全亮单一主题更匹配日间与夜间两种工作时段。
2. 原型已验证"极简、高信息密度、表格优先"与业务匹配；Geist/Linear 气质趋同，可视作同一语言的亮暗两面，token 化成本最低。
3. 组件骨架保留 Ant Design 5：表格编辑、树、穿梭等配置器刚需组件自研成本高，且不违背仓库既有边界；antd 5 的 `defaultAlgorithm`/`darkAlgorithm` 可直接承载双主题。
4. 放弃 antd 裸默认气质是刻意选择：它没有品牌锚点，也承载不了"账务确定性优先"的视觉语义（等宽数字、状态字典、影响范围确认）。

## 后果

- 正面：视觉有明确锚点与权威 token 表；主题切换、密度、状态色、金额、危险确认均有可验证的验收标准（见规范 §13）；未来受众分域只需复用 token 体系新增风格域，无需推倒重来。
- 负面：存量页面（状态色双轨、危险确认双轨、组件未接页面）需分批对齐；主题切换引入少量全局状态（仅主题偏好，存 `localStorage`，不进账务路径）。双主题对可访问性（对比度）与暗色下状态色的可用性提出了持续验证要求。

## 补充（2026-12）：落地分层与主按钮色修正

- 结论不变：Geist 亮 / Linear 暗双主题；组件骨架仍为 Ant Design 5。
- 补充落地方式：antd 5 只作**行为层**，视觉由三层构成——token（`web/src/app/theme/antdTheme.ts`）+ 皮肤（`web/src/styles/skin.css`）+ 页面骨架（`PageShell` / `Panel` / 基础组件）。仅换 token 无法得到 reference 的组件形态。
- 修正主按钮色：亮主题主按钮用 `--btn-bg` `#171717`（reference `.btn-primary`），暗主题 `#5e6ad2`；`colorPrimary` 只承担链接、焦点环、选中态、进行中/进度，不再作为主按钮底色。
- 原因：2026-11-17 第一轮改造只落 token 与少数组件，页面仍是 antd 默认形态；本次补组件形态层，避免“规范验收通过但视觉不像 reference”。

- 操作列语义色扩展（2026-12-08）：reference 的单色 `.ops .link` 经评审扩展为三档——查看=正文、编辑/写=accent（暗用 accent-bright）、危险=danger；生效类动作（发布/复核/执行）并入 accent 档，不引入第四色相。权威口径见《前端设计规范》§8.2，实现为全局 `RowAction`/`RowActions` 组件。
