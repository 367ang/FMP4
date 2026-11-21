package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.domain.TargetRecordHistory;
import com.fmp.accounting.ingestion.domain.TgtPayOrder;
import com.fmp.accounting.ingestion.domain.TgtPayOrderCancel;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordHistoryMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import com.fmp.accounting.ingestion.infra.TgtPayOrderCancelMapper;
import com.fmp.accounting.ingestion.infra.TgtPayOrderMapper;
import com.fmp.accounting.rule.domain.FilterEvaluationException;
import com.fmp.accounting.rule.domain.FilterEvaluator;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目标同步行级执行器（P3-07 / issue #11；P3-W4-08 收窄防覆盖 + 处理历史，issue #12）：
 * 对一行 VALIDATED 接口行 × 每条数据规则快照执行「筛选门控 → 字段传递 → 符号 → 类型兜底 →
 * 写目标」执行链（字段计算与按旗标更新复用 {@link TargetFieldEvaluator}，与显式更正共用）。
 *
 * <p><b>事务边界（行级）</b>：{@code REQUIRES_NEW} 独立事务覆盖「该行全部规则写目标 +
 * 行状态迁移 + 处理历史」——{@code target_record}、{@code tgt_pay_order} 与
 * {@code target_record_history} 同一本地事务写入（验收项 4）；单行失败只记录该错误，
 * 不回滚其他行、不阻塞后续批次（行间事务隔离）。
 * 行内全部 SQL 使用「不抛错」语句（{@code ON CONFLICT DO NOTHING} / 条件 UPDATE），
 * 常规失败（类型解析、必输缺失、精度/长度超限）在内存前置校验兜底，
 * 保证行内多规则顺序执行不被约束异常毒化事务。
 *
 * <p><b>行状态机</b>（interface_line.status，VARCHAR 无 CHECK）：
 * <ul>
 *   <li>VALIDATED → SYNCED：该行完成全部规则处理且至少一次成功写入
 *       （规则级 DUPLICATE/筛选跳过不阻断）；</li>
 *   <li>VALIDATED → SYNC_FAILED：执行失败（错误承载于 error_message 首错 +
 *       error_details 完整明细）；已成功的规则写入保留提交；</li>
 *   <li>保持 VALIDATED：全部规则筛选未命中或全部 DUPLICATE（该行无规则写入）。</li>
 * </ul>
 * 状态迁移使用带前置状态（VALIDATED）的条件更新（账务红线第 5 条 CAS 风格）。
 *
 * <p><b>防覆盖收窄（P3-W4-08，issue #12）</b>：同步批内不再自动更新任何已有目标
 * （默认普通重推不得隐式覆盖——同业务键不同报文经显式更正端点演进，同哈希在接收层
 * 幂等拦截）。目标同键已存在一律 DUPLICATE（不新增、不重复更新，无论
 * {@code update_existing} 与目标状态）；{@code update_existing} 的语义变为
 * 「该规则的记录允许显式更正」（更正端点前置校验）+ {@code update_flag} 继续作为
 * 更正时的字段范围。原「NEW 目标按规则自动更新」路径由本票移除（其 IT 用例改写）。
 *
 * <p><b>处理历史（P3-W4-08）</b>：首次成功写目标（INSERT 路径）同事务追加
 * {@code target_record_history}（operation=INSERT、input_line_hash=行级报文哈希、
 * rule_release_id/data_rule_id=本次执行快照）；DUPLICATE/筛选跳过/SYNC_FAILED 不写历史
 * （未产生目标事实，行级状态已承载）。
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

    /** 目标记录入账状态（V14）：初始状态，写目标时固定 */
    private static final String ACCOUNTING_STATUS_NEW = "NEW";

    /** 处理历史操作类型（V19）：同步链首次写入 */
    private static final String OPERATION_INSERT = "INSERT";

    /** 处理历史操作人缺省（同步链无用户上下文；与 DDL DEFAULT 'system' 一致） */
    private static final String OPERATOR_SYSTEM = "system";

    /** interface_line.error_message 列宽（VARCHAR(1024)） */
    private static final int ERROR_MESSAGE_MAX = 1024;

    private final TargetRecordMapper targetRecordMapper;
    private final TgtPayOrderMapper tgtPayOrderMapper;
    private final TgtPayOrderCancelMapper tgtPayOrderCancelMapper;
    private final InterfaceLineMapper lineMapper;
    private final TargetRecordHistoryMapper historyMapper;
    private final TargetFieldEvaluator fieldEvaluator;
    private final ObjectMapper objectMapper;

    public TargetSyncLineExecutor(TargetRecordMapper targetRecordMapper,
                                  TgtPayOrderMapper tgtPayOrderMapper,
                                  TgtPayOrderCancelMapper tgtPayOrderCancelMapper,
                                  InterfaceLineMapper lineMapper,
                                  TargetRecordHistoryMapper historyMapper,
                                  TargetFieldEvaluator fieldEvaluator,
                                  ObjectMapper objectMapper) {
        this.targetRecordMapper = targetRecordMapper;
        this.tgtPayOrderMapper = tgtPayOrderMapper;
        this.tgtPayOrderCancelMapper = tgtPayOrderCancelMapper;
        this.lineMapper = lineMapper;
        this.historyMapper = historyMapper;
        this.fieldEvaluator = fieldEvaluator;
        this.objectMapper = objectMapper;
    }

    /** 规则级写入结果：WRITTEN 首次插入 / DUPLICATE 目标已存在不覆盖（P3-W4-08 收窄后无更新/失败路径） */
    enum WriteOutcome {WRITTEN, DUPLICATE}

    /**
     * 行级执行结果：status 为行状态迁移结果（SYNCED/SYNC_FAILED/VALIDATED 保持）；
     * duplicateRules 为规则级 DUPLICATE 计数（请求摘要用）；firstError 为首条错误说明。
     */
    public record LineSyncResult(String status, String firstError, int duplicateRules) {
    }

    /**
     * 执行一行：逐规则「筛选门控 → 字段求值 → 写目标」，行状态与目标写入同事务提交。
     *
     * @param line              接口行（VALIDATED；payload_hash 已随行读取，历史哈希取自此）
     * @param row               行/头字段合并值（fieldName → 值，Jackson 反序列化 line_values + header_values）
     * @param rules             数据规则执行快照（批内固定）
     * @param filterFieldMetas  筛选求值字段白名单（接口发布版本字段）
     * @param payloadHash       来源请求 payload_hash（target_record.source_payload_hash 追溯，V14 语义不变）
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
                TargetFieldEvaluator.TargetValues values = fieldEvaluator.evaluateFields(rule, row);
                WriteOutcome outcome = writeTarget(rule, line, payloadHash, values, details);
                if (outcome == WriteOutcome.WRITTEN) {
                    anySuccess = true;
                }
                if (outcome == WriteOutcome.DUPLICATE) {
                    duplicateRules++;
                }
            } catch (TargetFieldEvaluator.SyncFieldException e) {
                anyFailed = true;
                details.add(errorDetail(line, rule, e.targetField(), e.rule(), e.getMessage()));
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
     * 写目标（行级事务内）：前置查目标同键记录 → 插入（同事务写处理历史） / 已存在 DUPLICATE
     * （P3-W4-08 防覆盖收窄：同步批内不再自动更新任何已有目标）。控制字段与扩展表按目标类型
     * 分派（{@link TargetSpecs} 注册，P4-04 起 A 表 tgt_pay_order / B 表 tgt_pay_order_cancel）。
     * {@code target_record}、{@code tgt_<business>}、{@code target_record_history} 同一本地事务；
     * {@code batch_id} 保持 NULL（P4 执行批概念，一期追溯走 source_line_id → interface_line）。
     */
    private WriteOutcome writeTarget(DataRuleSnapshot rule, InterfaceLine line, String payloadHash,
                                     TargetFieldEvaluator.TargetValues values, List<Map<String, Object>> details) {
        TargetRecord existing = targetRecordMapper.findBySourceRecordKey(line.getSourceRecordKey());
        if (existing == null) {
            TargetRecord record = new TargetRecord();
            record.setTargetType(rule.targetType());
            record.setAccountingStatus(ACCOUNTING_STATUS_NEW);
            record.setSourceLineId(line.getId());
            record.setSourceRecordKey(line.getSourceRecordKey());
            record.setSourceVersion(1);
            record.setSourcePayloadHash(payloadHash);
            // 控制字段 biz_no/accounting_date 按目标类型映射（B 表不经规则配置，执行层固定取值）
            switch (rule.targetType()) {
                case TargetSpecs.TARGET_TYPE_PAY_ORDER -> {
                    record.setBizNo(values.bizNo());
                    record.setAccountingDate(values.accountingDate());
                }
                case TargetSpecs.TARGET_TYPE_PAY_ORDER_CANCEL -> {
                    // B 表固定映射（任务包 04）：业务号=取消单号、归期=取消日期
                    // （取消账务落取消发生期间，红线 8：无 now()、不读推送当日）
                    record.setBizNo(values.cancelBizNo());
                    record.setAccountingDate(values.cancelDate());
                }
                default -> throw new TargetFieldEvaluator.SyncFieldException(null, "SYNC_TARGET_TYPE_UNKNOWN",
                        "目标类型未注册目标结构（TargetSpecs）：" + rule.targetType());
            }
            if (targetRecordMapper.insertOnConflictDoNothing(record) == 0) {
                // 数据库唯一索引兜底（uk_target_record_source）：前置查与插入间的并发窗口，按已存在处理
                TargetRecord concurrent = targetRecordMapper.findBySourceRecordKey(line.getSourceRecordKey());
                if (concurrent == null) {
                    throw new TargetFieldEvaluator.SyncFieldException(null, "SYNC_TARGET_INSERT_CONFLICT",
                            "目标记录插入失败且重查不可见：" + line.getSourceRecordKey());
                }
                return duplicateExisting(rule, line, details);
            }
            // 扩展表随目标类型分派写入（同步机制复用 P3 标准件，零新增同步能力；A/B 互不更新）
            switch (rule.targetType()) {
                case TargetSpecs.TARGET_TYPE_PAY_ORDER -> {
                    TgtPayOrder payOrder = new TgtPayOrder();
                    payOrder.setTargetId(record.getId());
                    payOrder.setTransDate(values.transDate());
                    payOrder.setAmount(values.amount());
                    payOrder.setDirection(values.direction());
                    payOrder.setCurrency(values.currency());
                    tgtPayOrderMapper.insert(payOrder);
                }
                case TargetSpecs.TARGET_TYPE_PAY_ORDER_CANCEL -> {
                    TgtPayOrderCancel payOrderCancel = new TgtPayOrderCancel();
                    payOrderCancel.setTargetId(record.getId());
                    payOrderCancel.setCancelBizNo(values.cancelBizNo());
                    payOrderCancel.setOrderNo(values.orderNo());
                    payOrderCancel.setCancelDate(values.cancelDate());
                    tgtPayOrderCancelMapper.insert(payOrderCancel);
                }
                default -> throw new TargetFieldEvaluator.SyncFieldException(null, "SYNC_TARGET_TYPE_UNKNOWN",
                        "目标类型未注册目标结构（TargetSpecs）：" + rule.targetType());
            }
            // 处理历史（P3-W4-08，验收 5）：首版目标同事务追加 INSERT 历史（实际输入版本=1、
            // 行级报文哈希、本次执行快照版本）；DUPLICATE/筛选跳过/失败不写历史
            insertHistory(rule, record.getId(), record.getSourceVersion(), line, OPERATOR_SYSTEM);
            return WriteOutcome.WRITTEN;
        }
        return duplicateExisting(rule, line, details);
    }

    /**
     * 目标同键已存在分支（P3-W4-08 收窄）：一律 DUPLICATE 不覆盖——不递增版本、不更新字段、
     * 不因目标状态失败（普通重推不得隐式覆盖，issue #12）。错误说明区分规则声明：
     * {@code update_existing=true} 表示该规则的记录允许显式更正（更正端点前置校验），
     * {@code false} 表示仅插入。
     */
    private WriteOutcome duplicateExisting(DataRuleSnapshot rule, InterfaceLine line,
                                           List<Map<String, Object>> details) {
        details.add(errorDetail(line, rule, null, "SYNC_TARGET_DUPLICATE",
                rule.updateExisting()
                        ? "目标已存在（普通同步不覆盖已有目标；不同报文请走显式更正端点——本规则声明允许更正）"
                        : "目标已存在（规则 update_existing=false 不覆盖），本规则未重复写入"));
        return WriteOutcome.DUPLICATE;
    }

    /** 追加一行处理历史（与目标写入同事务；input_line_hash=本次输入行报文的库端哈希） */
    private void insertHistory(DataRuleSnapshot rule, Long targetRecordId, Integer sourceVersion,
                               InterfaceLine line, String operator) {
        TargetRecordHistory history = new TargetRecordHistory();
        history.setTargetRecordId(targetRecordId);
        history.setSourceVersion(sourceVersion);
        history.setOperation(OPERATION_INSERT);
        history.setInputLineHash(line.getPayloadHash());
        history.setRuleReleaseId(rule.releaseId());
        history.setDataRuleId(rule.ruleId());
        history.setOperator(operator);
        historyMapper.insert(history);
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
}
