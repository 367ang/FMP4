# P4 会计闭环 · 任务拆分包

> 依据《[会计中台系统概要设计](../../design/会计中台系统概要设计.md)》（最高权威）与 2026-11-21 grilling 全量决议（含《[逆向账务设计方案](../../design/逆向账务设计方案.md)》v2 收敛稿）拆分。
> 对应实施计划 §4.5（P4-01～P4-10），准出 = ATS-1～4 自动化通过 + 核心异常测试通过 + 无 S1/S2 + 后端负责人账务写入路径审查 + M4 验收签字。
> 关键 ADR：[0005 统一冲销凭证模型](../../adr/0005-unified-reversal-voucher.md)、[0006 双表双事件逆向设计](../../adr/0006-dual-table-dual-event-reversal.md)。

## 任务包清单

| # | 任务包 | 周 | 主要需求 |
| --- | --- | --- | --- |
| [01](issues/01-event-source.md) | 事件来源（目标表两模式 + 受限 SQL 安全 8 项 + 可选筛选条件）+ 前端页 | W10 | BR-C1 |
| [02](issues/02-accounting-event.md) | 会计事件与子事件（含冲销事件三属性）+ 前端页 | W10 | BR-C2 |
| [03](issues/03-classification-entry-rule.md) | 会计分类、分录规则、映射维护 + 事件级冻结快照 + 前端页 | W10 | BR-C3～C5 |
| [04](issues/04-cancel-chain.md) | 取消链路：`tgt_pay_order_cancel` 迁移 + `PAY_ORDER_CANCEL` 接口 + 取消样本 | W10～11 | BR-B1/B2、逆向 v2 |
| [05](issues/05-pay-order-accounting-config.md) | PAY_ORDER 会计侧配置包扩展（E成交 + E取消 + 黄金期望凭证） | W11 前置 | BR-C1～C5 |
| [06](issues/06-execution-batch.md) | 执行批创建与自动生成链路（标准正向 + 冲销事件处理路径） | W11 | BR-D1 |
| [07](issues/07-voucher-posting.md) | 凭证落库、按月编号与借贷完整性（posting） | W11 | BR-D1/D4 |
| [08](issues/08-projection.md) | 投影三表（APPLY/REVERSE 幂等 + 重算比对） | W11 | BR-D1、BR-F1 |
| [09](issues/09-rollback.md) | 错误回滚 + 财务回滚（异步批次 + REVERSAL 联动分支） | W12 | BR-D2 |
| [10](issues/10-reversal-unified.md) | 红冲（人工命令 + 数据驱动统一冲销凭证） | W12 | BR-D3 |
| [11](issues/11-manual-voucher.md) | 手工凭证 + 附件 + 复核 | W13 | BR-D4 |
| [12](issues/12-basic-query.md) | 基础凭证查询 + 事件账务查询（API + 页） | W13 | BR-E1/E4 |
| [13](issues/13-test-wrapup.md) | 测试收口（ATS-1～4、并发/恢复、5,000 条基准、M4 材料） | W14 | ATS-1～4、N2/N6/N7 |

## 依赖链

```text
01 → 02 → 03 → 05
04（可与 01～03 并行，P3 既有件）
06 依赖 03/04/05；07 → 08 同链串行
09、10 依赖 08（且 10 与 06 共用同一「复制取反」路径）
11 依赖 07/08（不依赖执行批）
12 依赖 06～11；13 收口
```

## 开工方式（已决）

(β) 团队并行：写域拆分 `rule` / `ingestion` / `accounting` / `posting` / 前端；关键链 06→07→08 由单人持有；01～04 与 11 可并行。

## 移交 P5 backlog

- 对账/关账新增差异类型「**同期红冲对**」（同期正向与冲销并存、净 0、明细两行）——以可见性替代「跳过入账」机制（逆向 v2 D-R10，已补入实施计划 P5-04）。
- `NO_POSTING` 若 P5 关账落地后财务确需排除特定记录，按变更流程立项（当前无生产者、纯枚举预留）。
