# P5 报表与检查 · 任务拆分包

## 交付总结（工单 15 收口，2026-12-01）

- **工单 01～15 全部 done**，集成分支 `feat/p5-reports-checks` 收口提交 `3c6fb70`，各工单验收清单与交付记录见 [issues/](issues/)，判断题逐条落在各工单交付记录末尾「收口结论」。
- **门禁结果（收口全量复跑）**：`mvn verify` Tests run 430 / Failures 0 / Errors 0 / **Skipped 243**（Testcontainers 门禁用例本机无 Docker 跳过，本地 PG 直连 IT 全量执行）；`pnpm lint && pnpm typecheck && pnpm test` 全绿；干净库 `pnpm e2e` **12 passed**（ATS-1～4 + home + 新增 AT-5 报表旅程）。无 S1/S2。
- **AT-5 报表旅程**：`web/e2e/at5-reports.spec.ts`——余额表勾稽 → 科目穿透到明细账 → 分录抽屉 → 凭证抽屉 → 业财对账行渲染 → 关账检查列表与详情抽屉；夹具自足，关账检查经真实 API 发起并等批次终态。
- **需求覆盖**：BR-E1～E5、BR-D5、BR-A5、N5 均有实现与测试证据（概要设计 §14 矩阵与实施计划 §5.1 任务级追踪已更新）；N9 原始报文清理顺延二期（§1.5/§7.8/§13.4、BRD 第十章、实施计划已标注）。
- **遗留清单（二期候选登记，均非阻断）**：工单 03 `dimension` 类型化/双重排序/api 目录 4 空格缩进；工单 04 方向文案前后端双份；工单 02/07 DayRangePicker 超限写 URL、凭证表下拉 `pageSize=200` 截断；工单 08 来源列空白字符串预览/运行期分歧；工单 12 对账状态文案双轨；工单 13 差异类型文案与 ObjectMapper 实例重复；工单 15 自身（ATS-3 e2e 对账计数断言、M5 验收报告独立成文、关账检查 UI 发起交互旅程）与工单 14 的异常清单穿透、对账类检查并入（已登记概要设计 §9.3）。完整分类见 [issues/15-wrapup.md](issues/15-wrapup.md)。

