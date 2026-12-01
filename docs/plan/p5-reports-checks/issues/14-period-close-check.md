# 14: 关账检查

**What to build:** 财务对指定自然月执行检查：提交后轮询，完成时看到六类检查的异常数与异常清单（可穿透到目标记录/凭证/接口行）；存在异常提示「存在未处理异常，期间账务尚未闭环」；可查看历史运行；重新检查产生新的检查快照（ADR-0007）。

**Blocked by:** 13

**Status:** done（2026-12-01，合并 `47eab6e`）

- [x] V37：`close_check_run`（与 batch 1:1、requestId 部分唯一幂等）、`close_check_item`（唯一 (run_id, check_type)，每类一行）、`close_check_summary`（每类计数）、`close_check_snapshot`（run 唯一，UPDATE/DELETE 由触发器拒绝）——expand-only
- [x] `POST /api/v1/period-close-checks`（202 + {id, batchId}，重复 requestId 原样返回已有运行）、`GET` 列表（期间范围 ≤2 个连续自然月、状态筛选、分页）、`GET /{id}`（run + 快照摘要 + 六类计数）、`GET /{id}/items`（六项逐项）
- [x] `PeriodCloseCheckHandler` 经 `shared` 批处理 SPI（jobType `CLOSE_CHECK`）；prepare 写不可变快照；每类单事务可重试；最后一类完成写 run 结论；`reporting` 不读 `batch_job`
- [x] 六类判定：未复核手工凭证、借贷不平（正常不出现，出现即 S1，检查保留）、回滚投影不一致（已回滚凭证缺 REVERSE 台账）、生成失败记录（accounting_date 归期）、接口失败行（**received_at 所在月归期**——财务确认口径）、未生成记录（提示项）
- [x] 提示项不计入异常数、不阻断通过（run 结论仅由阻断异常决定；命中计数独立、摘要可见）——GLOSSARY/§9.3 已注明
- [x] 页面：月份选择 → 执行（二次确认展示影响范围）→ 轮询 → 六项表（阻断红、提示项灰）→ 历史运行与详情抽屉
- [x] IT：HAS_EXCEPTIONS/CHECK_PASSED/某类失败不影响其余五类且运行标 FAILED（独立新事务标记）/重跑只补未完成类/快照不可变/重复 requestId/归期口径/提示项不阻断

**交付记录**：状态迁移全部带前置状态 + `row_version` 的 CAS，0 行即停止；检查语句 18 条全部 `timeout=60`；失败标记经 `REQUIRES_NEW` 独立事务（检查事务内异常直接传播回滚，run=FAILED 不随检查事务回滚）。已登记口径（派单/工单原文 → 实现）：item 每类一行 + 命中前 5 条摘要，不做逐对象行与穿透（异常清单穿透留二期）；「业财对账阻断类差异」由对账报表独立承载（二期候选）、「分录科目不存在」由冻结守卫前置阻断（检查不重扫，§9.3 注明）；接口失败行单一 item（REJECTED/SYNC_FAILED 区分保留在摘要）；jobType `CLOSE_CHECK`（工单原文 `PERIOD_CLOSE_CHECK`，以实现为准）；列表跨度 2 个连续自然月（31 天的自然月映射）；NEW 归提示项（月末未生成允许次日补）。§7.3/§9.3/§10.3/GLOSSARY 已同步。
