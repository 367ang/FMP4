package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.infra.TgtPayOrderMapper;
import com.fmp.accounting.rule.service.MappingExecutor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 目标字段求值与按旗标更新组件（P3-W4-08 从 {@link TargetSyncLineExecutor} 提取，同步与
 * 显式更正共用同一实现，不复制逻辑——issue #12）：
 * <ul>
 *   <li>{@link #evaluateFields}：按快照字段传递行逐字段「取值（SOURCE_FIELD/CONSTANT/MAPPING）
 *       → 类型转换 → 金额符号 → 必输校验」，产出强类型目标值；</li>
 *   <li>{@link #applyUpdateFields}：按 {@code update_flag=true} 的字段条件更新
 *       {@code tgt_pay_order}（同步批与更正链共用字段范围语义）。</li>
 * </ul>
 *
 * <p>类型兜底：CHAR→DECIMAL 运行期解析失败 / CHAR→DATE 解析失败 / DECIMAL 小数位超出
 * NUMERIC(28,2)（PG 会静默舍入，前置拒绝防错账） / CHAR 超出目标列长度 → 抛
 * {@link SyncFieldException}（错误定位字段）；浮点（Float/Double）一律拒绝（账务红线第 1 条）。
 */
@Service
public class TargetFieldEvaluator {

    /** 取值方式三值（V18 chk_data_rule_field_source_type） */
    private static final String SOURCE_TYPE_SOURCE_FIELD = "SOURCE_FIELD";
    private static final String SOURCE_TYPE_CONSTANT = "CONSTANT";
    private static final String SOURCE_TYPE_MAPPING = "MAPPING";

    /** 金额符号（V18 chk_data_rule_field_symbol）：DECIMAL 目标 '-1' 取相反数 */
    private static final String SYMBOL_NEGATIVE = "-1";

    /**
     * 目标必输字段（与 DataRuleReleaseService 发布校验同源）：target_record/tgt_pay_order
     * NOT NULL 业务字段，执行期缺值即规则失败（NOT NULL 约束异常前置兜底）。
     */
    private static final Set<String> REQUIRED_TARGET_FIELDS = Set.of("biz_no", "accounting_date", "trans_date", "amount");

    /**
     * v_tgt_pay_order 业务可写面（目标字段 → 类型）：数据规则字段传递行仅允许写业务字段；
     * 控制字段（accounting_status、target_type、source_line_id、source_version、batch_id、
     * reversal_status 等）由执行层写死或归 P4 红冲域，不在可写面（命中即规则失败，防规则覆写控制语义）。
     */
    private static final Map<String, String> WRITABLE_FIELD_TYPES = Map.of(
            "biz_no", "CHAR",
            "accounting_date", "DATE",
            "trans_date", "DATE",
            "amount", "DECIMAL",
            "direction", "CHAR",
            "currency", "CHAR");

    /** CHAR 目标列长度（V14/V18 实际列定义；DATE/DECIMAL 无长度语义不在此表），超长前置拒绝防截断 */
    private static final Map<String, Integer> WRITABLE_FIELD_LENGTHS = Map.of(
            "biz_no", 128,
            "direction", 16,
            "currency", 16);

    /** 金额目标列精度（tgt_pay_order.amount NUMERIC(28,2)）：超出即拒绝（PG 会静默舍入，防错账） */
    private static final int AMOUNT_SCALE_MAX = 2;

    private final TgtPayOrderMapper tgtPayOrderMapper;

    public TargetFieldEvaluator(TgtPayOrderMapper tgtPayOrderMapper) {
        this.tgtPayOrderMapper = tgtPayOrderMapper;
    }

    /** 目标值强类型载体（v_tgt_pay_order 可写面列固定，极简强类型优于动态 Map） */
    record TargetValues(String bizNo, LocalDate accountingDate, LocalDate transDate,
                        BigDecimal amount, String direction, String currency) {
    }

    /** 字段求值失败异常（规则级失败：错误定位目标字段与规则码，调用方转结构化明细） */
    static final class SyncFieldException extends RuntimeException {
        private final String targetField;
        private final String rule;

        SyncFieldException(String targetField, String rule, String message) {
            super(message);
            this.targetField = targetField;
            this.rule = rule;
        }

        String targetField() {
            return targetField;
        }

        String rule() {
            return rule;
        }
    }

    /**
     * 字段求值：按快照字段传递行逐字段「取值 → 类型转换 → 符号 → 必输校验」。
     * 任一字段失败抛 {@link SyncFieldException}（错误定位目标字段，整规则失败不写目标）。
     */
    TargetValues evaluateFields(DataRuleSnapshot rule, Map<String, Object> row) {
        String bizNo = null;
        LocalDate accountingDate = null;
        LocalDate transDate = null;
        BigDecimal amount = null;
        String direction = null;
        String currency = null;
        for (DataRuleSnapshot.FieldRule field : rule.fields()) {
            String target = field.targetField();
            String targetType = WRITABLE_FIELD_TYPES.get(target);
            if (targetType == null) {
                throw new SyncFieldException(target, "SYNC_TARGET_FIELD_FORBIDDEN",
                        "目标字段不可经数据规则传递（v_tgt_pay_order 业务可写面之外，控制字段归执行层/P4 红冲域）：" + target);
            }
            Object raw = switch (field.sourceType()) {
                case SOURCE_TYPE_SOURCE_FIELD -> field.sourceFieldCode() == null
                        ? null : row.get(field.sourceFieldCode());
                case SOURCE_TYPE_CONSTANT -> field.constantValue();
                case SOURCE_TYPE_MAPPING -> mappingValue(rule, field, row);
                default -> throw new SyncFieldException(target, "SYNC_SOURCE_TYPE_INVALID",
                        "取值方式须为 SOURCE_FIELD/CONSTANT/MAPPING：" + field.sourceType());
            };
            Object value = convert(target, targetType, raw);
            // 金额符号：DECIMAL 目标 '-1' 取相反数（红冲场景，账务红线第 6 条）
            if ("DECIMAL".equals(targetType) && value != null && SYMBOL_NEGATIVE.equals(field.symbol())) {
                value = ((BigDecimal) value).negate();
            }
            if (value == null && REQUIRED_TARGET_FIELDS.contains(target)) {
                throw new SyncFieldException(target, "SYNC_TARGET_REQUIRED_MISSING",
                        "目标必输字段缺少取值（来源字段缺失/映射未产出）：" + target);
            }
            switch (target) {
                case "biz_no" -> bizNo = (String) value;
                case "accounting_date" -> accountingDate = (LocalDate) value;
                case "trans_date" -> transDate = (LocalDate) value;
                case "amount" -> amount = (BigDecimal) value;
                case "direction" -> direction = (String) value;
                case "currency" -> currency = (String) value;
                default -> throw new SyncFieldException(target, "SYNC_TARGET_FIELD_FORBIDDEN",
                        "目标字段不可经数据规则传递：" + target);
            }
        }
        return new TargetValues(bizNo, accountingDate, transDate, amount, direction, currency);
    }

    /** 按 update_flag=true 且业务可写面内的目标字段列表（更正响应透出更新字段范围） */
    List<String> updateFieldCodes(DataRuleSnapshot rule) {
        return rule.fields().stream()
                .filter(DataRuleSnapshot.FieldRule::updateFlag)
                .filter(field -> WRITABLE_FIELD_TYPES.containsKey(field.targetField()))
                .map(DataRuleSnapshot.FieldRule::targetField)
                .toList();
    }

    /** 按 update_flag=true 的字段条件更新 tgt_pay_order（无参与更新的字段则不触碰扩展表） */
    void applyUpdateFields(DataRuleSnapshot rule, Long targetId, TargetValues values) {
        List<DataRuleSnapshot.FieldRule> updateFields = rule.fields().stream()
                .filter(DataRuleSnapshot.FieldRule::updateFlag)
                .filter(field -> WRITABLE_FIELD_TYPES.containsKey(field.targetField()))
                .toList();
        if (updateFields.isEmpty()) {
            return;
        }
        boolean updateTransDate = false;
        boolean updateAmount = false;
        boolean updateDirection = false;
        boolean updateCurrency = false;
        for (DataRuleSnapshot.FieldRule field : updateFields) {
            switch (field.targetField()) {
                case "trans_date" -> updateTransDate = true;
                case "amount" -> updateAmount = true;
                case "direction" -> updateDirection = true;
                case "currency" -> updateCurrency = true;
                default -> {
                    // biz_no/accounting_date 属 target_record 控制面，不随规则更新（P4 域语义）
                }
            }
        }
        tgtPayOrderMapper.updateFieldsByTargetId(targetId, values.transDate(), values.amount(),
                values.direction(), values.currency(),
                updateTransDate, updateAmount, updateDirection, updateCurrency);
    }

    /**
     * MAPPING 取值：经 rule 模块映射执行纯函数（单源实现，不在此另写解释器）。
     * 映射执行错误（未命中/缺失来源）视为该规则执行失败，错误定位目标字段（lead 裁决口径）。
     */
    private static String mappingValue(DataRuleSnapshot rule, DataRuleSnapshot.FieldRule field,
                                       Map<String, Object> row) {
        if (field.mappingItems().isEmpty()) {
            throw new SyncFieldException(field.targetField(), "SYNC_MAPPING_DEF_MISSING",
                    "MAPPING 取值行缺少映射定义快照（发布依赖缺失）：" + field.targetField());
        }
        MappingExecutor.MappingResult result = MappingExecutor.execute(
                field.mappingItems(), row, rule.valueSetItemLabels());
        if (result.hasErrors()) {
            MappingExecutor.MappingError first = result.errors().get(0);
            throw new SyncFieldException(field.targetField(), first.rule(),
                    "映射执行失败（映射定义 " + field.mappingDefCode() + "）：" + first.message());
        }
        return result.values().get(field.targetField());
    }

    // ===== 类型转换（目标列语义，禁浮点） =====

    /**
     * 原始值按目标字段类型转换（行值/常数/映射输出 → CHAR/DECIMAL/DATE）。
     * 解析失败、精度/长度超限、浮点输入均抛 {@link SyncFieldException}（错误定位字段）。
     */
    private static Object convert(String targetField, String targetType, Object raw) {
        if (raw == null) {
            return null;
        }
        return switch (targetType) {
            case "CHAR" -> charOf(targetField, raw);
            case "DECIMAL" -> decimalOf(targetField, raw);
            case "DATE" -> dateOf(targetField, raw);
            default -> throw new SyncFieldException(targetField, "SYNC_FIELD_TYPE_UNKNOWN",
                    "目标字段类型未定义：" + targetType + "（字段：" + targetField + "）");
        };
    }

    /** CHAR 目标：文本化（数值/布尔取字符串形式），按目标列长度前置校验（防 SQL 截断异常毒化事务） */
    private static String charOf(String targetField, Object raw) {
        String text = raw instanceof String s ? s : String.valueOf(raw);
        Integer max = WRITABLE_FIELD_LENGTHS.get(targetField);
        if (max != null && text.length() > max) {
            throw new SyncFieldException(targetField, "SYNC_FIELD_LENGTH_EXCEEDED",
                    "字符值超出目标列长度（上限 " + max + "）：" + targetField);
        }
        return text;
    }

    /**
     * DECIMAL 目标：BigDecimal 统一（整型/十进制字符串），解析失败 → 规则失败；
     * 小数位超出 NUMERIC(28,2) 拒绝（PG 会静默舍入，防错账，账务红线第 1 条）；
     * Float/Double 一律拒绝（禁浮点参与账务计算）。
     */
    private static BigDecimal decimalOf(String targetField, Object raw) {
        BigDecimal value;
        if (raw instanceof BigDecimal bd) {
            value = bd;
        } else if (raw instanceof BigInteger bi) {
            value = new BigDecimal(bi);
        } else if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
            value = BigDecimal.valueOf(((Number) raw).longValue());
        } else if (raw instanceof Float || raw instanceof Double) {
            throw new SyncFieldException(targetField, "SYNC_FIELD_FLOAT_FORBIDDEN",
                    "禁止浮点参与账务计算（金额/数值须为十进制字符串）：" + targetField);
        } else if (raw instanceof String s) {
            try {
                value = new BigDecimal(s.trim());
            } catch (NumberFormatException e) {
                throw new SyncFieldException(targetField, "SYNC_FIELD_TYPE_PARSE_FAILED",
                        "金额须为可解析的十进制字符串：" + targetField + " = " + raw);
            }
        } else {
            throw new SyncFieldException(targetField, "SYNC_FIELD_TYPE_PARSE_FAILED",
                    "数值字段值类型不受支持：" + raw.getClass().getName() + "（字段：" + targetField + "）");
        }
        if (value.scale() > AMOUNT_SCALE_MAX) {
            throw new SyncFieldException(targetField, "SYNC_FIELD_PRECISION_EXCEEDED",
                    "金额小数位超出目标精度 NUMERIC(28," + AMOUNT_SCALE_MAX + ")：" + targetField
                            + " = " + value.toPlainString());
        }
        return value;
    }

    /** DATE 目标：yyyy-MM-dd 字符串解析失败 → 规则失败（错误定位字段） */
    private static LocalDate dateOf(String targetField, Object raw) {
        if (raw instanceof LocalDate date) {
            return date;
        }
        if (raw instanceof String s) {
            try {
                return LocalDate.parse(s.trim());
            } catch (DateTimeParseException e) {
                throw new SyncFieldException(targetField, "SYNC_FIELD_TYPE_PARSE_FAILED",
                        "日期须为 yyyy-MM-dd：" + targetField + " = " + raw);
            }
        }
        throw new SyncFieldException(targetField, "SYNC_FIELD_TYPE_PARSE_FAILED",
                "日期字段值类型不受支持：" + raw.getClass().getName() + "（字段：" + targetField + "）");
    }
}
