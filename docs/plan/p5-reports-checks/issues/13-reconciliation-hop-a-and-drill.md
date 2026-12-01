# 13: 业财对账补全（跳 A + 双向穿透 + 导出）

**What to build:** 对账报表补全跳 A（接口行 → 目标列，数据规则版本取目标记录处理历史最近一次的冻结快照）、「业务值/锚点值/账务值/差额」四列、双向穿透（行 → 凭证 / 原始单据接口行）、导出与「同期红冲对」提示项。

**Blocked by:** 12

**Status:** done（2026-11-30，合并 `1e579c0`）

- [x] 跳 A：接口行 → 目标列（数据规则按处理历史最近一行的 `rule_release_id` 快照求值）；业务值列、业务/目标币种列；`IFACE_TARGET_MISMATCH`（阻断）与 `NO_SOURCE_HISTORY` 提示项；`MAPPING` 取值标 `AMOUNT_RULE_UNSUPPORTED`
- [x] 差额列（业务值 − 账务值）与「业务值/锚点值/账务值/差额」四列齐备
- [x] 双向穿透：对账行详情抽屉——「查看凭证」经全局凭证明细抽屉，「查看原始单据」经既有 `GET /api/v1/ingestion/target-records/{id}`（目标穿透详情，含来源接口行）
- [x] 「同期红冲对」提示项（同一目标记录同一会计月正向 + 有效冲销并存，中性灰）
- [x] 导出：同筛选参数（去分页）、行数上限预检 422、列与页面一致（含四列与差异类型中文文案）、文件名含期间
- [x] IT：跳 A 一致/不一致/无历史/MAPPING/同期红冲对（同月有、跨月无）/导出行集 = 在线 JSON/超限 422

**交付记录**：跳 A 期望 = `line_values[source_field_code] × symbol` 对**目标列值**比对（与跳 B 的分录金额比对分开，差异类型独立）；「最近一次处理历史」按 `created_at` 最大行（含 CORRECTION——更正后按新版本求值，ADR-0008 口径；`DISTINCT ON` + id 兜底保证并列时间戳确定性）。导出与列表共用 `REPORT_RESULT_TOO_LARGE` 行数预检（不引入第二个 422 码）。实现者中断后的前端收尾（穿透端点改 target-records 详情、摘要面板默认展开）与评审收口由 leader 完成。已登记：净额/账务值含红冲负值（承工单 12 净发生额口径）；抽屉态不进 URL（穿透链参数在页面层 URL，抽屉为本地 state）；跳 A 缺来源行/非法值与规则不支持共用提示项 `AMOUNT_RULE_UNSUPPORTED`（advisory 同质）；`DIFF_TYPE_EXPORT_LABELS` 等前后端双份文案、两个 ObjectMapper、`prettyJson` 重复等判断题留待收口工单 15。

**收口结论（工单 15，leader 修订）**：`DIFF_TYPE_EXPORT_LABELS` 等前后端双份文案、reporting 内多个 ObjectMapper 实例、`prettyJson` 在 `ReconciliationRowDrawer`（reports）与 `TargetTraceDrawer`（ingestion）各一份逐字重复 → **(b) 二期候选**（文案单源化、JSON 读模型收敛与 `prettyJson` 提取共享均属重构，无行为差异，冻结期不动；工单 15 初稿误记「prettyJson 不存在」，已按 leader 复核更正）。
