# 12: 业财对账（跳 B + 结构差异 + 页面）

**What to build:** 「查询报表 › 业财对账」以目标记录为锚点，展示业务值/锚点值/账务值/差额与差异类型。本包先交付跳 B（目标列 → 分录金额，按凭证的冻结快照）与结构差异（缺凭证、重复有效凭证、红冲互链缺失、币种不一致、借贷不平）、状态展示（`NEW` 未生成 / `GENERATED_ERROR` 生成失败 / 已回滚）、手工凭证「财务自录」来源域；可按单据号、批次、日期、事件、状态、币种、差异类型筛选。对账列由配置推出，不新增任何配置（ADR-0008）。

**Blocked by:** 05

**Status:** done（2026-11-30，合并 `f775968`）

- [x] `GET /api/v1/reports/reconciliation` 强类型契约：锚点行 + 跳 B 结果 + 结构差异 + 状态；筛选与服务端分页
- [x] 对账列由配置推出：模板 SUM 数值字段 → 冻结快照规则行 → `sourceField` → 目标列；跳 B 期望 = |目标列 × symbol| 对 `entry_line.amount`；规则取凭证 `rule_release_id` 快照，不回查当前配置
- [x] 冲销凭证只核「= 原凭证复制取反 + 互链」；币种 = 分录币种对目标行 `currency` 列；借贷不平按凭证 × 币种
- [x] `reporting` 自带最小快照读取器（不依赖 `rule`/`accounting`）；ArchUnit 通过
- [x] IT（S1+S3）：一借一贷差异 0；红冲后发生核对仍 0、净额 0（真实 `VoucherReversalService` 种冲销凭证，负值分录计入借贷合计）；跳 B 不一致；五类结构差异；`MAPPING`/多段标 `AMOUNT_RULE_UNSUPPORTED`（提示项）；手工凭证归财务自录；分页与筛选参数；行数超限 422
- [x] 页面：筛选、差异类型列（提示项中性灰）、业务值/锚点值/账务值/净额、状态列；组件测试

**交付记录**：差异类型 `TARGET_VOUCHER_MISMATCH`/`MISSING_VOUCHER`/`DUPLICATE_VOUCHER`/`REVERSAL_LINK_MISSING`/`CURRENCY_MISMATCH`/`UNBALANCED` + 提示项 `AMOUNT_RULE_UNSUPPORTED`；契约 `diffTypes` 为 `{type, advisory}` 对象数组（advisory 后端单源，前端颜色按其渲染）；合并分页 = 两路全量取行 → 稳定排序合并 → diffType 过滤（分页前）→ 统一截取；筛选含 `batchId`/`status`（仅锚点行，手工行状态域不同——Swagger 写明）；视图经 `pg_views` 动态白名单 + 正则双校验（reporting 自建只读副本）；快照常量非法 422 `REPORT_SNAPSHOT_INVALID`；状态文案后端 label 优先、StatusTag 兜底。已登记：UNBALANCED 无法直插构造（数据库 DEFERRED 触发器兜底），IT 覆盖平衡分支 + 契约层类型出口；eventId 缺省走服务层 400（优于 Spring 缺参 500，契约标 required）；锚点范围取事件最新快照（baseView 变更后历史锚点口径随最新快照漂移，只读报表固有口径，README 注明）；附带横切修复 `MethodArgumentTypeMismatchException` → 400 统一错误体（shared 14 行，全仓既有端点同受益，leader 已确认归属）。留给 13：跳 A 业务值列（本包 null 占位）、双向穿透、导出、同期红冲对、差额列与 §9.2 补跳 A 段。

**收口结论（工单 15）**：前端对账状态文案双轨（后端 `accountingStatusLabel` 优先、`StatusTag` 字典兜底，筛选 `STATUS_OPTIONS` 与字典并存）→ **(b) 二期候选**（文案单源化属重构，advisory 颜色已由后端单源，无双源风险）；UNBALANCED 无法直插构造、eventId 缺省服务层 400、锚点范围随最新快照漂移 → 维持已登记口径。
