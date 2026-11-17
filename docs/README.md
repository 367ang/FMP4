# docs — 文档目录

按文档类别分目录；新增文档先判断类别，不确定归属时放本目录顶层并在本索引登记。

| 目录 | 类别 | 内容 |
| --- | --- | --- |
| [requirements/](requirements/) | 需求 | [财务中台BRD.md](requirements/财务中台BRD.md)（范围口径）· [会计中台PRD.md](requirements/会计中台PRD.md)（页面/字段/交互细节）· [会计中台产品设计书.md](requirements/会计中台产品设计书.md)（产品设计基线，供研发/架构参考）；`assets/accounting-prd/` 原型图随 PRD 存放 |
| [design/](design/) | 设计 | [会计中台系统概要设计.md](design/会计中台系统概要设计.md)：双引擎定位、模块边界、数据模型、API、测试与验收；[会计中台前端设计规范.md](design/会计中台前端设计规范.md)：视觉语言与主题规范（Geist 亮 / Linear 暗双主题，概要设计 §4 细则延伸）；[会计中台前端规范改造方案.md](design/会计中台前端规范改造方案.md)：存量代码对规范的差距分析与改造设计（已实施）；[prototype/](design/prototype/)：产品原型资产；[style-explorations/](design/style-explorations/)：前端风格样板与视觉基准 [reference.html](design/style-explorations/reference.html) |
| [plan/](plan/) | 计划 | [会计中台系统实施计划.md](plan/会计中台系统实施计划.md)：18 周计划、DoR/DoD、质量门禁、追踪矩阵 · [前端规范改造实施计划.md](plan/前端规范改造实施计划.md)：存量代码规范对齐的分步执行与验收记录（已完成）· [P1平台骨架拆分清单.md](plan/P1平台骨架拆分清单.md)：P1 骨架 TODO 清单 · [p2-config-base/](plan/p2-config-base/)：P2 配置基础票清单与 M2 验收报告 |
| [test/](test/) | 测试 | [人工页面测试准备方案.md](test/人工页面测试准备方案.md)：人工页面测试/UAT 的准备流程、任务与检查清单 |
| [adr/](adr/) | 决策记录 | [0001-target-table-strong-typed.md](adr/0001-target-table-strong-typed.md)：目标表强类型模型；[0002-kafka-upstream-ingestion.md](adr/0002-kafka-upstream-ingestion.md)：Kafka 上游接入；[0003-batch-execution-layering.md](adr/0003-batch-execution-layering.md)：批处理执行层与业务扩展层分离；[0004-frontend-visual-language.md](adr/0004-frontend-visual-language.md)：前端视觉语言 Geist 亮 / Linear 暗双主题 |

文档优先级与使用规则见仓库根 [AGENTS.md](../AGENTS.md)。领域术语见仓库根 [GLOSSARY.md](../GLOSSARY.md)。
