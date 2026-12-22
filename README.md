# FMP4 · 会计中台

以配置化方式完成「业务数据 → 目标数据 → 会计凭证 → 汇总账表 → 查询与对账」闭环的会计中台。

AI 编码代理的协作约定（权威文档顺序、账务正确性红线、模块边界）见 [AGENTS.md](AGENTS.md)。

## 当前状态

P1 平台骨架与 P2 配置基础已交付：`iam`/`masterdata`/`ingestion`/`rule`/`job`/`audit` 六个模块已实现；`accounting`/`posting`/`reporting` 为占位，随 P4～P5 建设。构建工程与 [CI 流水线](.github/workflows/ci.yml) 就绪。

## 技术栈

| 层次 | 选型 |
| --- | --- |
| 前端 | React 19 · TypeScript · Vite · Ant Design 5 · TanStack Query · pnpm · ESLint/Prettier · Vitest · Playwright |
| 后端 | Java 21 · Spring Boot 3.x · Spring MVC（同步 JDBC，非 WebFlux）· MyBatis · Flyway · ArchUnit |
| 数据库 | PostgreSQL 16（JSONB · 部分唯一索引 · `SKIP LOCKED` · advisory lock） |
| 对象存储 | MinIO（S3 API，凭证附件私有桶） |
| 消息 | Kafka（KRaft 模式）：仅作上游接入的接收通道，账务主链路仍走同步 JDBC 强事务 |
| 缓存/会话 | Redis：会话存储（替代 Spring Session JDBC）+ 幂等键/请求防重缓存；不用于账表缓存与账务锁 |
| 交付 | Maven · Docker 多阶段构建 · Nginx · Docker Compose · GitHub Actions |

## 本地运行

前置：Java 21、Node.js ≥ 22、pnpm 12、Docker。基础设施（PostgreSQL 16 / MinIO / Kafka / Redis）用 Docker Compose 拉起，完整说明见 [deploy/docker/README.md](deploy/docker/README.md)：

```bash
cp deploy/docker/env.example deploy/docker/.env    # 首次：填写数据库与 MinIO 密码
docker compose -f deploy/docker/docker-compose.yml --env-file deploy/docker/.env up -d
```

macOS 可选：把前后端注册为登录常驻服务（launchd LaunchAgent，登录自启、崩溃自动拉起，不随终端/会话退出）——
后端 :8080（`com.fmp4.backend`）、前端 dev server :5174（`com.fmp4.web`，`/api` 代理到后端）：

```bash
scripts/dev-server.sh server install [server-dir]   # 默认 <当前仓库>/server；日志 ~/Library/Logs/fmp4-backend.log
scripts/dev-server.sh web install [web-dir]         # 默认 <当前仓库>/web；日志 ~/Library/Logs/fmp4-web.log
scripts/dev-server.sh server|web status | start | stop | restart | logs | uninstall
```

验证命令：`cd server && mvn verify`；`cd web && pnpm lint && pnpm typecheck && pnpm test`（其余脚本见 `web/package.json`）。

## 依赖安全审计

