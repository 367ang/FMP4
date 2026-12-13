# reporting — 查询报表与对账（只读）

| 项 | 内容 |
| --- | --- |
| 职责 | 凭证分录、科目明细账、日/月科目余额、事件账务、业财对账、关账检查、统一 Excel 导出 |
| 不承担 | 修改账务事实（模块整体只读） |
| 表所有权 | `close_check_run` · `close_check_item` · `close_check_summary` · `close_check_snapshot`（唯一写权限：关账检查快照与逐项结果；其余仅读取他模块表） |
| 建设阶段 | P4（W13，基础凭证/事件查询 P4-09）；P5（W15～W16，P5-01～P5-07） |

## 分层

`api/` 查询与导出端点、`POST /api/v1/period-close-checks` · `service/` 报表口径、对账算法、关账检查编排 · `domain/` 余额公式（`net_change = debit − credit`）、对账差异类型与快照最小读取器 · `infra/` 报表 SQL Mapper（只读查询）。

当前已实现（工单 03 tracer 科目余额表；工单 05 科目明细账与科目穿透；工单 12 业财对账跳 B + 结构差异 + 页面；工单 13 跳 A + 同期红冲对 + 双向穿透 + 导出；工单 14 关账检查）：

- `api/` `SubjectBalanceReportController`（`GET /api/v1/reports/subject-balances`）+ `SubjectBalanceRow` 强类型契约（OpenAPI 先行，前端类型经 `gen:api` 生成）。
- `api/` `SubjectLedgerReportController`（工单 05）：`GET /api/v1/reports/subject-ledger`（行 = 三级科目 × 会计月 × 币种，月范围 ≤12 个连续月，越界或颠倒 400）、`GET /api/v1/reports/subject-ledger/entries`（某三级科目某月有效凭证分录，会计日期/凭证号/行号排序）与 `GET /api/v1/reports/subject-ledger/export`（同口径流式 xlsx，超限 422）；契约行 `SubjectLedgerRow` / `SubjectLedgerEntryRow`。
- `api/` `ReconciliationReportController`（工单 12 + 13）：`GET /api/v1/reports/reconciliation`——业财对账（ADR-0008）：锚点行 = 事件来源范围内目标记录（状态全包含）+ 范围内手工凭证（财务自录来源域，不做两跳比对）；入参 `eventId`（必填，404 无冻结快照）、`dateFrom/dateTo`（≤31 天，缺省当月）、`bizNo`（精确）、`batchId`（精确，仅锚点行）、`status`（NEW/GENERATED/GENERATED_ERROR/REV_GENERATED，仅锚点行）、`diffType`（枚举过滤，total 用过滤后行数）、`currency`、服务端分页（两路全量取行 → 服务层合并稳定排序 → 过滤 → 统一截取，跨页无重叠无丢失）；行数超限 422（`REPORT_RESULT_TOO_LARGE`）；契约行 `ReconciliationRow`（业务值/锚点值/账务值/差额四列 + 业务/目标币种 + 穿透锚点 sourceLineId/interfaceCode/voucherId）。`GET /api/v1/reports/reconciliation/export`（工单 13）——同筛选去分页的流式 xlsx（行集内存合并后 `checkLimit`，超限 422 `REPORT_EXPORT_TOO_LARGE`；列与页面一致，方向/状态/差异类型中文文案、提示项标注；文件名 `业财对账_<from>_<to>.xlsx`）。
- `api/` `PeriodCloseCheckController`（工单 14，ADR-0007）：`POST /api/v1/period-close-checks`（period yyyy-MM + 可选 requestId 幂等，重复提交原样返回已有运行 202；同一期间允许多次检查）——经 `BatchLauncher.launch(CLOSE_CHECK, params, null)` 创建批次、同事务写 `close_check_run`（batch_id 1:1），202 + `{id, batchId}`；`GET /api/v1/period-close-checks`（periodFrom/periodTo 期间必填（任一端缺失 400 `REPORT_QUERY_PERIOD_REQUIRED`，B 端第五轮 Q14 收紧，与 `JobQuerySupport` 两端必填口径一致）、跨度最多 1 个自然月——31 天口径的自然月映射，超宽 400 `REPORT_RANGE_TOO_WIDE`、颠倒 400、period 非法 400 `REPORT_PERIOD_INVALID`，状态筛选 + 服务端分页 + 排序（ADR-0010）sortField 白名单 period/status/createdAt（非法 400 `REPORT_SORT_FIELD_INVALID`/`REPORT_SORT_ORDER_INVALID`，全空 = 发起时间倒序））；`GET /{id}` 运行详情（run 全量 + 快照摘要 + 六类计数，404 `REPORT_CLOSE_CHECK_NOT_FOUND`）；`GET /{id}/items` 六项逐项结果。批次状态/统计不在本组端点——经 job 的 `/api/v1/batch-jobs/{id}` 组合（batch_job 唯一来源，reporting 不读 batch_job，前端轮询组合）。
- `service/` `PeriodCloseCheckHandler`（BatchHandler SPI 实现，jobType `CLOSE_CHECK`）：`validateParams`（period 非 yyyy-MM 合法自然月 → 400 `REPORT_PERIOD_INVALID`，批次创建入口建批前调用）、`prepare`（写不可变检查快照——期间边界与检查输入摘要（凭证数/手工凭证数/目标记录数/接口行数），落 `close_check_snapshot`，写入后 UPDATE/DELETE 由数据库触发器拒绝（照 V29 借贷平衡触发器写法）；六类逐项/逐类行初始化（幂等 ON CONFLICT）；run PENDING → RUNNING（重跑 FAILED → RUNNING））、`selectItemKeys`（六类检查类型键；重跑只返回未完成类）、`processItem` 委托执行器逐类处理。
- `service/` `CloseCheckExecutor`（工单 14）：六类检查逐类执行，**每类一个事务**（失败隔离；重跑只补未完成类）；单类事务内：读取逐项行（CAS 基准版本）→ item 置 RUNNING（CAS）→ 候选计数 + 命中查询（只读 SQL，语句超时 60s）→ 逐项终态 CAS → upsert 逐类计数 → 六类全部完成时写 run 终态（任一阻断异常 → `HAS_EXCEPTIONS`，否则 `CHECK_PASSED`——提示项不计入异常、不阻断通过，GLOSSARY「提示项」；run 终态仅由阻断异常决定）。状态迁移全部按红线 5 CAS（前置状态 + row_version 条件更新），影响行数 0 即停止、不再写后续状态。检查类执行异常直接传播（检查事务回滚，逐项行保持未完成、重跑补做），运行标 FAILED 由 `markExecutionFailed` 以**独立新事务**（REQUIRES_NEW）完成（aborted 事务内不可再写库），失败原因随批次项 result_message 留痕。六类：`UNREVIEWED_VOUCHERS`（未复核手工凭证，按凭证会计月归期）/`UNBALANCED_VOUCHERS`（借贷不平，凭证 × 币种借 ≠ 贷，触发器兜底下正常不出现，出现即 S1）/`ROLLBACK_PROJECTION_MISMATCH`（已回滚凭证缺 REVERSE 台账——投影反向冲减未完成）/`GENERATED_ERROR_RECORDS`（GENERATED_ERROR 目标记录，按 accounting_date 归期）/`INTERFACE_FAILED_LINES`（REJECTED/SYNC_FAILED 接口行，**按 received_at 所在月归期**——ADR-0007）/`UNGENERATED_RECORDS`（NEW 目标记录，提示项——月末未生成允许次日补，命中计入 advisory 不阻断通过）。计数口径：total = 候选对象数、exception/advisory 来自独立计数 SQL（不随摘要截断低估，不得以差异 0 伪装闭环）、passed = total − exception − advisory；命中摘要（前 5 条）进 result_message。
- `service/` `SubjectBalanceReportService`：期间解析与范围校验（日 ≤31 天、月 ≤12 个连续月，越界或颠倒 400）、期间轴上推进期初/期末、排序与服务端分页。
- 期间必填（B 端第五轮 Q14 收紧）：`SubjectBalanceReportService`（日/月两维度，缺失 400 `REPORT_QUERY_PERIOD_REQUIRED`，删除「缺省填当月」分支）、`SubjectLedgerReportService`（复用余额表同一校验）、`ReconciliationReportService`（日范围，缺失 400 `REPORT_QUERY_PERIOD_REQUIRED`）。
- `service/` `SubjectLedgerReportService`（工单 05）：明细账汇总行复用余额表 level=3/MONTH 同一聚合实现（两张账表勾稽按构造一致）；分录明细走独立只读 SQL（entry_line JOIN voucher，只取 `effective_status = EFFECTIVE`，红线 2——未复核/已回滚凭证不出现）。
- `service/` `ReconciliationReportService`（工单 12 + 13）：跳 A 比对（该记录最近一次 `target_record_history` 行的 data_rule 冻结快照 → 金额目标列来源行 → `line_values[sourceFieldCode] × symbol`（或常量）对目标列；不一致 → `IFACE_TARGET_MISMATCH` 阻断；无历史行 → `NO_SOURCE_HISTORY` 提示项；MAPPING → `AMOUNT_RULE_UNSUPPORTED` 提示项）、跳 B 比对（凭证冻结快照 → 金额字段判定 → `sourceField` → 期望 = |目标列 × symbol| 对 `entry_line.amount`；`MAPPING`/多段 → 提示项；快照常量非法 422 `REPORT_SNAPSHOT_INVALID`）、同期红冲对（同月正向 + 有效冲销并存 → `SAME_PERIOD_REVERSAL_PAIR` 提示项）、五类结构差异（缺凭证/重复/互链缺失/币种/借贷不平）、净额口径（有效红冲分录按落库负值计入借/贷合计——红冲后净额 0 为真实计算）、差额列（业务值 − 账务值，展示指标）、状态展示（NEW/GENERATED_ERROR/已回滚不以差异 0 伪装闭环）、手工凭证财务自录行（未复核不进有效口径）、合并分页（锚点 + 手工行全量取行后合并排序统一截取，diffType 过滤前置）与导出（同条件内存行集 → `checkLimit` → 流式 xlsx）；来源视图经正则 + `pg_views` 的 `v_tgt_*` 白名单双校验（红线 9；表名取自事件冻结快照 eventSource，不回查当前配置——只读报表固有口径，baseView 变更后历史锚点口径随最新快照漂移）。
- `domain/` `BalanceDirection`：净额方向纯计算（>0 借、<0 贷、=0 平）。
- `domain/` `ReconciliationDiffType`（工单 12 + 13）：对账差异类型枚举——阻断差异 `TARGET_VOUCHER_MISMATCH`（跳 B）/`IFACE_TARGET_MISMATCH`（跳 A）/`MISSING_VOUCHER`/`DUPLICATE_VOUCHER`/`REVERSAL_LINK_MISSING`/`CURRENCY_MISMATCH`/`UNBALANCED`；提示项 `AMOUNT_RULE_UNSUPPORTED`/`SAME_PERIOD_REVERSAL_PAIR`/`NO_SOURCE_HISTORY`（`isAdvisory()` 单源判定，随行输出 `advisory` 标志供前端渲染中性灰）；`NEW`/`GENERATED_ERROR`/已回滚以状态列呈现而非差异类型。
- `domain/` `ReconciliationSnapshotReader`（工单 12 + 13）：事件级冻结快照最小读取器（只取跳 B 所需键：金额字段判定 + 规则行 `sourceField`/`symbol` + 事件来源 `targetType`/`baseView`；跳 A 侧解析数据规则快照 `fields[]` 的 `targetField/sourceType/sourceFieldCode/constantValue/symbol`），不依赖 rule/accounting（ArchUnit 边界）。
- `infra/` `SubjectBalanceReportMapper`（`mapper/reporting/SubjectBalanceReportMapper.xml`）：只读 SQL——数据源仅 `subject_daily_activity`（posting 投影，只含有效凭证）与 `subject`（masterdata 主数据，自有只读 SQL）；一/二级行 = 末级后代之和（`parent_id` 自连接两级，不做递归）。
- `infra/` `SubjectLedgerReportMapper`（工单 05，`mapper/reporting/SubjectLedgerReportMapper.xml`）：分录明细只读 SQL 与计数（分页 total 同条件）。
- `infra/` `ReconciliationReportMapper`（工单 12 + 13，`mapper/reporting/ReconciliationReportMapper.xml`）：锚点行/关联凭证/手工凭证/分录只读 SQL 与快照 JSON 读取（视图与列名来自冻结快照 + 标识符校验，红线 9）；跳 A 侧目标处理历史（每记录 created_at 最大一行的 data_rule 发布版本）与来源接口行（`line_values` 规范化值 + 接口编码）只读 SQL——`target_record_history`/`interface_line` 属 ingestion，自有只读 SQL 不写他方表。
- `infra/` `CloseCheckMapper`（工单 14，`mapper/reporting/CloseCheckMapper.xml`）：close_check_* 四表读写（run 状态 CAS 红线 5、item 状态 CAS、summary upsert、快照 ON CONFLICT 幂等插入）+ 六类检查只读 SQL 与候选/命中计数（数据源 `voucher`/`entry_line`/`projection_ledger` 属 posting、`target_record`/`interface_line` 属 ingestion——自有只读 SQL 不写他方表；检查语句超时 60s；归期口径：凭证类 `accounting_month`、目标记录类 `accounting_date`、接口行 `received_at`）。

