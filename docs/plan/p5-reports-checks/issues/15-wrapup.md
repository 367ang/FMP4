# 15: 收口：ATS-5 + 勾稽回归 + 文档同步 + M5 材料

**What to build:** P5 准出证据齐备：ATS-5 自动化（独立构造异常期间 → 检查清单 → 穿透 → 处理 → 重检通过）；ATS-1/3 增补对账断言；全量报表勾稽回归；BR-F1 血缘与投影重算比对报告；N5 导出检查记录；跨工单文档同步；M5 验收报告。

**Blocked by:** 04、07、08、11、14

**Status:** done（2026-12-01，集成分支 feat/p5-reports-checks，收口提交见任务包 README「交付总结」）

- [x] 报表旅程 e2e：`at5-reports.spec.ts`（**按收口派单调整**——一条旅程覆盖科目余额表勾稽 → 科目穿透到明细账 → 分录抽屉 → 凭证抽屉 → 业财对账行渲染 → 关账检查列表与详情抽屉；关账检查经真实 API 发起并等批次终态，不做 DatePicker 月选择 UI 发起）。原验收项「`ats5-period-close-check.spec.ts` 独立构造异常期间 → 处理 → 重检通过」的检查语义由工单 14 IT 覆盖（HAS_EXCEPTIONS/CHECK_PASSED/失败隔离/重跑补做/快照不可变），e2e 层不再重复
- [x] ATS-1 增补余额表断言（工单 03 交付：1002/2202 发生 ≥1,000、期末方向、勾稽恒等式）；对账差异 0 与同期红冲对计数由工单 12/13 IT 覆盖（真实 VoucherReversalService 种冲销凭证、跳 A/跳 B 一致与不一致、同期红冲对同月有跨月无）；ATS-3 的 e2e 层对账计数断言未做，登记二期候选（见交付记录）
- [x] 勾稽回归：明细 = 汇总 = 科目层、月 = Σ日、Σ三级行 = 父级行、抽屉分录 = 明细账发生、页面 = 导出，全部 IT 通过（工单 03/04/05/06/12/13 交付记录）
- [x] BR-F1 证据：五层血缘由 P4 血缘测试承载；P5 增对账两跳沿配置映射链冻结快照求值（工单 12/13 IT）与关账检查四类输入计数快照（工单 14 IT）；投影重算比对由 ProjectionServiceIT（重放/反向/幂等）承载，不另出独立报告
- [x] N5 证据：导出文件检查记录由 IT 承载——导出行集 = 在线 JSON 行集（工单 04/06/13）、公式前缀 quote-prefix 转义（工单 02 单测读回）、行数上限 422 与 `Content-Disposition`（工单 04/06）；列与页面一致的中文文案由 IT 对齐（工单 04 方向列、13 差异类型列）
- [x] 文档同步：AGENTS.md 仓库状态与模块清单、GLOSSARY.md 术语核对、概要设计 §1.5/§4.1/§10.3/§13.4/§14/§15.1、BRD 第十章 P5 状态、实施计划 §5.1 P5 任务级追踪、docs/README.md 索引（ADR 0007～0009 与 p5 任务包已在前序工单补齐）
- [x] 门禁：`mvn verify`（Tests run 430 / Failures 0 / Errors 0 / Skipped 243——Testcontainers 门禁本机跳过）、`pnpm lint && pnpm typecheck && pnpm test`、`pnpm e2e`（干净库 fmp_p5_15_e2e，12 passed = ATS-1～4 + home + AT-5）全绿；无 S1/S2
- [ ] `M5-验收报告.md`：**按收口派单调整不单独成文**——交付总结与门禁记录落在任务包 README「交付总结」小节，遗留清单指针同处；M5 签字验收归 P6 UAT 流程

**交付记录**：收口工单（2026-12-01，工单 01～14 已合并，本工单只做核对、文档基线与 e2e 扩展，不写业务功能）。完成内容：

