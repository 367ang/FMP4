# 05: 科目明细账 + 科目穿透

**What to build:** 「查询报表 › 科目明细账」按三级科目 × 会计月一行展示所属一/二级科目、币种、期初/借方/贷方/期末，按级别、编码、期间排序；点行打开分录抽屉（日期/凭证号/摘要/方向/金额），再穿到凭证；余额表三级行可跳到明细账（带科目与期间）；支持导出。穿透抽屉在出现第二个使用方时提升为全局组件。

**Blocked by:** 04

**Status:** done（2026-11-29）

- [x] `GET /api/v1/reports/subject-ledger`（含 export）强类型契约；月范围 ≤12 个连续月
- [x] 分录抽屉列出该科目该月有效分录，按日期/凭证号排序，可穿到凭证详情
- [x] 科目穿透：余额表三级行 → 明细账 → 分录 → 凭证（参数进 URL，可刷新）
- [x] IT：明细账某科目合计 = 余额表三级行；抽屉分录合计 = 明细账发生额；导出 = 在线
- [x] 穿透抽屉提升为全局组件（原模块引用同步，既有测试全绿）
- [x] 页面测试覆盖排序、穿透参数与导出

**交付记录**：明细账汇总行复用 `SubjectBalanceReportService`（level=3、MONTH 同一聚合 SQL 与期初推进），两表勾稽按构造一致，不维护第二套余额算法；分录明细走独立只读 SQL（`entry_line JOIN voucher`，`effective_status = 'EFFECTIVE'`，科目编码精确匹配，摘要 = 凭证头 summary 兜底分录 attrs 的 SUMMARY，排序 = 会计日期/凭证号/行号，服务端分页）；错误码沿用 `REPORT_MONTH_INVALID`/`REPORT_RANGE_TOO_WIDE`/`REPORT_RANGE_REVERSED`，新增 `REPORT_SUBJECT_CODE_REQUIRED`/`REPORT_MONTH_REQUIRED`/`REPORT_PAGE_INVALID`。前端：`SubjectLedgerPage`（月范围/科目编码前缀/币种进 URL、服务端分页、导出经 useExport）+ 模块私有 `SubjectLedgerEntriesDrawer`（分录抽屉，凭证号穿透到凭证）；余额表三级行科目链接带 `subjectCode` 与当前期间范围（日维度取所在月）跳明细账；`VoucherDetailDrawer` 按 AGENTS.md 组件放置规则提升为全局 `web/src/components/VoucherDetailDrawer/`（第二使用方），`VoucherListPage` 引用同步。测试：`SubjectLedgerReportIT`（7 例，勾稽/分录合计/未复核与已回滚不出现/参数校验/导出 = 在线 JSON）、`SubjectLedgerReportControllerTest`（10 例）、`SubjectLedgerPage.test.tsx`（7 例）、`SubjectBalancePage.test.tsx` 增穿透链接 3 例。
