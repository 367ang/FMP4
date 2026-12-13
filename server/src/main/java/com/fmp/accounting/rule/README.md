# rule — 规则配置与发布

| 项 | 内容 |
| --- | --- |
| 职责 | 条件组/筛选组（结构化 AST）、数据映射/映射维护、会计事件及子事件、会计分类、分录规则及不可变发布快照（`rule_release`）；产品上「条件组+数据映射」属数据引擎、「筛选组+映射维护」属会计引擎，后端合并为一套构件 |
| 不承担 | 任意脚本执行（无 SpEL/脚本引擎）；规则运行时执行归 accounting / ingestion 按快照解释 |
| 表所有权 | `filter_group` · `filter_condition` · `mapping_def` · `mapping_item` · `rule_release` · `event_source` · `accounting_event` · `sub_event` · `accounting_class` · `accounting_rule` · `accounting_rule_field` |
| 建设阶段 | P2（W4～W6，条件 AST 与映射）；P4（W10，事件/分类/分录配置 P4-01～P4-02） |

## 分层

`api/` 配置 CRUD 与 `/freeze`、`/unfreeze`、`/validate`、`/preview` 动作端点 · `service/` 冻结前完整性校验、版本管理 · `domain/` 条件 AST、映射、事件、分类、分录模型与类型检查 · `infra/` 对应 Mapper。

## 列表排序契约（ADR-0010）

`GET /api/v1/event-sources`、`/accounting-events`、`/accounting-classes`、`/mappings`、
`/filter-groups` 五个分页列表端点支持 `sortField`（enum 白名单 code/name/status/rowVersion/updatedAt，
非法 400 `RULE_SORT_FIELD_INVALID` / `RULE_SORT_ORDER_INVALID`）+ `sortOrder`（asc|desc）；
只传 sortField 默认升序，全空 = 默认编码序。校验经 `shared/api/ListSortSupport`（B3a 泛化），
mapper `<choose>` 映射固定列名（红线 9）。

## 关键约束

- 配置头保存稳定业务标识，版本保存可执行内容；`DRAFT` → `FROZEN` → `DISABLED`；冻结生成不可变 `rule_release`（含 `content_hash` 与依赖版本），解冻即复制新草稿。
- 发布快照必须内联或固定依赖版本（事件、分类、分录、筛选、映射、值集、凭证表结构）；运行时不得回查“当前最新”。
- 自定义 SQL 仅限事件来源：单条 `SELECT`、解析器校验、表白名单、只读账号、绑定变量、语句超时与扫描限制；冻结后 SQL 文本入快照记哈希。
