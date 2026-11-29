# ADR-0008：业财对账沿配置映射链逐跳比对，不新增对账口径配置

- 状态：已接受
- 日期：2026-11-29
- 关联文档：`docs/design/会计中台系统概要设计.md` §9.2/§10.3（待同步修订）、`docs/plan/会计中台系统实施计划.md` P5-03、ADR-0001 目标表强类型

## 背景

概要设计 §9.2 要求「业务金额分别与原始正向凭证的借方合计、贷方合计比较」，但没有定义「业务金额」来自哪个字段。曾提议在会计事件上新增 `reconcile_amount_field` 配置列。事实是映射链已经完整存在于配置中：

- 数据规则字段 `data_rule_field`：`target_field ← source_field_code / constant_value / mapping_def`，`symbol ∈ {+1, -1}` 为算术乘数，每个目标字段只有一行（唯一索引）；
- 会计规则字段 `accounting_rule_field`：`voucher_field_code ← source_field / constant_value / mapping_def`，`symbol`、`concat_order`，随事件冻结进 `rule_release.content_json`；
- 金额字段的判定生成器已在用：凭证表模板中 `summary_method='SUM'` 且数值类型的字段里 `display_order` 最小者即 `entry_line.amount` 的来源。

## 决策

- 锚点 = 目标记录。对账列**由配置推出**：模板 SUM 数值字段 → 快照里它的规则行 → `sourceField`（= 事件来源视图列 = 目标表列）→ 数据规则里该列的来源接口字段。不新增任何配置。
- 跳 A 接口行 → 目标列：`期望 = line_values[sourceFieldCode] × symbol`（或常量），规则版本取该记录最近一次 `target_record_history.rule_release_id`。
- 跳 B 目标列 → 分录：正向凭证每条分录 `期望 = |row[sourceField] × symbol|`，规则取 `voucher.rule_release_id` 的冻结快照，不回查当前配置。
- 求值面刻意收窄：只做 单字段 / 常量 × 符号；`MAPPING` 与多段拼接标「无法沿配置比对」（提示项），不猜。
- 冲销凭证不重算，只核「= 原凭证复制取反 + 互链」（ADR-0005）；币种 = 分录币种对目标行 `currency` 列；借方合计、贷方合计与净额为展示指标，不是比对依据。

## 理由

1. **零新增配置**：一条业务记录有一个还是多个金额字段都适用，不依赖任何人指定「哪个是业务金额」。
2. **沿冻结版本比对**：满足红线 4「运行时不得回查当前配置」。
3. **与 BR-F1 同构**：对账就是五层血缘上的值一致性检查，接口行 → 目标表 → 账务明细层各跳一段。
4. **配套守卫**：数值凭证字段只能配一行取值（冻结校验，避免多段字符串拼接产生 `100200` 类错误金额）；规则预览的 `symbol` 语义对齐运行期。

## 后果

- 正面：对账差异可精确定位到具体哪一跳、哪个字段；新业务接入无需额外对账配置。
- 负面：`reporting` 不得依赖 `rule`/`accounting`，需自带最小快照读取器；跳 A 依赖 `target_record_history` 存在，无历史行的记录只能标「无法比对」。
