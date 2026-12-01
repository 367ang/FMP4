# 06: 查询契约收紧 + 凭证/事件账务导出

**What to build:** P4-12 的凭证与事件账务查询响应从松散 Map 收紧为强类型 schema（OpenAPI 先行、前端类型重生成、页面改用生成类型）；凭证列表、事件账务列表按当前条件导出，凭证明细抽屉可导出单张分录。导出端点放在拥有查询的模块旁，口径由「同一查询服务」保证。

**Blocked by:** 02

**Status:** done（2026-11-29，合并 `aed0b96`）

- [x] 强类型 schema：凭证分页/详情/分录，事件账务分页/详情/处理历史/原单穿透；契约与前端生成类型同步提交
- [x] `GET /api/v1/vouchers/export`、事件账务记录导出、单张凭证分录导出：复用同一查询服务的 keyset 导出（共用条件），每批 2,000 行、语句超时、上限 100,000 → `422`
- [x] IT：各导出 xlsx 行集 = 同条件在线 JSON 行集（含 31 天上限与筛选参数一致；batch-size 调为 2 的跨批用例证明 keyset 循环）
- [x] 三处（凭证列表、事件账务列表、凭证明细抽屉）接入导出按钮（下载钩子）
- [x] 概要设计 §10.3 端点清单补充导出端点与归属说明

**交付记录**：DTO——posting `VoucherListResponse`/`VoucherDetailResponse`/`VoucherEntryResponse`/`VoucherAttachmentView`，accounting `EventRecordListResponse`/`EventRecordDetailResponse`/`EventAttemptResponse`/`EventSourceLineResponse`；列表行 DTO 用 `@JsonNaming` snake_case 以保持 P4-12 既有 JSON 键名不变（非破坏性变更；与仓库其它 DTO 的 camelCase 风格不一致属已登记的兼容约定）。导出执行模板上提为 `shared/support/XlsxExportSupport`（集中读取 `fmp.export.max-rows` 与 `fmp.export.batch-size`；`checkLimit` → `keysetIterator` → `write` → `streamingXlsx`，无业务逻辑）；导出的枚举列输出与前端 `StatusTag` 字典逐字一致的中文文案（posting 领域枚举新增 `label()`，accounting 用模块内标签映射）；错误码 `POST_EXPORT_TOO_LARGE`/`ACC_EXPORT_TOO_LARGE`（422，details 含 total/maxRows）；`spring.mvc.async.request-timeout=120000`。已登记：null 字段由省略改为显式输出 `null`、`sourceLine` 无来源时为 `null`（前端已适配）；分录行号以文本列导出。留给 07：凭证号筛选为精确等值而页面占位写「模糊/精确」。
