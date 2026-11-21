# 06: 执行批创建与自动生成链路（标准正向 + 冲销事件处理路径）

**What to build:** `accounting` 模块落地：`POST /api/v1/accounting-batches`（`202 + batchId`）、`accounting_batch`/`accounting_attempt`、`BatchHandler` 实现；标准正向处理链（选数→快照匹配分类/分录→校验→落账）；冲销事件处理路径（关联键定位原凭证→复制取反→A/B 状态同事务联动）；六种失败分支。

**Blocked by:** 03 配置冻结能力；04 取消链路；05 PAY_ORDER 会计配置

**Status:** ready-for-agent

- [ ] 经 `BatchRuntime.launch` 创建 `batch_job` + `prepare` 同事务写 `accounting_batch`（`batch_id` PK 与 batch_job 1:1，只存 `release_id`/事件/日期范围/`request_id`，不存状态与计数）；`requestId` 幂等，重复返回原批次
- [ ] 正向选数：`NEW` + 来源筛选条件 + `accounting_date ∈ 批次范围`，keyset 排序；按 `NEW + row_version` CAS 抢占
- [ ] 正向处理：加载事件快照（release_id 固定，重试沿用）→ 分类匹配 → 分录取值 → 必输/类型/长度/精度/科目有效/同凭证同币种借贷平衡校验；失败仅置 `GENERATED_ERROR` + 完整 `remark` + `accounting_attempt`，不写凭证与投影
- [ ] 冲销路径：选数同为标准正向逻辑（B 的 `NEW` + `accounting_date=cancel_date` 范围）；读三属性快照 → 按关联键查 A 与有效正向凭证 V1 → 调用包 10 统一「复制取反」服务生成 V' → 同一事务：负向投影 APPLY、`A CAS: GENERATED→REV_GENERATED + reversal_date`、`B CAS: NEW→GENERATED + batch_id`、attempt 与审计
- [ ] 冲销失败分支（B→`GENERATED_ERROR` + remark，可重试自愈）：原单不存在 / 关联键命中多条 / 原单 NEW / 原单 `GENERATED_ERROR` / 原凭证已 `ROLLED_BACK` / 原凭证已有有效红冲
- [ ] 逐条独立事务、失败隔离；批次中断标 `INTERRUPTED` 可重跑，三防线（CAS/红冲唯一/`projection_ledger`）保证不重复入账
- [ ] `accounting` 不依赖 `job`、不直读 `batch_job`/`batch_item`（ArchUnit 维护）
- [ ] 测试（Testcontainers）：正向成功/校验失败、冲销六分支、并发抢占（20 并发单凭证）、kill 重跑、批次统计口径（`batch_job` 唯一来源）
