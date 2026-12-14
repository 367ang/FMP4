# posting — 凭证与汇总投影

| 项 | 内容 |
| --- | --- |
| 职责 | 凭证头/分录写入、手工凭证复核、红冲、两类回滚、汇总与科目日发生投影、按月凭证编号 |
| 不承担 | 上游接口协议；规则匹配（按传入快照执行落库） |
| 表所有权 | `voucher` · `entry_line` · `voucher_attachment` · `entry_daily_summary` · `subject_daily_activity` · `projection_ledger` · `voucher_sequence` |
| 建设阶段 | P4（W11～W13，P4-04～P4-09） |

## 分层

`api/` 手工凭证 CRUD、`/vouchers/{id}/review`、`/vouchers/{id}/reversals` 端点 · `service/` 生成生效、复核通过、红冲、回滚、投影应用/反向应用 · `domain/` 三态分离模型（`accounting_status` / `review_status` / `effective_status`）、编号、平衡与投影算法 · `infra/` 对应 Mapper。

## 列表排序契约（ADR-0010）

`GET /api/v1/vouchers`（凭证列表）支持 `sortField`（enum 白名单 voucherNo/accountingDate/sourceType/
reviewStatus/effectiveStatus/entryKind，非法 400 `POST_SORT_FIELD_INVALID` / `POST_SORT_ORDER_INVALID`）+
`sortOrder`（asc|desc）；只传 sortField 默认升序，全空 = 默认会计日期倒序（id 稳定次序键）。
校验经 `shared/api/ListSortSupport`（B3a 泛化），mapper `<choose>` 映射固定列名（红线 9）；
导出保持固定 keyset 序，不随排序参数变化。

## 关键约束

- 凭证事实与汇总投影**同一本地事务**；投影 `APPLY`/`REVERSE` 幂等，由 `projection_ledger` 唯一键兜底。
- 红冲：事实层保留原借贷方向、金额取相反数；仅翻转一次经济方向；对向展示只在查询层转换。同一原凭证仅一张有效红冲。
- 财务回滚按原凭证投影反向冲减，不得按当前规则重算；历史凭证号码不复用。
- 普通凭证金额为正、红冲行允许为负；金额 `NUMERIC(28,2)`，禁浮点。
