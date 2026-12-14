# AGENTS.md

面向在本仓库工作的 AI 编码代理与自动化工具。目标：让任何代理在不通读全部文档的前提下，快速找到权威依据、遵守账务正确性红线、不做超出范围的事。

## 交流与产出语言

- 对话、注释、提交信息、文档一律使用**简体中文**。
- 代码标识符（类名、变量、JSON 键）与 CLI 命令保持英文原样，不翻译。

## 项目是什么

FMP4 · 会计中台：以配置化方式完成「业务数据 → 目标数据 → 会计凭证 → 汇总账表 → 查询与对账」闭环的会计中台。一期交付单组织、单账套的 P0 核算能力闭环，按 18 周实施计划推进（P0～P6 阶段，任务编号 `P<阶段>-<序号>`）。

**双引擎定位**（产品能力域，非后端模块）：数据引擎与会计引擎以**目标表**为界——数据引擎止于目标表（上游接入 → 条件组/数据映射 → 目标层），会计引擎始于目标表（事件来源 → 会计事件 → 会计分类 → 会计规则 → 凭证生成）且止于凭证生成；凭证落库/投影/回滚/红冲/手工/关账归「账务处理」独立域。

**当前仓库状态**：P1 平台骨架、P2 配置基础、P3 数据引擎、**P4 会计闭环与 P5 报表检查已交付（M1～M4 验收证据齐备，[M4 验收报告](docs/plan/p4-accounting-loop/M4-验收报告.md)；P5 收口证据见 `docs/plan/p5-reports-checks/`）**——构建工程（`server/pom.xml`、`web/package.json`）与 CI 正式流水线（`.github/workflows/ci.yml`，纯 run 实现）就绪；`iam`/`masterdata`/`ingestion`/`rule`/`job`/`audit`/`accounting`/`posting`/`reporting` 九模块已实现。**P4 交付内容**：事件来源（两模式+安全 8 项）、会计事件（冲销事件三属性）、分类/分录/映射与事件级冻结快照、取消链路（双表双事件）、执行批双路径、凭证/编号/借贷平衡、投影三表、统一冲销（人工+数据驱动同路径）、两类回滚（REVERSAL 联动）、手工凭证（复核+附件确认流）、基础查询、5,000 条基准。**P5 交付内容**：报表四页（科目余额表/科目明细账/业财对账/关账检查）+ 统一导出（后端 `.xlsx`）+ 任务中心（计划任务/批次/账务日生成）+ 查询契约收紧 + 规则守卫 + Playwright ATS-1～5（e2e 夹具自足）。任务包与验收见 `docs/plan/p4-accounting-loop/` 与 `docs/plan/p5-reports-checks/`。占位包与占位目录是刻意的预留约定（模块包用 `package-info.java` 与 README，`mapper/`、`test/` 子目录用 `.gitkeep`），**不要清理它们**；开发到对应模块时以实际文件替换。

## 权威文档与决策顺序

| 优先级 | 文档 | 用途 |
| --- | --- | --- |
| 1 | [docs/design/会计中台系统概要设计.md](docs/design/会计中台系统概要设计.md) | 最高权威：双引擎定位、模块边界、数据模型、规则配置、API、测试与验收 |
| 2 | [docs/requirements/财务中台BRD.md](docs/requirements/财务中台BRD.md) | 范围口径（第十章分期表）；需求编号 `BR-*` |
| 3 | [docs/plan/会计中台系统实施计划.md](docs/plan/会计中台系统实施计划.md) | 任务拆分、DoR/DoD、质量门禁、需求追踪矩阵 |
| 4 | [docs/requirements/会计中台PRD.md](docs/requirements/会计中台PRD.md) | 页面、字段、交互与领域细节补充 |
| 5 | [docs/requirements/会计中台产品设计书.md](docs/requirements/会计中台产品设计书.md) | 产品设计基线（派生）：双引擎分界、条件组/筛选组分列；与概要设计冲突时以概要设计为准 |

规则：

