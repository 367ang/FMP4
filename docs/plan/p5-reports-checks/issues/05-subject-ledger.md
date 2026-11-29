# 05: 科目明细账 + 科目穿透

**What to build:** 「查询报表 › 科目明细账」按三级科目 × 会计月一行展示所属一/二级科目、币种、期初/借方/贷方/期末，按级别、编码、期间排序；点行打开分录抽屉（日期/凭证号/摘要/方向/金额），再穿到凭证；余额表三级行可跳到明细账（带科目与期间）；支持导出。穿透抽屉在出现第二个使用方时提升为全局组件。

**Blocked by:** 04

**Status:** done（2026-11-29，合并 `a67a325`）

- [x] `GET /api/v1/reports/subject-ledger`（含 export）强类型契约；月范围 ≤12 个连续月
- [x] 分录抽屉列出该科目该月有效分录，按日期/凭证号排序，可穿到凭证详情
- [x] 科目穿透：余额表三级行 → 明细账 → 分录 → 凭证（参数进 URL，可刷新；日维度取所在月）
- [x] IT：明细账合计 = 余额表三级行；抽屉分录合计 = 明细账发生额；导出 = 在线
- [x] 穿透抽屉提升为全局组件（原模块引用同步，既有测试全绿）
- [x] 页面测试覆盖排序、穿透参数与导出

**交付记录**：三端点——`subject-ledger`（monthFrom/monthTo ≤12、subjectCode 前缀、currency、分页）、`subject-ledger/entries`（subjectCode 必填**精确**三级编码、month 必填、分页；行 = 会计日期/凭证号/摘要（凭证头优先，回退分录 attrs 的 SUMMARY）/方向/金额/voucherId；只取 `effective_status='EFFECTIVE'`，有效红冲凭证以负金额、原方向呈现）、`subject-ledger/export`（`REPORT_EXPORT_TOO_LARGE`）。明细账汇总行复用余额表 level=3/MONTH 聚合（勾稽按构造成立）；两页的方向字典/单元格提取为 `reports/components/subjectCells.tsx` 共享件；`VoucherDetailDrawer` 提升为全局组件。评审后补：两页分页路径加聚合行数上限（`REPORT_RESULT_TOO_LARGE` 422，与导出同口径），防 12 个月大范围失控。已登记：分录/凭证抽屉为本地 state（穿透链参数在页面层进 URL）。
