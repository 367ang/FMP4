# jobs — 任务中心

对应后端 `job` 模块。建设阶段：P1 任务框架（W3）＋ P3 接口任务（W9）＋ P5 任务中心页面（P5-10 已交付）。

| 二级页面 | 路由 | 主要动作 |
| --- | --- | --- |
| 计划任务 | `/jobs/scheduled-jobs` | 列表（默认当月、URL 同步、服务端分页）、新建/编辑（Cron 校验提示、任务类型下拉、参数 JSON）、启停开关（CAS，409 提示刷新）、立即执行（`ConfirmDangerModal` 二次确认 → run-now → `BatchStatusPoller` 轮询 → 终态后失效列表与运行日志缓存） |
| 运行日志与批次 | `/jobs/batches` | 批次列表（jobType/状态筛选、四态统计、错误信息摘要列、时间）、批次详情抽屉（params、item 统计、最近一次运行、错误信息、逐条结果表——服务端分页、明细状态筛选、resultMessage 完整展示）、重跑（仅 `INTERRUPTED`/`FAILED`，二次确认后轮询）；运行日志 Tab（worker/状态/错误信息，可按批次 ID/状态筛选） |

- `/jobs` 重定向到 `/jobs/scheduled-jobs`；菜单「任务中心」下两个子项。
- API 客户端 `web/src/api/jobs.ts`：字段类型全部来自契约生成（`src/api/schema.d.ts`），错误统一 `ApiError` + `ErrorAlert`（含 traceId）。
- 任务类型下拉为静态清单（当前无 jobType 列表端点）：`INGESTION_SYNC`、`ACCOUNTING_GENERATION`、`ACCOUNTING_ROLLBACK`；P5-11 新增任务类型后在此与 `jobCenterUtils.ts` 的 `JOB_TYPE_OPTIONS` 同步补齐。
- 后端未做 run-now 的 `requestId` 幂等（工单 09 交付记录），前端提交期间禁用「立即执行」按钮防重。

模块私有小组件遵循约定：优先提升至全局 `src/components/`；确属模块私有者在开发时于本模块下新增 `components/`（现有：`BatchDetailDrawer`），不预建空壳。
