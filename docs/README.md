# docs — 文档目录

按文档类别分目录；新增文档先判断类别，不确定归属时放本目录顶层并在本索引登记。

| 目录 | 类别 | 内容 |
| --- | --- | --- |
| [requirements/](requirements/) | 需求 | [财务中台BRD.md](requirements/财务中台BRD.md)（范围口径）· [会计中台PRD.md](requirements/会计中台PRD.md)（页面/字段/交互细节）· [会计中台产品设计书.md](requirements/会计中台产品设计书.md)（产品设计基线，供研发/架构参考）；`assets/accounting-prd/` 原型图随 PRD 存放 |
| [design/](design/) | 设计 | [会计中台系统概要设计.md](design/会计中台系统概要设计.md)：双引擎定位、模块边界、数据模型、API、测试与验收；[逆向账务设计方案.md](design/逆向账务设计方案.md)：P4 逆向账务 v2 收敛稿（决策溯源，规范口径以概要设计为准）；[会计中台前端设计规范.md](design/会计中台前端设计规范.md)：视觉语言与主题规范（Geist 亮 / Linear 暗双主题、组件皮肤与 PageShell/Panel 页面骨架，概要设计 §4 细则延伸）；[会计中台前端规范改造方案.md](design/会计中台前端规范改造方案.md)：存量代码对规范的差距分析与改造设计（已实施）；[会计中台前端B端模式规范化方案.md](design/会计中台前端B端模式规范化方案.md)：第五轮 B 端页面模式方案（外部规范 22 条裁决、规范 §8.3～§8.9、排序契约与重置口径、试点先行批次）；[prototype/](design/prototype/)：产品原型资产；[style-explorations/](design/style-explorations/)：前端风格样板与视觉基准 [reference.html](design/style-explorations/reference.html) |
| [plan/](plan/) | 计划 | [会计中台系统实施计划.md](plan/会计中台系统实施计划.md)：18 周计划、DoR/DoD、质量门禁、追踪矩阵 · [前端规范改造实施计划.md](plan/前端规范改造实施计划.md)：存量代码规范对齐与 B 端模式精细化的分步执行与验收记录（第五轮已实施，B5 全站验收中）· [P1平台骨架拆分清单.md](plan/P1平台骨架拆分清单.md)：P1 骨架 TODO 清单 · [p2-config-base/](plan/p2-config-base/)：P2 配置基础票清单与 M2 验收报告 · [p3-data-engine/](plan/p3-data-engine/)：P3 数据引擎票清单与 M3 验收报告 · [p4-accounting-loop/](plan/p4-accounting-loop/)：P4 会计闭环任务包清单（13 包，M4 已验收） · [p5-reports-checks/](plan/p5-reports-checks/)：P5 报表与检查任务包清单（15 包，规格 #18） |
| [test/](test/) | 测试 | [人工页面测试准备方案.md](test/人工页面测试准备方案.md)：人工页面测试/UAT 的准备流程、任务与检查清单 |
| 顶层报告 | 报告 | [项目盘点报告-2026-12-02.md](项目盘点报告-2026-12-02.md)：代码/数据库/接口/文档/测试/工程化/部署全量盘点（P1～P5 已交付、P6 未启动），含风险分级与 P6 行动清单 |
| [adr/](adr/) | 决策记录 | [0001-target-table-strong-typed.md](adr/0001-target-table-strong-typed.md)：目标表强类型模型；[0002-kafka-upstream-ingestion.md](adr/0002-kafka-upstream-ingestion.md)：Kafka 上游接入；[0003-batch-execution-layering.md](adr/0003-batch-execution-layering.md)：批处理执行层与业务扩展层分离；[0004-frontend-visual-language.md](adr/0004-frontend-visual-language.md)：前端视觉语言 Geist 亮 / Linear 暗双主题；[0005-unified-reversal-voucher.md](adr/0005-unified-reversal-voucher.md)：人工红冲与数据驱动冲销统一为同一种冲销凭证；[0006-dual-table-dual-event-reversal.md](adr/0006-dual-table-dual-event-reversal.md)：逆向账务双表双事件（取消数据独立目标表）；[0007-close-check-as-batch-items.md](adr/0007-close-check-as-batch-items.md)：关账检查以批次项承载六类检查、快照不可变；[0008-reconciliation-along-configured-mapping-chain.md](adr/0008-reconciliation-along-configured-mapping-chain.md)：业财对账沿配置映射链逐跳比对；[0009-scheduled-job-pins-release-at-batch-creation.md](adr/0009-scheduled-job-pins-release-at-batch-creation.md)：计划任务在批次创建时刻固定规则版本；[0010-list-query-sort-whitelist.md](adr/0010-list-query-sort-whitelist.md)：列表查询排序契约逐端点白名单枚举 |

文档优先级与使用规则见仓库根 [AGENTS.md](../AGENTS.md)。领域术语见仓库根 [GLOSSARY.md](../GLOSSARY.md)。