1. **文档基线**：AGENTS.md（`reporting` 模块描述改实际查询与对账职责、`shared` 补批处理 SPI 与导出公共件、`job` 补任务中心 API 与 `BatchHandlerRegistry`、批次分层补 `close_check_*` 表与 `validateParams`、仓库状态补 P5 交付一句话、e2e 描述更新为 ATS-1～5）；GLOSSARY.md「科目余额表」行「按币种分列」修正为「按币种分行」（与实现一致，其余 13 个 P5 术语核对无出入）；概要设计 §1.5 补 P5 口径修订两行（NEW 归提示项/提示项不阻断/不做逐对象穿透与对账类检查；对账筛选补批次/状态、净额含红冲负值）、§4.1 菜单归属对齐实现（关账检查挂「查询报表」、凭证查询挂「账务处理」、任务中心拆两行）、§10.3 报表行补全 3 端点并修正 4 处旧口径（`/accounting-rules`→`/accounting-classes/{id}/rules`、`/vouchers/{id}/review`→`/review-approve`+`/review-reject`、`/events/{id}/accounting`→`/accounting-events/{eventId}/records`、`/vouchers/{id}/attachments`→`/attachments`）、§13.4 N5 行补 P5 证据、§14 矩阵 BR-D5/E1～E5/F1 行更新为 P5 实际证据、§15.1 M5 行标已交付；BRD 第十章分期表加「交付状态」列（P5 已交付 M5）；实施计划 §5 加「5.1 P5 任务级追踪」表（P5-01～07 ↔ 工单 01～15 ↔ BR/ATS/NFR ↔ 证据指针）。
2. **AT-5 报表旅程**：新增 `web/e2e/at5-reports.spec.ts`（夹具自足：自己推黄金样本 + 生成批次 + API 发起关账检查等终态；页面断言走真实渲染），详见该文件头注释。
3. **收口登记**：各工单「留给收口」判断题逐条落三类（结论见各工单交付记录末尾「收口结论」与本 README「交付总结」遗留清单）——无 (a) 类代码小修（本工单不改 main 代码），(b) 类登记二期候选，(c) 类说明不处理理由。
4. **门禁**：mvn verify 430/0/0/243（Testcontainers 门禁本机跳过数 243）；前端 lint/typecheck/test 全绿；干净库 e2e 12 passed（ATS-1～4 + home + 新增 AT-5）。

收口结论（判断题分类）：

- **(a) 顺手修（文档级）**：GLOSSARY「科目余额表」币种表述、概要设计 §4.1/§10.3 与实现出入、P5 README「本机运行基线」契约导出端口（18090 → 18015 通用说明）。无 main 代码修改。
- **(b) 登记二期候选**：工单 03（`dimension` 字符串贯穿、SQL/Java 双重排序、api/ 目录 4 空格缩进混用——仅登记不整目录重排）；工单 04（方向文案前后端双份）；工单 07/02（DayRangePicker 超限选择写 URL 靠解析回退整月；凭证表下拉 `pageSize=200` 截断候选）；工单 08（来源列空白字符串预览/运行期分歧、空值文案不同——维持「另立小工单」）；工单 12（对账状态文案后端 label 优先/StatusTag 兜底的双轨展示）；工单 13（`DIFF_TYPE_EXPORT_LABELS` 等前后端双份文案、reporting 内多个 ObjectMapper 实例、`prettyJson` 在 `ReconciliationRowDrawer` 与 `TargetTraceDrawer` 各一份逐字重复——工单 15 初稿曾误记 prettyJson 不存在，经 leader 复核更正）；工单 15 自身（ATS-3 e2e 层对账计数断言、M5 报告独立成文）。
- **(c) 不处理**：工单 03（两个聚合行 record 字段近似——重构收益低于冻结期回归风险）；工单 09（run-now/计划任务 requestId 幂等——表无该列，前端按钮已防重）；工单 10（计划任务列表无创建人列、`JOB_TYPE_OPTIONS` 静态清单——契约无字段、11 不新增类型，既有口径成立）；工单 14（异常清单穿透、对账类检查并入——已登记 §9.3 二期候选）。
