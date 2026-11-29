# reporting — 查询报表与对账（只读）

| 项 | 内容 |
| --- | --- |
| 职责 | 凭证分录、科目明细账、日/月科目余额、事件账务、业财对账、关账检查、统一 Excel 导出 |
| 不承担 | 修改账务事实（模块整体只读） |
| 表所有权 | `close_check_run` · `close_check_item`（唯一写权限：关账检查快照；其余仅读取他模块表） |
| 建设阶段 | P4（W13，基础凭证/事件查询 P4-09）；P5（W15～W16，P5-01～P5-07） |

## 分层

`api/` 查询与导出端点、`POST /api/v1/period-close-checks` · `service/` 报表口径、对账算法、关账检查编排 · `domain/` 余额公式（`net_change = debit − credit`）、对账差异类型 · `infra/` 报表 SQL Mapper（只读查询）。

当前已实现（工单 03 tracer 科目余额表；工单 05 科目明细账与科目穿透）：

- `api/` `SubjectBalanceReportController`（`GET /api/v1/reports/subject-balances`）+ `SubjectBalanceRow` 强类型契约（OpenAPI 先行，前端类型经 `gen:api` 生成）。
- `api/` `SubjectLedgerReportController`（工单 05）：`GET /api/v1/reports/subject-ledger`（行 = 三级科目 × 会计月 × 币种，月范围 ≤12 个连续月，越界或颠倒 400）、`GET /api/v1/reports/subject-ledger/entries`（某三级科目某月有效凭证分录，会计日期/凭证号/行号排序）与 `GET /api/v1/reports/subject-ledger/export`（同口径流式 xlsx，超限 422）；契约行 `SubjectLedgerRow` / `SubjectLedgerEntryRow`。
- `service/` `SubjectBalanceReportService`：期间解析与范围校验（日 ≤31 天、月 ≤12 个连续月，越界或颠倒 400）、期间轴上推进期初/期末、排序与服务端分页。
- `service/` `SubjectLedgerReportService`（工单 05）：明细账汇总行复用余额表 level=3/MONTH 同一聚合实现（两张账表勾稽按构造一致）；分录明细走独立只读 SQL（entry_line JOIN voucher，只取 `effective_status = EFFECTIVE`，红线 2——未复核/已回滚凭证不出现）。
- `domain/` `BalanceDirection`：净额方向纯计算（>0 借、<0 贷、=0 平）。
- `infra/` `SubjectBalanceReportMapper`（`mapper/reporting/SubjectBalanceReportMapper.xml`）：只读 SQL——数据源仅 `subject_daily_activity`（posting 投影，只含有效凭证）与 `subject`（masterdata 主数据，自有只读 SQL）；一/二级行 = 末级后代之和（`parent_id` 自连接两级，不做递归）。
- `infra/` `SubjectLedgerReportMapper`（工单 05，`mapper/reporting/SubjectLedgerReportMapper.xml`）：分录明细只读 SQL 与计数（分页 total 同条件）。

## 关键约束

- 只读事实与投影：禁止反向修改会计模块表，禁止跨模块写他方表。
- 业财对账采用发生核对 + 净额展示双指标，不将所有分录求和与业务金额比较。
- 导出复用在线查询同一条件与权限，后端流式生成 `.xlsx`（POI SXSSF）；查询语句设超时（`timeout="60"`）。科目余额表/科目明细账例外：行数受范围上限约束（日 ≤31 天 / 月 ≤12 个连续月），聚合行在内存组装，导出先按行数 `checkLimit`（超限 422）再写出；分页路径同一行数口径保护（`REPORT_RESULT_TOO_LARGE`），防止大范围全量聚合失控。
- 关账检查生成不可变快照；通过仅代表检查时点闭环，不自动锁定期间。
