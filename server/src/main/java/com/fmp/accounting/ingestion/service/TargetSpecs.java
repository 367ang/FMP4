package com.fmp.accounting.ingestion.service;

import java.util.Map;
import java.util.Set;

/**
 * 目标结构注册（P4-04 取消链路引入：targetType → 目标可写面/必输集/逻辑视图，单源）。
 *
 * <p>P3 同步链与发布校验原以 PAY_ORDER 单表硬编码（v_tgt_pay_order 可写面）；引入 B 表
 * {@code tgt_pay_order_cancel}（PAY_ORDER_CANCEL）后按目标类型分派，本类为发布校验
 * （{@link DataRuleReleaseService} 必输集/视图/可写面）与执行期求值
 * （{@link TargetFieldEvaluator} 可写面/必输集）的单一来源——新增目标表时在此登记，
 * 应用层目标类型校验（{@link DataRuleService}）同步以本注册为准。
 *
 * <p><b>必输集口径</b>：该目标类型下 NOT NULL 且须经数据规则或执行层固定映射取值的字段。
 * A 表 {@code biz_no}/{@code accounting_date} 由数据规则配置取值（PAY_ORDER_DEFAULT 以
 * 常量固定归期）；B 表 {@code biz_no}/{@code accounting_date} 不经规则配置（可写面外），
 * 由执行层固定映射（biz_no=cancel_biz_no、accounting_date=cancel_date，取消账务落取消
 * 发生期间，红线 8 无 now()），故 B 表必输集仅扩展表三字段。
 *
 * <p>类型取值与列定义一致：CHAR 长度对齐实际 VARCHAR 列宽（执行期超长前置拒绝，
 * 防截断毒化事务）；DATE/DECIMAL 无长度语义不在此表。
 */
final class TargetSpecs {

    /** 目标业务类型（ingestion 目标层，V14 target_record.target_type 语义） */
    static final String TARGET_TYPE_PAY_ORDER = "PAY_ORDER";
    static final String TARGET_TYPE_PAY_ORDER_CANCEL = "PAY_ORDER_CANCEL";

    /**
     * 目标结构描述。
     *
     * @param view               目标逻辑视图名（dependency_json.targetStructure.view）
     * @param requiredFields     必输字段集（发布完整性校验 + 执行期缺值校验同源）
     * @param writableFieldTypes 数据规则可写字段（目标字段 → 类型；控制字段归执行层/P4 红冲域）
     * @param writableFieldLengths CHAR 目标列长度（超长前置拒绝）
     */
    record TargetSpec(String view,
                      Set<String> requiredFields,
                      Map<String, String> writableFieldTypes,
                      Map<String, Integer> writableFieldLengths) {
    }

    private static final Map<String, TargetSpec> SPECS = Map.of(
            TARGET_TYPE_PAY_ORDER, new TargetSpec(
                    "v_tgt_pay_order",
                    Set.of("biz_no", "accounting_date", "trans_date", "amount"),
                    Map.of("biz_no", "CHAR",
                            "accounting_date", "DATE",
                            "trans_date", "DATE",
                            "amount", "DECIMAL",
                            "direction", "CHAR",
                            "currency", "CHAR"),
                    Map.of("biz_no", 128, "direction", 16, "currency", 16)),
            TARGET_TYPE_PAY_ORDER_CANCEL, new TargetSpec(
                    "v_tgt_pay_order_cancel",
                    Set.of("cancel_biz_no", "order_no", "cancel_date"),
                    Map.of("cancel_biz_no", "CHAR",
                            "order_no", "CHAR",
                            "cancel_date", "DATE"),
                    Map.of("cancel_biz_no", 128, "order_no", 128)));

    /** 按目标类型取结构；未注册返回 null（调用方按目标类型未知处理） */
    static TargetSpec find(String targetType) {
        return SPECS.get(targetType);
    }

    /** 目标类型是否已注册（应用层目标类型校验单源） */
    static boolean registered(String targetType) {
        return SPECS.containsKey(targetType);
    }

    private TargetSpecs() {
    }
}
