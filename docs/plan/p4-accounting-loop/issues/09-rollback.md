# 09: 错误回滚 + 财务回滚（异步批次 + REVERSAL 联动分支）

**What to build:** 回滚命令 `POST /api/v1/accounting-rollbacks`：回滚类型（ERROR/FINANCIAL）为命令参数（操作员显式二选一，逐条前置状态校验、不匹配记跳过并说明原因）；条件 = 会计事件 + 会计日期范围 + 可选 bizNo；两类回滚均异步批次执行（`202 + batchId`，复用 `job` 框架新 jobType，逐条独立事务 + CAS + 投影幂等，前端轮询）；财务回滚识别冲销凭证联动恢复原单。不引入「仅限本人创建」限制（grilling 决议 D12/D16/D20、D-R9）。

**Blocked by:** 08 投影三表

**Status:** ready-for-agent

- [x] 错误回滚（前置 `GENERATED_ERROR`）：校验不存在有效凭证 → 清 `remark`/`batch_id` → 状态回 `NEW`；处理历史保留
- [x] 财务回滚（前置未红冲 `GENERATED`）：原凭证标 `ROLLED_BACK`（**逻辑失效，不物理删除**，血缘/审计完整）→ `projection_ledger (voucher_id, REVERSE)` 幂等反向冲减 → 目标回 `NEW`、批次字段清空
- [x] REVERSAL 联动分支：回滚 `entry_kind=REVERSAL` 冲销凭证时，同事务联动恢复原单 A `REV_GENERATED→GENERATED`（CAS）并清空 `reversal_date`；B 回 `NEW`
- [x] `requestId` 幂等（重复返回原批次）；`REV_GENERATED` 记录不可直接财务回滚（提示先回滚冲销凭证）
- [ ] 前端：回滚发起页（事件必选 + 日期范围 + 类型选择）、危险动作二次确认展示影响范围、批次进度轮询与逐条结果（后端契约已就绪（openapi accounting-rollbacks）——本条归 12FE 前端任务随 P4-12 页面交付）
- [x] 测试（Testcontainers）：重复回滚不重复冲减（幂等）、并发回滚与冲销竞争只有一方成功、REVERSAL 联动原子性（无中间态）、跳过记录留痕、历史凭证与处理轨迹保留