> 依据《[会计中台系统概要设计](../../design/会计中台系统概要设计.md)》（最高权威）、规格 [#18](https://github.com/367ang/FMP4/issues/18)、[ADR-0007](../../adr/0007-close-check-as-batch-items.md)/[0008](../../adr/0008-reconciliation-along-configured-mapping-chain.md)/[0009](../../adr/0009-scheduled-job-pins-release-at-batch-creation.md) 与 2026-11-29 grilling 全量决议拆分。
> 对应实施计划 §4.6（P5-01～P5-07），准出 = ATS-1～5 自动化通过 + 全量报表勾稽与导出通过 + 无 S1/S2 + M5 验收签字。
> 范围变更：N9 原始报文清理顺延二期（概要设计 §1.5）。

## 任务包清单

| # | 任务包 | 泳道 | 主要需求 |
| --- | --- | --- | --- |
| [01](issues/01-e2e-fixtures-self-sufficient.md) | e2e 夹具自足与串行执行 | 先行 | ATS 可重复（§13.3） |
| [02](issues/02-export-and-list-kit.md) | 导出与统一交互公共件（prefactor） | 先行 | N5 |
| [03](issues/03-subject-balances.md) | 报表骨架 + 科目余额表（tracer bullet） | A | BR-E3、BR-F1 |
| [04](issues/04-subject-balances-export.md) | 科目余额表导出（tracer 闭合） | A | BR-E3、N5 |
| [05](issues/05-subject-ledger.md) | 科目明细账 + 科目穿透 | A | BR-E2、BR-E3 |
| [06](issues/06-query-contracts-and-exports.md) | 查询契约收紧 + 凭证/事件账务导出 | B | BR-E1、BR-E4、N5 |
| [07](issues/07-unified-interaction-and-dictionary.md) | 统一交互落地 + 状态字典补齐 | B | N5、M4 移交 ③④ |
| [08](issues/08-rule-guards.md) | 规则守卫 | B | ADR-0008 前提、§5.3 |
| [09](issues/09-job-center-api.md) | 任务中心 API | B | BR-A5 |
| [10](issues/10-job-center-pages.md) | 任务中心页面 | B | BR-A5、§4.1 |
| [11](issues/11-scheduled-daily-generation.md) | 账务日生成 | B | BR-A5、ADR-0009 |
| [12](issues/12-reconciliation-core.md) | 业财对账（跳 B + 结构差异 + 页面） | A | BR-E5、ADR-0008 |
| [13](issues/13-reconciliation-hop-a-and-drill.md) | 业财对账补全（跳 A + 双向穿透 + 导出） | A | BR-E5、BR-F1 |
| [14](issues/14-period-close-check.md) | 关账检查 | A | BR-D5、ADR-0007 |
| [15](issues/15-wrapup.md) | 收口：ATS-5 + 勾稽回归 + 文档同步 + M5 材料 | 收口 | ATS-5、BR-F1、M5 |

## 依赖链

```text
先行：01、02（02 的前后端两半可并行）
泳道 A（reporting）：03(01,02) → 04 → 05 → 12 → 13 → 14
泳道 B：06(02) → 07(06)；08 独立；09 → 10(02) → 11
收口：15 阻塞于 04、07、08、11、14
```

连法取舍（已决）：12 阻塞于 05、11 阻塞于 10，均为「单人顺序 + 可演示」优先，而非技术上的硬依赖。

## 开工方式（已决）

- 逐张 `/implement`，每张之间清上下文；每张自带验收清单，阻塞边见各工单。
- 三条泳道写域不重叠：A = `reporting` + 报表前端；B = `posting`/`accounting`/`rule`/`job` + 对应前端；公共件（02）先行落地后再开泳道。
- 子智能体的模型从配置列表（`subagent-model-selection-settings`）中选择。
- 每张工单完成即 `/code-review`；整合者复核最终 diff 并跑门禁。

## 工单通用 DoD

- 测试：新增或变更行为有单元/集成/端到端测试；账务口径分支有针对性用例；接缝按规格「Testing Decisions」（S1 HTTP 边界、S2 `BatchHandler` SPI、S3 `posting` 写服务仅作夹具、S4 页面测试、S5 Playwright）。
- 契约：OpenAPI 先行，前端类型由 `gen:api` 生成，不手写字段类型；错误体统一 `code/message/details/traceId`。
- 文档：改口径的工单在 DoD 内同步概要设计对应章节；术语变化同步 `GLOSSARY.md`。
- 门禁：`cd server && mvn verify`、`cd web && pnpm lint && pnpm typecheck && pnpm test`；修改前先跑 lint；提交信息遵循 Conventional Commits（中文描述）。

## 本机运行基线（无 Docker）

- 集成测试直连本地 PostgreSQL：命令前内联 `DB_URL=jdbc:postgresql://localhost:5432/<专用库> DB_USERNAME=$USER EVENT_SOURCE_IT_LOCAL_PG=true`；Flyway 首次启动自动迁移空库。并行工单各用独立库（posting 夹具会整表清理属主表）；Testcontainers 门禁的用例在本机跳过。
- e2e（同一时间只能跑一份：后端固定 8080、Vite 固定 5173）：

```bash
dropdb --if-exists fmp_p5_e2e && createdb fmp_p5_e2e          # 干净库：夹具自足的验证前提
cd server && mvn -q -DskipTests package
JAVA_HOME=/opt/homebrew/opt/openjdk/libexec/openjdk.jdk/Contents/Home \
DB_URL=jdbc:postgresql://localhost:5432/fmp_p5_e2e DB_USERNAME=$USER \
nohup $JAVA_HOME/bin/java -jar target/*.jar > /tmp/p5-backend.log 2>&1 &   # 等 /actuator/health UP
cd web && pnpm e2e                                            # 跑完按 PID 停后端
```

- 导出 OpenAPI 契约：后端用独立端口启动（如 `SERVER_PORT=18015`，端口空闲即可），`API_SOURCE=http://localhost:18015/v3/api-docs scripts/refresh-openapi.sh && cd web && pnpm gen:api`。

## 财务复核清单

项目负责人已拍板、需财务复核的口径（不阻塞工单）：同期红冲对为提示项；对账差异四项为阻断异常（三项标注「出现即 S1」）；余额以「方向 + 绝对值」展示；接口失败行按接入月归期；计划任务自动使用最新冻结版本。

## 移交与备注

- N9 原始报文清理：顺延二期，文档已标注（概要设计 §1.3/§1.5/§7.8/§12.3/§13.4/§15.1、BRD、实施计划、audit README）。
- 凭证表解冻端点（被事件冻结快照引用时的约束语义未定）：按变更流程单独立项，不在 P5。
- `NO_POSTING`：无生产者、纯枚举预留，不做。
- CI 的 e2e job 无后端，ATS 旅程在 CI 只会 skip 退出 0；P5 的 ATS 证据以干净 compose 栈完整运行为准，CI 接入归 P6-01。
- M4 移交项归属：同期红冲对 → 12/13/14；查询契约收紧与凭证表下拉搜索 → 06/07；凭证表解冻 → 单独立项；`NO_POSTING` → 不做。
