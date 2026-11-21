# 04: 取消链路——B 表迁移 + PAY_ORDER_CANCEL 接口 + 取消样本

**What to build:** 逆向账务 v2 数据侧：`tgt_pay_order_cancel` 目标表 B（`cancel_biz_no` 唯一键 / `order_no` 关联键 / `cancel_date` 入账日期）Flyway 迁移与逻辑视图；`PAY_ORDER_CANCEL` 取消接口定义与发布；数据规则映射（`accounting_date = cancel_date`）；取消样本。**全部走 P3 标准件，A/B 互不更新，防覆盖红线零改动、零新增同步能力。**

**Blocked by:** 无（P3 既有件）

**Status:** ready-for-agent

- [x] V28 迁移：`tgt_pay_order_cancel`（不含金额——一期仅全额复制红冲，部分冲销不做不埋点）+ `v_tgt_pay_order_cancel` 逻辑视图 + 目标元数据注册；控制字段复用 `target_record`（`accounting_status NOT NULL DEFAULT 'NEW'`）
- [x] `PAY_ORDER_CANCEL` 接口定义：取消单号业务唯一键，发布走 P3 模板机制；`PAY_ORDER`（A 表）零触碰
- [x] 数据规则：`order_no`/`cancel_date` 直传入 B；`accounting_date` 固定取 `cancel_date`（取消日期即入账日期，红线 8 无 `now()`；因 P3「SOURCE_FIELD 来源字段同规则内唯一」约束（V18 部分唯一索引），归期不经规则配置、由执行层固定映射 `cancel_date`，见 `TargetSyncLineExecutor`）
- [x] 取消样本：跨月取消（对 11 月正单于 12 月取消）、取消先于正向到达、同一原单重复取消，供包 06/13 使用（`config/pay-order/samples/pay-order-cancel-*.json`）
- [x] 同报文重推走 P3 接口幂等返回原结果；B 不写任何 A 字段（`PayOrderCancelChainIT` 断言 A 表推送前后逐行一致）
- [x] 测试（Testcontainers）：取消报文接入/防重/归期（`accounting_date=cancel_date`）、A 表无任何变更断言（`PayOrderCancelChainIT`，Docker Testcontainers / 本地 PG 双模式，4 用例全过）