- 动手前先定位任务对应的 BR/ATS/NFR 编号与概要设计章节；文档间口径冲突时，以**概要设计**为最高权威，其次 BRD、再次实施计划、最后 PRD（概要设计 §1.5 列有已知文档差异口径）。
- 修改核心数据模型或事务语义时，同步更新概要设计对应章节——文档是共同基线，不是事后补写的说明。
- 需求、错误码、页面清单、追踪矩阵随代码变更同步更新（DoD 第 4 条）。
- 当工作任务、项目状态、构建命令、模块边界等工程事实发生变化时，须同步更新本文件（AGENTS.md）与 README.md 的对应描述，保持文档基线不过期。
- 术语定义以 [GLOSSARY.md](GLOSSARY.md) 为准；架构决策见 [docs/adr/](docs/adr/)（0001 目标表强类型、0002 Kafka 上游接入、0003 批处理分层、0004 前端视觉语言、0005 统一冲销凭证模型、0006 双表双事件逆向设计、0007 关账检查批次项与不可变快照、0008 业财对账沿配置映射链、0009 计划任务批次创建时刻固定版本、0010 列表排序白名单契约）；文档分类索引见 [docs/README.md](docs/README.md)。

## 技术栈与边界

技术栈清单见 [README.md](README.md#技术栈)，版本以 `server/pom.xml`、`web/package.json` 为准。代理必须守住三条边界：

- 后端为 Spring MVC + 同步 JDBC，**不是 WebFlux**；账务主链路不走消息与缓存。
- Kafka 仅作上游接入的接收通道，Redis 仅作会话存储与幂等键/请求防重缓存；两者都不得扩入账务强一致路径。
- 一期不引入 Drools、Kubernetes、Service Mesh、独立调度服务，不以"更先进"为由提议引入。

## 仓库布局

完整目录树见 [README.md](README.md#目录结构)。代理需要记住的约定：

- 后端为单 Maven 模块化单体：9 个业务模块（各含 `api/` → `service/` → `domain/` → `infra/`）+ `shared`（`api/`、`config/`、`support/`）。
- Flyway 迁移在 `server/src/main/resources/db/migration/`（`V<version>__<desc>.sql`），MyBatis XML 在 `resources/mapper/<module>/`，测试镜像 main 包（`arch/` 为 ArchUnit 模块边界测试）。
- 前端 `src/app/` 为路由/会话/全局布局，`src/api/` 为 OpenAPI 生成类型与客户端，`src/modules/<module>/` 为业务模块（masterdata/ingestion/rules/accounting/reports/jobs）。
- 各模块职责、表所有权、建设阶段见其目录下 README；**修改某模块前先读它的 README**。

## 项目技能（.agents/skills）

`.agents/skills` 由 `npx skills` 管理，锁文件为 `skills-lock.json`；新增、升级或移除技能后，同步提交 `.agents/skills/` 与锁文件。代理侧只需记住项目覆盖：

- 视觉与交互以 Ant Design 5、概要设计 §4.2 与《[会计中台前端设计规范](docs/design/会计中台前端设计规范.md)》为准（`frontend-design`、`ui-ux-pro-max` 仅作参考）；视觉基准实物见 [style-explorations/reference.html](docs/design/style-explorations/reference.html)；`web-design-guidelines` 用于可访问性与交互审查，业务交互规则优先。
- `vercel-composition-patterns` 仅当组件存在真实复用/第二使用方时参考；`supabase-postgres-best-practices` 只参考通用 PostgreSQL 规则，忽略 RLS、Supabase 客户端与连接池章节。
- 带 `disable-model-invocation: true` 的技能（见各 `SKILL.md` frontmatter）只能由用户显式调用，模型不得自动触发。
- Claude Code 不读取 `.agents/skills`；如需在 Claude Code 中使用，由用户自行处理 `.claude/skills` 的链接或副本。

## Agent skills

### Issue tracker

本仓库的 issue 跟踪于 GitHub Issues（`367ang/FMP4`），技能通过 `gh` CLI 读写。见 `docs/agents/issue-tracker.md`。

### Triage labels

分诊使用五个默认标签：`needs-triage`、`needs-info`、`ready-for-agent`、`ready-for-human`、`wontfix`。见 `docs/agents/triage-labels.md`。

### Domain docs

单上下文布局：根目录 `GLOSSARY.md` + `docs/adr/`。见 `docs/agents/domain.md`。

## 后端规则

### 模块边界（ArchUnit 强制）

| 模块 | 职责 | 不承担 |
| --- | --- | --- |
| `shared` | 横切契约：统一错误体、分页约定、全局配置、traceId/幂等支撑、批处理 SPI（`batch/`：`BatchHandler`/`BatchContext`/`BatchLauncher`）与流式导出公共件（`support/`） | 任何业务逻辑、任何表所有权 |
| `iam` | 登录、会话、基础权限、上游客户端认证 | 二期组织级授权 |
| `masterdata` | 科目、值集、凭证表及引用约束 | 业务规则执行 |
| `ingestion` | 接口定义、原始报文、防重、验证、目标层同步 | 凭证生成 |
| `rule` | 条件、映射、事件、分类、分录规则及发布快照 | 任意脚本执行（无 SpEL/脚本引擎） |
| `accounting` | 事件选数、规则匹配、借贷校验、执行批业务处理（批次调度与状态机由 job 承载） | ERP 入账；凭证落库归 posting |
| `posting` | 凭证、手工复核、红冲、回滚、汇总投影、编号 | 上游接口协议；规则匹配 |
| `reporting` | 查询与对账模块：科目余额表、科目明细账、业财对账、关账检查及报表导出（全模块只读，读事实表/投影/快照走自己的只读 SQL） | 修改账务事实；凭证查询在 posting、事件账务查询在 accounting |
| `job` | 计划任务、任务中心 API、通用批处理执行层（认领、租约、并发限制、重试、统计）、`BatchHandlerRegistry`（worker 认领与入口校验共用）、运行日志 | 具体会计算法（只编排应用服务） |
| `audit` | 操作日志（追加式）、附件、原始数据清理留痕 | 业务状态判断 |

- 调用方向：配置与主数据被数据引擎和会计引擎引用；会计执行调用凭证投影；报表只读事实和投影。**禁止报表反向修改会计模块、禁止跨模块直接更新他方表**——每张表有唯一属主模块。
- 业务模块内分层：`api/`（端点）→ `service/`（用例编排）→ `domain/`（模型与算法）→ `infra/`（Mapper 等实现细节）；`shared` 只有 `api/`、`config/`、`support/`。
- 单一模块专用的类型不得放入 shared；出现第二个使用方之前留在所属模块内。
- 批次分层：`job` 拥有通用执行层 `batch_job`/`batch_item`（认领、租约、并发、重试、统计、批次状态机）；业务模块拥有业务扩展表与逐条处理历史（如 `accounting` 的 `accounting_batch`/`accounting_attempt`、`reporting` 的 `close_check_run`/`close_check_item`）。业务模块不直接读写 `batch_job`/`batch_item`，经 `shared` 批处理 SPI（`BatchHandler`/`BatchContext`/`BatchLauncher`）交互；`BatchHandler` 含 `prepare` 快照、`selectItemKeys`、`processItem` 与 `validateParams`（默认空，计划任务/建批入口按 jobType 校验参数）。

### 账务正确性红线（违反即 S1 缺陷）

1. **金额**：一律 `BigDecimal` / `NUMERIC`，JSON 中以十进制字符串传输；**禁止浮点参与任何账务计算**。普通凭证金额为正、红冲行允许为负，`NUMERIC(28,2)`。
2. **三态分离**：`accounting_status`（目标记录）/ `review_status`（手工凭证复核）/ `effective_status`（是否进入有效账表）不得混用。未复核手工凭证、生成失败、已回滚数据不得进入有效明细、汇总和科目层。
3. **同事务投影**：凭证事实与汇总投影在**同一本地事务**内写入；投影 `APPLY`/`REVERSE` 幂等，由 `projection_ledger` 唯一键兜底。一期不使用分布式事务。
4. **版本固定**：执行批创建时固定 `release_id`（`accounting_batch.release_id`）；发布快照（`rule_release`）不可变且内联/固定依赖版本；运行时不得回查"当前最新"配置；重试沿用原版本；修正规则后必须新建执行批。
5. **状态 CAS**：所有关键状态迁移使用带前置状态 + `row_version` 的条件更新；影响行数为 0 即停止，不得继续写凭证。禁止无前置条件的状态覆写。
6. **红冲**：事实层保留原借贷方向、反冲字段金额取相反数（凭证表 `reversal_flag` 承载取反范围）；经济方向只翻转一次；对向展示仅在查询层转换。同一原凭证仅一张有效红冲——**人工红冲命令与冲销事件（数据驱动）共用此约束，先到先得，且共用同一条「复制原凭证取反」代码路径**。冲销日期取冲销事件目标记录的入账日期字段（取消账务落取消发生期间）。财务回滚按原凭证投影反向冲减，不得按当前规则重算；冲销凭证（`entry_kind=REVERSAL`）回滚须联动恢复原单 `REV_GENERATED→GENERATED`。
7. **有效期**：统一 `[effective_from, effective_to)`；条件中的 `BETWEEN` 单独定义为包含两端；空值只由 `IS_NULL/NOT_NULL` 处理。
8. **确定性**：规则中禁止 `now()`、随机数、读取当前汇率；日期由批次显式传入并固化，保证同输入、同版本结果可复现。
9. **SQL 安全**：普通条件由后端解释结构化 AST；自定义 SQL 仅限事件来源——单条 `SELECT`、解析器校验、表白名单、只读账号、绑定变量、语句超时与扫描限制。禁止拼接 `ORDER BY`、表名或条件文本。
10. **审计**：`audit_log` 只允许追加；敏感凭据不得进入日志。

## 前端规则

- 目录与状态约定：服务端筛选条件进 URL search params；仅会话、默认组织等真正全局状态进应用上下文；按路由懒加载。
- 组件放置：优先提升至全局 `src/components/`（金额、状态、条件树、动态字段、穿透抽屉）；确属模块私有者在本模块下新增 `components/`，**不预建空壳**。
- 交互统一约定（概要设计 §4.2）：带期间页面首次进入默认当月、期间必填（缺失 400）、日期跨度最多 31 天；重置清空可清条件并自动查询（带期间页面期间恢复默认当月）；筛选/页码/排序状态进 URL search params；服务端分页；金额右对齐且仅做格式化展示（不用 `number` 运算）；危险动作（回滚、红冲、删除、冻结）二次确认并展示影响范围；异步动作返回批次号后轮询状态；错误展示完整 `remark`、规则路径和 `traceId`。
- 视觉与主题遵守《[会计中台前端设计规范](docs/design/会计中台前端设计规范.md)》：Geist 亮 / Linear 暗双主题（三态切换、默认跟随系统、`localStorage` 键 `fmp4-theme`）；密度两档（财务列表紧凑/配置器默认）；状态统一走 `StatusTag` 字典且**红冲/回滚用中性灰、负数金额用红**；危险确认统一 `ConfirmDangerModal`（不用 Popconfirm 承载影响范围）。
- 页面骨架统一 `PageShell` + `Panel`（`web/src/components/PageShell`、`Panel`）：`src/modules/**/pages` 禁止用 `Card` 当页面容器、禁止 `Typography.Title level={4}` 当页标题；表格页用 `ListToolbar` + `ServerPagination`，弹层用全局 `ConfirmDangerModal` / `ErrorAlert`，状态色只走 `StatusTag`。
- 主按钮色以 reference `--btn-bg` 为准（亮 `#171717` / 暗 `#5e6ad2`）；`--accent` 只用于链接、焦点、选中、进行中/进度；组件形态与页面骨架以 [reference.html](docs/design/style-explorations/reference.html) 为视觉基准。
- 列表操作列统一 `RowAction`（`web/src/components/RowAction`，容器 `RowActions`）三档语义色：查看=view 次要灰（hover 正文）、编辑/写=edit accent、危险=danger 红（《规范》§8.2，2026-12-13 修订 view 档）；危险动作仍走 `ConfirmDangerModal`，禁止页面内另写操作色。
- 列表页模式遵守《[会计中台前端B端模式规范化方案](docs/design/会计中台前端B端模式规范化方案.md)》与《规范》§8.3～§8.9：列设置统一 `TableColumnSettings`（主标识列与操作列不可隐藏，`localStorage` 键 `fmp4-cols.<pageKey>`）、空态两态 `ListEmptyState`（no-data/no-result）、筛选折叠 `ListToolbar advanced`（控件 ≥6 启用）、时间快捷项、长文本 `Typography.Text ellipsis/copyable`、操作列固定右侧。
- 新页面视觉验收按《规范》§8/§13，亮/暗两主题截图比对 reference.html；纯 token 改动不算完成对齐。
- 导出由后端按当前查询条件和权限生成 `.xlsx`，前端不拼接全量数据。
- API 类型由 `openapi-typescript` 从 OpenAPI 契约生成（`src/api/`），先契约后页面，不手写字段类型。

## 数据库规则

- 所有 DDL 和内置值集走 Flyway（`V<version>__<desc>.sql`），应用启动不自动改表。
- 迁移 **expand-only、向后兼容**：发布期间不执行破坏性删除；历史数据不可被新版本覆盖解释。
- 目标表模式：`target_record`（统一控制字段）+ `tgt_<business>`（强类型业务字段）+ `v_tgt_<business>` 逻辑视图（供规则选字段）。金额 `NUMERIC`、日期 `DATE`，不使用全字符串 `VALUEn` 列。
- 关键唯一约束由数据库兜底：单记录防重（部分唯一索引）、红冲防重、借贷平衡、投影幂等、接口防重（`source_record_key`）。

## API 契约

- 内部前缀 `/api/v1`；上游通用接口 `POST /api/v1/ingestion/{interfaceCode}/records`（`Idempotency-Key` + HMAC-SHA256 签名）。
- 通用约定：分页 `page/pageSize`；列表排序 `sortField`（逐端点 enum 白名单，非法 400）+ `sortOrder`（`asc|desc`，ADR-0010）；带期间端点期间必填（缺失 400）；更新携带 `version`，冲突返回 `409`；命令携带 `requestId` 幂等；异步批次返回 `202 + batchId`；金额十进制字符串；会计日期 `yyyy-MM-dd`、时间戳 ISO 8601；错误体统一 `code`/`message`/`details`/`traceId`。
- 破坏性契约变更必须协调前后端和测试，先改 OpenAPI 再改实现。

## 构建与测试

构建工程已就绪（`server/pom.xml`、`web/package.json`），门禁命令：

```bash
cd server && mvn verify                                  # 单元 + 集成 + ArchUnit 边界测试
cd web && pnpm lint && pnpm typecheck && pnpm test        # ESLint / 类型检查 / Vitest
cd web && pnpm audit                                      # 前端依赖漏洞扫描；后端 OWASP 与 CI job 见 README「依赖安全审计」
```

`pnpm e2e` 已承载 ATS-1～ATS-4 用户旅程与 AT-5 报表旅程（`at5-reports.spec.ts`：余额表勾稽 → 穿透明细账与分录 → 业财对账 → 关账检查列表与详情抽屉；环境探活门：后端不可达时显式 skip 退出 0；完整运行需本地 PG/Redis/Kafka/MinIO 或 compose 栈，夹具自足可重复）；CI 另跑 `pnpm build`。其余脚本见 `web/package.json`。

测试要求（DoD 摘要）：

- 新增或变更行为必须有单元、集成或端到端测试；**核心账务分支必须有针对性用例**。
- 后端测试镜像 main 包结构；`test/.../arch/` 的 ArchUnit 测试固化模块边界，新增模块时同步维护。
- 数据库集成测试用 Testcontainers（真实 PostgreSQL）。
- 必补异常场景见概要设计 §13.3（并发创建/红冲/复核、回滚重试不重复冲减、失败隔离、超时重跑等）。
- 缺陷分级：错账、重复入账、数据丢失、越权写账为 **S1 阻断**，立即停止相关合并。

## 提交与分支

- 提交信息遵循 **Conventional Commits**（`feat:`、`fix:`、`docs:`、`refactor:` 等），中文描述。
- 主分支保持可构建、可发布；功能使用短生命周期分支 + Pull Request；核心账务 PR 至少由后端负责人评审。
- 配置发布与代码发布分离：接口、事件和会计规则通过产品内版本冻结交付，不以直接改生产库代替。
- 可自动 git commit，不自动 git push。

## 代码风格

格式以 [.editorconfig](.editorconfig) 为准；匹配既有代码风格，不做无关重构。

## 范围纪律

- 一期不做：历史数据迁移、内部账户体系、多组织、多账套、ERP 实接、BI、审计日志查询页面、期间锁定、原始报文清理（N9，二期）。二期/远期需求不作为隐含任务混入。
- 任务进入开发前核对 DoR（有关联 BR/ATS/NFR 编号、明确验收条件、无未完成硬依赖）；完成后核对 DoD（见实施计划 §6.2）。
- 不确定会计口径时**停止并提问**，不在代码中临时创造业务口径——这类歧义必须由财务确认。
