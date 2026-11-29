# 10: 任务中心页面

**What to build:** 「任务中心」两页：计划任务（列表、新建/编辑 Cron 与参数、启停、立即执行）与运行日志/批次（列表、详情抽屉：统计、逐条结果、错误信息、重跑）。立即执行与重跑走二次确认并展示影响范围。

**Blocked by:** 02、09

**Status:** done（2026-11-29，合并 `63dfb8c`；「逐条结果」与「列表错误信息摘要」随补充工单 09b 交付）

- [x] 计划任务页：服务端分页、URL 同步、默认当月；表单校验 Cron；启停 CAS 冲突 409 提示
- [x] 运行日志/批次页：列表（状态用字典）、详情抽屉（统计、运行记录、错误信息）、重跑按钮（`ConfirmDangerModal`）——逐条结果待 09b 补端点后接入
- [x] 立即执行后轮询批次状态（复用 `BatchStatusPoller`），完成后自动失效列表缓存
- [x] `StatusTag` 字典补计划任务/批次相关缺失编码（新增 `ENABLED`，停用复用 `DISABLED`）
- [x] 页面测试（S4）：列表渲染、表单校验、二次确认、轮询（两页 13 用例 + 路由 6 用例）

**交付记录**：路由 `/jobs/scheduled-jobs`、`/jobs/batches`，`/jobs` 重定向；菜单「任务中心」两个子项；`web/src/api/jobs.ts` 只用生成类型，`fetchBatchStatus` 把批次五态映射为轮询器四态；立即执行后失效 `scheduledJobs`/`batchJobs`/`jobRuns` 三组缓存，提交期间按钮禁用防重（后端 run-now 未做 requestId 幂等）。已登记口径：计划任务列表无创建人列（契约无该字段，改展示更新时间）；任务类型下拉为静态清单 `JOB_TYPE_OPTIONS`（无 jobType 列表端点，11 不新增类型）。评审提出的重复（第 4 份 `toApiError`、状态文案与字典重复、api 层反向引用组件类型）随 09b 收口。
