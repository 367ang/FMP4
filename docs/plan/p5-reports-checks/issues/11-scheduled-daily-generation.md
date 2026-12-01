# 11: 账务日生成

**What to build:** 财务在任务中心配一条按日运行的账务生成计划（会计事件 + `TODAY`/`YESTERDAY` 窗口），调度器创建批次时解析为绝对日期并固定当时最新的冻结版本；批次详情可见日期窗口与版本来源（计划/手动）。BR-A5「账务按日定时生成」自此有可达路径。

**Blocked by:** 10

**Status:** done（2026-11-29，提交 `e1bce32`/`30f81cf`/`05260ac`）

- [x] 会计生成批参数支持相对窗口 `TODAY`/`YESTERDAY`（仅两个），批次创建时解析为绝对日期写入 `accounting_batch`；非法窗口 400
- [x] 版本固定：批次创建时刻取最新冻结版本写入 `accounting_batch.release_id`；计划任务本身不持有版本；手动批行为不变
- [x] 批次详情返回日期窗口、`release_id` 与版本来源；任务中心批次抽屉展示
- [x] IT（S2）：调度触发 → 批次日期 = 解析后的绝对日期；规则重新冻结后下一次计划运行使用新版本；重试沿用原版本
- [x] 概要设计 §8.1 补计划任务版本固定口径（ADR-0009 已记录）

**交付记录**：params 形态——`{"eventId":<事件id>,"dateWindow":"TODAY|YESTERDAY"}`（与绝对日期+显式版本二选一，窗口批不传 releaseId）；`BatchHandler` 新增 default `validateParams`（shared/batch），`BatchHandlerRegistry` 暴露按 jobType 校验，计划任务创建/更新与 `POST /api/v1/batch-jobs` 建批前调用（错误码 `ACC_BATCH_PARAMS_INVALID` 400），其它 handler 保持默认。版本固定落在 `AccountingBatchHandler.prepare`：以批次创建时刻（shared `BatchContext.createdAt()`，worker 从 batch_job 取值传入，accounting 不读 batch_job）经服务器默认时区换算解析窗口为绝对日期、取事件级与来源级当时最新冻结快照，在 worker 首次认领时连同窗口留痕写入 `accounting_batch` 固化（V36 expand-only 新增 `source_release_id`/`date_window`/`batch_kind` 三列；计划批 requestId=`sched-{batchId}`、created_by=`system`）；`selectItemKeys`/`processItem` 一律读扩展行固化值，重跑沿用同一行（版本与日期不变）。已登记口径：扩展行在批次创建事务之外（worker 认领时刻）落库，解析基准为批次创建时刻——「23:59 建批、00:00 认领」TODAY 归到建批当天（IT 覆盖）；`versionSource` 不由新端点返回（accounting 不得读 `batch_job` 的 scheduled_job_id），前端组合 batch-jobs 详情判定（计划/手动）。`accounting_batch` 承载账务生成与执行回滚两类批次（`batch_kind`），`GET /api/v1/accounting-batches/{id}` 据实返回真实 jobType + `dateWindow`，404 统一错误体。IT（S2）：`AccountingGenerationScheduleIT` 8 用例（当日/昨日窗口解析与固定版本、窗口以批次创建时刻为基准解析、重新冻结后新版本且首次批次行不变、重跑沿用原版本、非法窗口计划任务与 POST batch-jobs 均 400、详情端点字段与 404、回滚批返回真实任务类型）。契约 119 paths（`30f81cf`/`f70356d`）。
