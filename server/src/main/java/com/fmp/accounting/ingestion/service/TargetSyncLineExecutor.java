package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.domain.TgtPayOrder;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import com.fmp.accounting.ingestion.infra.TgtPayOrderMapper;
import com.fmp.accounting.rule.domain.FilterEvaluationException;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.service.MappingExecutor;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 目标同步行级执行器（P3-07 / issue #11）：对一行 VALIDATED 接口行 × 每条数据规则快照
 * 执行「筛选门控 → 字段传递 → 符号 → 类型兜底 → 写目标」执行链。
 *
 * <p><b>事务边界（行级）</b>：{@code REQUIRES_NEW} 独立事务覆盖「该行全部规则写目标 +
 * 行状态迁移」——{@code target_record} 与 {@code tgt_pay_order} 同一本地事务写入（验收项 4）；
 * 单行失败只记录该错误，不回滚其他行、不阻塞后续批次（行间事务隔离）。
 * 行内全部 SQL 使用「不抛错」语句（{@code ON CONFLICT DO NOTHING} / 条件 UPDATE），
 * 常规失败（类型解析、必输缺失、精度/长度超限、目标状态冲突）在内存前置校验兜底，
 * 保证行内多规则顺序执行不被约束异常毒化事务。
 *
 * <p><b>行状态机</b>（interface_line.status，VARCHAR 无 CHECK）：
 * <ul>
 *   <li>VALIDATED → SYNCED：该行完成全部规则处理且至少一次成功写入/更新
 *       （规则级 DUPLICATE/筛选跳过不阻断）；</li>
 *   <li>VALIDATED → SYNC_FAILED：执行失败（错误承载于 error_message 首错 +
 *       error_details 完整明细）；已成功的规则写入保留提交（重跑幂等归后续票）；</li>
 *   <li>保持 VALIDATED：全部规则筛选未命中或全部 DUPLICATE（该行无规则写入）。</li>
 * </ul>
 * 状态迁移使用带前置状态（VALIDATED）的条件更新（账务红线第 5 条 CAS 风格）。
 *
 * <p><b>插入/更新语义</b>（与票据 08 显式更正的边界）：
 * <ul>
 *   <li>目标同键已存在且 {@code update_existing=false} → 规则级 DUPLICATE（不覆盖，
 *       明细说明「目标已存在」）；</li>
 *   <li>目标同键已存在且 {@code update_existing=true} 且目标 {@code accounting_status='NEW'}
 *       → 按 {@code update_flag=true} 的字段条件更新 {@code tgt_pay_order} +
 *       {@code target_record.updated_at}（CAS 前置 {@code accounting_status='NEW'}；
 *       不递增 source_version——版本递增/显式更正归票据 08）；</li>
 *   <li>目标非 NEW（GENERATED/REV_GENERATED/GENERATED_ERROR）→ 规则级失败
 *       （目标状态不可覆盖）。</li>
 * </ul>
 *
 * <p>类型兜底：CHAR→DECIMAL 运行期解析失败 / CHAR→DATE 解析失败 / DECIMAL 小数位超出
 * NUMERIC(28,2) / CHAR 超出目标列长度 → 该规则执行失败（错误定位字段，行 SYNC_FAILED）；
 * 浮点（Float/Double）一律拒绝（账务红线第 1 条）。
 */
@Service
public class TargetSyncLineExecutor {

    private static final Logger log = LoggerFactory.getLogger(TargetSyncLineExecutor.class);

    private static final String STATUS_VALIDATED = "VALIDATED";
    private static final String STATUS_SYNCED = "SYNCED";
    private static final String STATUS_SYNC_FAILED = "SYNC_FAILED";

    /** 目标记录入账状态（V14）：仅 NEW 允许按规则更新 */
    private static final String ACCOUNTING_STATUS_NEW = "NEW";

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

    /** interface_line.error_message 列宽（VARCHAR(1024)） */
    private static final int ERROR_MESSAGE_MAX = 1024;