- 前端：`cd web && pnpm audit`（脚本内显式 `--registry=https://registry.npmjs.org`，npmmirror 不支持 audit 端点，本地与 CI 通用）；发现未修复漏洞即非零退出。
- 后端：`cd server && mvn -P owasp dependency-check:check -Danalyzer.nvd.enabled=false -Danalyzer.ossindex.enabled=true`（OSS Index 快速模式，阻断阈值 CVSS 9；需纯报告加 `-DfailBuildOnCVSS=11`）；NVD 全量模式去掉两个 `-Danalyzer.*` 参数（无 API key 时下载可能失败/超时）。冷启动一次性成本高：本机实测首次运行 42 分钟（含引擎下载与 ~700MB 本地漏洞库构建），漏洞库就绪后热运行实测 ~13 秒。
- CI：`dependency-scan` job 与主链并行不阻塞，仅含前端 audit（阻断门禁）。后端 OWASP 暂不入 CI：CI 每次 run 无缓存必然冷启动（实测 42 分钟），远超快速扫描定位，能力以 `server/pom.xml` 的 `owasp` profile 保留、本地显式执行。
- 处置状态（2026-11-21 首轮审计闭环）：前端 audit 清零（vitest 4.1.12 升级顺带移除 tinypool 依赖链，minimatch 经 `web/pnpm-workspace.yaml` overrides 钉到 `>=11.0.1`）。2026-12-22 追加：jsdom 26.1.0→27.4.0，其依赖链 parse5 7.3.0→8.1.1，移除 GHSA-wp8c-jm64-5g84（high）命中；升级后 jsdom/nwsapi 对 `#id` 选择器与 label `for` 关联按文档首个 id 判定，页面级同名字段重复 id 会让弹窗内此类查询失效（SubjectListPage 测试已改弹窗内唯一 placeholder 断言）。后端 CVSS≥9 命中经三层处置后阻断判定清零：①框架补丁升级 Boot 3.5.7→3.5.16、springdoc 2.8.13→2.8.17；②BOM 属性覆盖 tomcat→10.1.62、netty→4.1.141.Final（Boot BOM 滞后于 2026 年 CVE 修复线，清 tomcat ×6 + netty ×2）；③`server/owasp-suppressions.xml` 留痕豁免 9 条——framework ×6 与 security ×1（修复版 6.2.20/6.5.12 尚未发布到 Maven Central，其中 WebFlux/SpEL/嵌入式 LDAP 特性为项目红线未使用，暴露面零）、kotlin-stdlib 构建工具链组件误报 ×1、swagger-ui 内嵌 DOMPurify 上游依赖 ×1；修复版/上游发版后须移除对应豁免恢复阻断。

## 目录结构

```text
FMP4/
├── .github/workflows/     # CI 正式流水线（纯 run 实现：backend mvn verify / frontend lint+typecheck+test+build / e2e Playwright / docker 镜像验证 / dependency-scan 依赖漏洞扫描）
├── .agents/skills/        # 项目技能（npx skills 管理；锁文件 skills-lock.json）
├── docs/                  # 文档分类：requirements / design / plan / adr；索引见 docs/README.md
├── GLOSSARY.md            # 领域术语表（数据引擎、会计引擎、目标表等精确定义）
├── server/                # 后端：Java 21 + Spring Boot 模块化单体（单 Maven 工程，包级模块隔离）
│   └── src/
│       ├── main/java/com/fmp/accounting/   # 9 个业务模块 + shared 共享内核
│       ├── main/resources/db/migration/    # Flyway 迁移（V<version>__<desc>.sql）
│       ├── main/resources/mapper/          # MyBatis XML（按模块分目录）
│       └── test/java/com/fmp/accounting/   # 镜像 main 包；arch/ 为 ArchUnit 模块边界测试
├── web/                   # 前端：React SPA
│   ├── public/
│   ├── src/               # app / api / modules / components / styles / tests
│   └── e2e/               # Playwright 骨架（ATS-1～ATS-5 随 P4/P5 补齐）
├── deploy/                # nginx/ 反代与静态资源配置 · docker/ 构建上下文与 compose
├── config/pay-order/      # PAY_ORDER 演示配置包（占位，P0 后落配置）
├── scripts/               # 本地开发辅助脚本（OpenAPI 契约刷新、环境初始化等）
└── .gitignore · .editorconfig · AGENTS.md · README.md · skills-lock.json
```

## 后端模块速查

调用方向：配置与主数据被数据引擎和会计引擎引用；会计执行调用凭证投影；报表只读事实和投影；任务模块编排应用服务并提供通用批处理执行层。边界由 `server/src/test/.../arch/` 的 ArchUnit 测试固化。

下表为**当前已建表**归属（截至 P2）；P3～P5 规划表（`interface_*`、`data_rule*`、`ingest_request`、`tgt_*`、`event_source`、`accounting_*`、`voucher`/`entry_line`/投影三表、`close_check_*`、`accounting_batch`、`accounting_attempt` 等）随对应阶段迁移创建，目标清单见[概要设计 §7.3](docs/design/会计中台系统概要设计.md)与各模块 README。`batch_job`/`batch_item` 是 `job` 的通用执行层（批次状态与统计的唯一来源）；`accounting_batch`（P4）是 `accounting` 的业务扩展表，以 `batch_id` 与 `batch_job` 1:1，只存业务定义。

