# 07: 凭证落库、按月编号与借贷完整性（posting）

**What to build:** `posting` 模块凭证事实落地：`voucher`/`entry_line` 写入服务（供 `accounting` 执行批与手工凭证调用，按传入快照执行落库，不做规则匹配）；`voucher_sequence` 按月独立编号（`SYS-yyyyMM-000001`/`MAN-yyyyMM-000001`）；同凭证同币种借贷平衡校验与数据库约束兜底。

**Blocked by:** 03（凭证表结构与冻结快照就绪）

**Status:** ready-for-agent

- [ ] `voucher` 关键字段按概要设计 §7.5：身份（`voucher_no`/`voucher_family`）、日期（`accounting_date`/`accounting_month`）、三态（`review_status`/`effective_status`/`reversal_status`）、来源（`source_type`/`target_record_id`/`event_id`/`rule_release_id`/`batch_id`）、冲销（`entry_kind`/`reversal_of_voucher_id`）、审计与 `row_version`
- [ ] `entry_line`：科目编码/名称快照、`direction`、`amount NUMERIC(28,2)`、`currency`、`attrs JSONB`；普通凭证金额恒正、红冲行（`entry_kind=REVERSAL`）允许为负——约束在应用与数据库双层表达
- [ ] 编号：`(tenant, sequence_type, accounting_month)` 键 `UPDATE ... RETURNING` 原子分配；系统/手工独立序列；月份取会计日期所在月；已回滚凭证号码不复用（行保留自然成立）
- [ ] 借贷平衡：同凭证同币种借方合计 = 贷方合计，应用校验 + 延迟约束/等价数据库校验兜底
- [ ] 金额一律 `BigDecimal`，禁止浮点（红线 1）；写路径全部带前置状态与 CAS（红线 5）
- [ ] 测试（Testcontainers）：并发编号不重号、平衡约束触发、红冲行负数放行与普通行正数约束、号码不复用