    private final TargetRecordMapper targetRecordMapper;
    private final TgtPayOrderMapper tgtPayOrderMapper;
    private final InterfaceLineMapper lineMapper;
    private final ObjectMapper objectMapper;

    public TargetSyncLineExecutor(TargetRecordMapper targetRecordMapper,
                                  TgtPayOrderMapper tgtPayOrderMapper,
                                  InterfaceLineMapper lineMapper,
                                  ObjectMapper objectMapper) {
        this.targetRecordMapper = targetRecordMapper;
        this.tgtPayOrderMapper = tgtPayOrderMapper;
        this.lineMapper = lineMapper;
        this.objectMapper = objectMapper;
    }

    /** 规则级写入结果：WRITTEN 首次插入 / UPDATED 按 NEW 更新 / DUPLICATE 目标已存在不覆盖 */
    enum WriteOutcome {WRITTEN, UPDATED, DUPLICATE, FAILED}

    /**
     * 行级执行结果：status 为行状态迁移结果（SYNCED/SYNC_FAILED/VALIDATED 保持）；
     * duplicateRules 为规则级 DUPLICATE 计数（请求摘要用）；firstError 为首条错误说明。
     */
    public record LineSyncResult(String status, String firstError, int duplicateRules) {
    }

    /**
     * 执行一行：逐规则「筛选门控 → 字段求值 → 写目标」，行状态与目标写入同事务提交。
     *
     * @param line              接口行（VALIDATED）
     * @param row               行/头字段合并值（fieldName → 值，Jackson 反序列化 line_values + header_values）
     * @param rules             数据规则执行快照（批内固定）
     * @param filterFieldMetas  筛选求值字段白名单（接口发布版本字段）
     * @param payloadHash       来源请求 payload_hash（target_record.source_payload_hash 追溯）
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public LineSyncResult processLine(InterfaceLine line, Map<String, Object> row,
                                      List<DataRuleSnapshot> rules,
                                      List<FilterFieldMeta> filterFieldMetas,
                                      String payloadHash) {
        List<Map<String, Object>> details = new ArrayList<>();
        boolean anySuccess = false;
        boolean anyFailed = false;
        int duplicateRules = 0;
        for (DataRuleSnapshot rule : rules) {
            // 1) 筛选门控：未命中该行对该规则跳过（不计失败）；求值异常按规则失败记录
            if (rule.filterRoot() != null) {
                boolean matched;
                try {
                    matched = FilterEvaluator.evaluate(rule.filterRoot(), rule.filterGroups(),
                            rule.filterConditions(), filterFieldMetas, row);
                } catch (FilterEvaluationException e) {
                    // 条件树结构非法或行值类型非法（配置错误在求值阶段暴露）：规则失败，错误定位
                    anyFailed = true;
                    details.add(errorDetail(line, rule, null, e.getCode(), "筛选门控求值失败：" + e.getMessage()));
                    continue;
                }
                if (!matched) {
                    continue;
                }
            }
            // 2) 字段求值 + 3) 写目标：失败/重复记明细，不中断其余规则（规则级隔离）
            try {
                TargetValues values = evaluateFields(rule, row);
                WriteOutcome outcome = writeTarget(rule, line, payloadHash, values, details);
                if (outcome == WriteOutcome.WRITTEN || outcome == WriteOutcome.UPDATED) {
                    anySuccess = true;
                }
                if (outcome == WriteOutcome.DUPLICATE) {
                    duplicateRules++;
                }
                if (outcome == WriteOutcome.FAILED) {
                    anyFailed = true;
                }
            } catch (SyncFieldException e) {
                anyFailed = true;
                details.add(errorDetail(line, rule, e.targetField, e.rule, e.getMessage()));
            }
        }

        String status = anyFailed ? STATUS_SYNC_FAILED : (anySuccess ? STATUS_SYNCED : STATUS_VALIDATED);
        String firstError = details.isEmpty() ? null
                : truncate(String.valueOf(details.get(0).get("message")));
        if (!STATUS_VALIDATED.equals(status)) {
            int rows = lineMapper.updateSyncStatus(line.getId(), STATUS_VALIDATED, status,
                    firstError, toJson(details));
            if (rows == 0) {
                // 前置状态不符（并发迁移，理论不可达）：不覆盖他人结果，保留现状
                log.warn("接口行状态迁移条件更新未命中, lineId={}, fromStatus={}", line.getId(), STATUS_VALIDATED);
            }
        }
        return new LineSyncResult(status, firstError, duplicateRules);
    }

    // ===== 执行链 =====

    /**
     * 字段求值：按快照字段传递行逐字段「取值 → 类型转换 → 符号 → 必输校验」，
     * 产出强类型目标值（bizNo/accountingDate/transDate/amount/direction/currency）。
     * 任一字段失败抛 {@link SyncFieldException}（错误定位目标字段，整规则失败不写目标）。
     */
    private TargetValues evaluateFields(DataRuleSnapshot rule, Map<String, Object> row) {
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

    /**
     * MAPPING 取值：经 rule 模块映射执行纯函数（单源实现，不在此另写解释器）。
     * 映射执行错误（未命中/缺失来源）视为该规则执行失败，错误定位目标字段（lead 裁决口径）。
     */
    private String mappingValue(DataRuleSnapshot rule, DataRuleSnapshot.FieldRule field, Map<String, Object> row) {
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

    /**
     * 写目标（行级事务内）：前置查目标同键记录 → 插入 / 按更新方式处理。
     * {@code target_record} 与 {@code tgt_pay_order} 同一本地事务；
     * {@code batch_id} 保持 NULL（P4 执行批概念，一期追溯走 source_line_id → interface_line）。
     */
    private WriteOutcome writeTarget(DataRuleSnapshot rule, InterfaceLine line, String payloadHash,
                                     TargetValues values, List<Map<String, Object>> details) {
        TargetRecord existing = targetRecordMapper.findBySourceRecordKey(line.getSourceRecordKey());
        if (existing == null) {
            TargetRecord record = new TargetRecord();
            record.setTargetType(rule.targetType());
            record.setBizNo(values.bizNo());
            record.setAccountingDate(values.accountingDate());
            record.setAccountingStatus(ACCOUNTING_STATUS_NEW);
            record.setSourceLineId(line.getId());
            record.setSourceRecordKey(line.getSourceRecordKey());
            record.setSourceVersion(1);
            record.setSourcePayloadHash(payloadHash);
            if (targetRecordMapper.insertOnConflictDoNothing(record) == 0) {
                // 数据库唯一索引兜底（uk_target_record_source）：前置查与插入间的并发窗口，按已存在处理
                TargetRecord concurrent = targetRecordMapper.findBySourceRecordKey(line.getSourceRecordKey());
                if (concurrent == null) {
                    throw new SyncFieldException(null, "SYNC_TARGET_INSERT_CONFLICT",
                            "目标记录插入失败且重查不可见：" + line.getSourceRecordKey());
                }
                return applyExisting(rule, line, concurrent.getId(), values, details);
            }
            TgtPayOrder payOrder = new TgtPayOrder();
            payOrder.setTargetId(record.getId());
            payOrder.setTransDate(values.transDate());
            payOrder.setAmount(values.amount());
            payOrder.setDirection(values.direction());
            payOrder.setCurrency(values.currency());
            tgtPayOrderMapper.insert(payOrder);
            return WriteOutcome.WRITTEN;
        }
        return applyExisting(rule, line, existing.getId(), values, details);
    }

    /** 目标同键已存在分支：按规则 update_existing 与目标状态决定 DUPLICATE / NEW 更新 / 状态冲突失败 */
    private WriteOutcome applyExisting(DataRuleSnapshot rule, InterfaceLine line, Long targetId,
                                       TargetValues values, List<Map<String, Object>> details) {
        if (!rule.updateExisting()) {
            details.add(errorDetail(line, rule, null, "SYNC_TARGET_DUPLICATE",
                    "目标已存在（规则 update_existing=false 不覆盖），本规则未重复写入"));
            return WriteOutcome.DUPLICATE;
        }
        // CAS：仅目标 accounting_status='NEW' 时触碰 updated_at（状态判定 + 审计一并完成）
        int touched = targetRecordMapper.touchIfNewBySourceRecordKey(line.getSourceRecordKey());
        if (touched == 0) {
            String status = currentStatusOf(line.getSourceRecordKey());
            details.add(errorDetail(line, rule, null, "SYNC_TARGET_STATE_CONFLICT",
                    "目标状态不可覆盖（仅 NEW 允许按规则更新）：accounting_status=" + status));
            return WriteOutcome.FAILED;
        }
        updatePayOrderFields(rule, targetId, values);
        return WriteOutcome.UPDATED;
    }

    /** NEW 目标按 update_flag=true 的字段条件更新 tgt_pay_order（无参与更新的字段则仅已触碰 updated_at） */
    private void updatePayOrderFields(DataRuleSnapshot rule, Long targetId, TargetValues values) {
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
                    // biz_no/accounting_date 属 target_record 控制面，不随规则更新（显式更正归票据 08）
                }
            }
        }
        tgtPayOrderMapper.updateFieldsByTargetId(targetId, values.transDate(), values.amount(),
                values.direction(), values.currency(),
                updateTransDate, updateAmount, updateDirection, updateCurrency);
    }

    /** 当前目标状态（CAS 未命中时错误说明用；重查不可见视为未知） */
    private String currentStatusOf(String sourceRecordKey) {
        TargetRecord current = targetRecordMapper.findBySourceRecordKey(sourceRecordKey);
        return current == null ? "未知（目标记录已不存在）" : current.getAccountingStatus();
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
     * DECIMAL 目标：BigDecimal 统一（整型/十进制字符串），解析失败 → SYNC_FAILED；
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

    /** DATE 目标：yyyy-MM-dd 字符串解析失败 → SYNC_FAILED（错误定位字段） */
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

    // ===== 结构化明细与辅助 =====

    /**
     * 同步错误明细（对齐 P3-05 结构 fieldCode/rule/message/recordIndex/fieldPath）：
     * recordIndex 取行号（1 起），fieldPath 为 records[i] 或 records[i].<目标字段>（下标与报文一致）。
     */
    private static Map<String, Object> errorDetail(InterfaceLine line, DataRuleSnapshot rule,
                                                   String targetField, String ruleCode, String message) {
        int lineNo = line.getLineNo() == null ? 0 : line.getLineNo();
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("fieldCode", targetField == null ? "" : targetField);
        error.put("rule", ruleCode);
        error.put("message", message);
        error.put("recordIndex", lineNo);
        error.put("fieldPath", "records[" + Math.max(lineNo - 1, 0) + "]"
                + (targetField == null || targetField.isEmpty() ? "" : "." + targetField));
        return error;
    }

    private String toJson(List<Map<String, Object>> details) {
        if (details.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(details);
        } catch (Exception e) {
            return "同步错误明细序列化失败：" + e.getMessage();
        }
    }

    /** error_message 列宽截断（VARCHAR(1024)） */
    private static String truncate(String message) {
        if (message == null || message.length() <= ERROR_MESSAGE_MAX) {
            return message;
        }
        return message.substring(0, ERROR_MESSAGE_MAX);
    }

    /** 目标值强类型载体（v_tgt_pay_order 可写面列固定，极简强类型优于动态 Map） */
    private record TargetValues(String bizNo, LocalDate accountingDate, LocalDate transDate,
                                BigDecimal amount, String direction, String currency) {
    }

    /** 字段求值失败异常（规则级失败：错误定位目标字段与规则码，转结构化明细） */
    private static final class SyncFieldException extends RuntimeException {
        private final String targetField;
        private final String rule;

        private SyncFieldException(String targetField, String rule, String message) {
            super(message);
            this.targetField = targetField;
            this.rule = rule;
        }
    }
}
