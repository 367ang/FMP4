# 08: 规则守卫

**What to build:** 让 ADR-0008 的求值前提成立：冻结会计事件时，数值型凭证字段若配了多行取值被拒绝（避免字符串拼接产生 `100200` 类错误金额）；规则预览的取反语义与失败半径与运行期一致（逐段、仅数值；任一段失败整份草稿为空）。

**Blocked by:** None (can start immediately)

**Status:** done（2026-11-29，合并 `ffe9d05`）

- [x] 冻结校验：`NUMBER`/`DECIMAL` 凭证字段配置多于一行取值（>1；非必输数值字段 0 行合法）→ 拒绝冻结，沿用既有冻结校验约定返回 422（`RULE_ACCOUNTING_EVENT_VALIDATE_FAILED`，details 内含守卫错误码 `RULE_ACCOUNTING_RULE_FIELD_NUMERIC_MULTI_LINE` 与分类/规则/字段/行数）
- [x] 预览：`symbol=-1` 逐段取反、仅对数值段生效；任一段取值/取反失败 → 整份草稿为空并记录错误，与运行期 `ValueOutcome(null)` 同口径
- [x] IT（S1）：多行数值字段冻结 422（删多余行后可冻结）；单行 ±1 的预览结果 = 运行期结果；文本多段拼接预览不变；失败路径 parity（预览草稿空且错误同文、运行期 `GENERATED_ERROR` 零凭证零投影）
- [x] 概要设计 §5.3 冻结前完整性校验补该条

**交付记录**：`AccountingClassService.validateForFreeze` 新增数值凭证字段单行守卫；`buildVoucherDraft` 改为镜像运行期 `ForwardProcessor.computeFields`（逐段取反、失败半径整规则）；parity 集成测试 `RulePreviewParityIT` 同时驱动预览与执行批运行期。顺带修复既有缺陷：`AccountingRuleFieldMapper.deleteById` 缺 `accountingRuleId` 参数（XML 引用该参数，删取值行此前必抛绑定异常）。已知分歧（未处理，另立小工单）：来源列空白字符串预览视为取值成功、运行期失败；预览与运行期的空值文案不同。leader 门禁见合并记录。