| 模块 | 职责 | 已建表 |
| --- | --- | --- |
| `shared` | 横切契约：统一错误体、分页约定、全局配置、traceId/幂等支撑 | — |
| `iam` | 登录、会话、基础权限、上游客户端认证 | `app_user` · `app_role` · `app_user_role` |
| `masterdata` | 科目、值集、凭证表及引用约束 | `subject` · `value_set` · `value_set_item` · `voucher_template` · `voucher_template_field` |
| `ingestion` | 接口定义、原始报文、防重、验证、目标层同步 | `ingestion_source_record` · `target_record` |
| `rule` | 条件、映射、事件、分类、分录规则及发布快照 | `filter_group` · `filter_condition` · `filter_field_meta` · `mapping_def` · `mapping_item` · `rule_release` |
| `accounting` | 事件选数、规则匹配、借贷校验、执行批业务处理（批次调度与状态机由 job 承载） | —（P4） |
| `posting` | 凭证、手工复核、红冲、回滚、汇总投影、编号 | —（P4） |
| `reporting` | 凭证、账表、对账、关账检查、导出（只读） | —（P5） |
| `job` | 计划、通用批处理执行层（认领、租约、并发限制、重试、统计）、运行日志 | `scheduled_job` · `job_run` · `job_permit` · `batch_job` · `batch_item` |
| `audit` | 操作日志、附件、原始数据清理留痕 | `audit_log` · `attachment` |

## 前端模块速查

| 模块 | 二级页面 |
| --- | --- |
| `masterdata` | 科目管理 · 值集字典 · 凭证表定义 |
| `ingestion` | 接口定义 · 数据规则 · 条件组 · 数据映射 · 导入数据查看 |
| `rules` | 事件来源 · 会计事件 · 会计分类与规则 · 映射维护 |
| `accounting` | 事件账务 · 手工凭证 · 关账检查 |
| `reports` | 凭证分录 · 科目明细账 · 科目余额表 · 业财对账 |
| `jobs` | 计划任务与运行日志 |

## 文档索引

| 文档 | 定位 |
| --- | --- |
| [docs/requirements/财务中台BRD.md](docs/requirements/财务中台BRD.md) | 需求基线；第十章分期表为范围口径 |
| [docs/requirements/会计中台PRD.md](docs/requirements/会计中台PRD.md) | 页面、字段、交互与领域细节补充 |
| [docs/requirements/会计中台产品设计书.md](docs/requirements/会计中台产品设计书.md) | 产品设计基线：双引擎定位、目标表分界、规则模型，供研发/架构参考 |
| [docs/design/会计中台系统概要设计.md](docs/design/会计中台系统概要设计.md) | 产品与技术基线：模块边界、数据模型、API、测试与验收 |
| [docs/plan/会计中台系统实施计划.md](docs/plan/会计中台系统实施计划.md) | 18 周实施计划、质量门禁与需求追踪矩阵 |
| [docs/plan/p2-config-base/](docs/plan/p2-config-base/) | P2 配置基础：18 张票清单与 M2 验收报告 |
| [GLOSSARY.md](GLOSSARY.md) | 领域术语表 |
| [docs/adr/](docs/adr/) | 决策记录：目标表强类型、Kafka 上游接入、批处理执行层分层 |

## 全局约定（摘要）

- 金额一律 `BigDecimal` / `NUMERIC`，JSON 中以十进制字符串传输；禁止浮点参与账务计算。
- 有效期统一 `[effective_from, effective_to)`；条件中的 `BETWEEN` 单独定义为包含两端。
- 提交遵循 Conventional Commits；主分支保持可构建、可发布。
- 完整约定见 [AGENTS.md](AGENTS.md) 与[概要设计](docs/design/会计中台系统概要设计.md)。