## 关键约束

- 只读事实与投影：禁止反向修改会计模块表，禁止跨模块写他方表。
- 业财对账采用发生核对 + 净额展示双指标，不将所有分录求和与业务金额比较；对账列由配置推出（ADR-0008），快照经自带最小读取器解析（`domain/ReconciliationSnapshotReader`），不依赖 rule/accounting。
- 手工凭证归「财务自录」来源域单独成行：不做两跳比对，未复核（PENDING+INACTIVE）不进有效口径（红线 2）。
- 导出复用在线查询同一条件与权限，后端流式生成 `.xlsx`（POI SXSSF）；查询语句设超时（`timeout="60"`）。科目余额表/科目明细账例外：行数受范围上限约束（日 ≤31 天 / 月 ≤12 个连续月），聚合行在内存组装，导出先按行数 `checkLimit`（超限 422）再写出；分页路径同一行数口径保护（`REPORT_RESULT_TOO_LARGE`），防止大范围全量聚合失控。
- 关账检查生成不可变快照（写入后数据库触发器拒绝 UPDATE/DELETE），重新检查即新运行新快照；六类检查经 `shared` 批处理 SPI 接入（jobType `CLOSE_CHECK`，每类一个批次项一个事务），运行结论 `HAS_EXCEPTIONS`/`CHECK_PASSED` 仅由阻断异常决定——提示项（`UNGENERATED_RECORDS`）命中计入 advisory、不计入异常、不阻断通过；通过仅代表检查时点闭环，不自动锁定期间。
