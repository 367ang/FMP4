# 13: 业财对账补全（跳 A + 双向穿透 + 导出）

**What to build:** 补上跳 A（接口行 → 目标列，按该记录最近一次历史行的数据规则版本），新增 `IFACE_TARGET_MISMATCH` 差异；同期红冲对计入提示项；差异行双向穿透（源接口记录 ↔ 账务明细）；对账结果导出。ATS-1/ATS-3 的对账口径自此可断言。

**Blocked by:** 12

**Status:** ready-for-agent

- [ ] 跳 A：`line_values[sourceFieldCode] × symbol`（或常量）对目标列；版本取最近一次 `target_record_history.rule_release_id`；无历史行标「无法比对」（提示项）
- [ ] 同期红冲对识别（同期间正向 + 冲销并存、净 0、明细两行）并计数为提示项，不计入异常
- [ ] 双向穿透：差异行 → 源接口记录（原单穿透）与账务明细/凭证；穿透参数进 URL
- [ ] `GET /api/v1/reports/reconciliation/export`（同条件、上限、超时口径同 04）
- [ ] IT：跳 A 不一致用例；正常与红冲后差异 0、同期红冲对计数；无历史行标无法比对；导出 = 在线
- [ ] 页面：提示项样式（非错误色）、穿透入口、导出；组件测试
