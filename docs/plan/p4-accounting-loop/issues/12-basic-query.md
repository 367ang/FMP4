# 12: 基础凭证查询 + 事件账务查询（API + 页）

**What to build:** P4 最小闭环查询（P4-09；导出、五类完整报表、对账、关账归 P5）：凭证列表 + 分录明细抽屉；事件账务列表（状态/remark/批次/处理历史/原单穿透）；手工凭证查询入口。支撑 ATS-1～4 与联调，非完整报表域。

**Blocked by:** 06～11 全链路就绪

**Status:** ready-for-agent

- [x] 凭证查询：`GET /vouchers`（列表：凭证号/日期/来源/三态/冲销标识）+ `GET /vouchers/{id}/entries`（分录明细：科目、方向、金额、币种）；系统/手工区分标识；红冲/回滚状态用中性灰 `StatusTag`、负数金额红字（前端设计规范）
- [x] 冲销凭证展示「原凭证」穿透入口（`reversal_of_voucher_id`）；原凭证反向展示其红冲凭证
- [x] 事件账务查询：按事件 + 日期范围 + 状态过滤目标记录；`remark` 完整展示；处理历史（`accounting_attempt`）与批次（`batch_job` 统计经 `BatchRuntime.status` 组合 `accounting_batch`）穿透；原单穿透至接口行（E取消 记录穿透 B → 取消接口行）
- [x] 交互约定（概要设计 §4.2）：默认当月、跨度最多 31 天、服务端分页、筛选条件进 URL search params、错误展示完整 `remark` 与 `traceId`
- [x] 查询与导出同数据权限、同有效事实口径（本包不交付导出端点）
- [ ] 前端：`web/src/modules/accounting/` 凭证列表页（明细抽屉）、事件账务页（创建/回滚入口占位复用既有批次状态组件）；API 类型由 OpenAPI 生成（后端契约已导出至 web/openapi.json——本条归 12FE 前端任务交付，见 task-17）
- [x] 测试：列表过滤与分页、穿透链路（凭证↔目标记录↔接口行双向）、冲销凭证原凭证入口、状态展示口径（N1）