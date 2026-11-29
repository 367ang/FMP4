# 14: 关账检查

**What to build:** 财务在「账务处理 › 关账检查」对指定自然月执行检查：提交后轮询，完成时看到六类检查的异常数与异常清单（可穿透到目标记录/凭证/接口行）；存在异常提示「存在未处理异常，期间账务尚未闭环」；可查看历史运行；重新检查产生新的检查快照（ADR-0007）。

**Blocked by:** 13

**Status:** ready-for-agent

- [ ] V36：`close_check_run`、`close_check_summary`、`close_check_item`（expand-only；run 与 batch 1:1；item 唯一键 (run, check_type, object_type, object_id)）
- [ ] `POST /api/v1/period-close-checks`（`period` yyyy-MM + `requestId` 防重）→ `202 + {id, batchId}`；`GET /{id}`（run + 六类计数 + items）；`GET ?period=` 历史运行列表
- [ ] `PeriodCloseCheckHandler`（经 `shared` 批处理 SPI，jobType `PERIOD_CLOSE_CHECK`）：六类为批次项，每项一个事务；最后一类完成时写 run 状态与结果；`reporting` 不读 `batch_job`
- [ ] 六类判定：目标记录 `NEW`/`GENERATED_ERROR`；未复核手工凭证；按币种借贷不平或分录科目不存在（冻结不算）；接口行 `REJECTED`/`SYNC_FAILED` 按接入月归期（两子类型）；对账阻断类差异；投影一致性（两条既有平衡 SQL 经 `posting` 服务暴露）
- [ ] 提示项不计入异常数：同期红冲对、`AMOUNT_RULE_UNSUPPORTED`
- [ ] 页面：月份选择 → 执行 → 轮询 → 六类计数 + 异常清单（穿透）→ 历史运行；账务一致性类标注「正常不出现，出现即 S1」
- [ ] IT（S2）：六类各至少一例；某类失败不影响其余五类且运行标 `FAILED`；重跑只补未完成类；快照写入后不变；重复 `requestId` 不重复建运行
- [ ] 概要设计 §7.3/§9.3/§10.3 同步（含删除 item 处理状态列）
