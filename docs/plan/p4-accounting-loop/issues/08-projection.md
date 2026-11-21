# 08: 投影三表——同事务 APPLY/REVERSE 幂等 + 重算比对

**What to build:** `posting` 投影层：`entry_daily_summary`（按日 + 凭证表汇总维度，`dimension_json`+`dimension_hash` 唯一）、`subject_daily_activity`（租户/组织/账套 + 日期 + 科目 + 币种）、`projection_ledger`（`(voucher_id, APPLY)` 与 `(voucher_id, REVERSE)` 各自唯一）。增量 upsert 随凭证生效/红冲/回滚同事务维护；「可重算」以测试与校验 SQL 证明，不交付运行时重算命令（grilling 决议 D14）。

**Blocked by:** 07 凭证落库

**Status:** ready-for-agent

- [ ] 同一本地事务写凭证事实与投影（红线 3）；固定维度顺序原子 upsert 降低热点行死锁
- [ ] APPLY 幂等：`projection_ledger (voucher_id, APPLY)` 唯一，重放只生效一次；REVERSE 与 APPLY 严格对称；回滚重试不重复冲减
- [ ] 红冲负数行按自身维度 APPLY 负向值（R1 表示，无借贷互换）；分录只落末级（三级）科目，父级仅汇总（§7.7）
- [ ] 「投影可重算」证据：集成测试断言 `投影 == SUM(有效分录)`（重放、反向、kill 恢复后各断言一次）；关账平衡校验 SQL（分录 vs 投影 vs 账表）留接口供 P5-04 调用
- [ ] 不建运行时重算命令；漂移视为 S1 停机排查
- [ ] 测试（Testcontainers）：多凭证共享行累加、红冲归零、回滚冲减、幂等重放、并发 upsert、索引与唯一约束触发
