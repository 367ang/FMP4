package com.fmp.accounting.rule.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * PAY_ORDER 会计侧配置包导入命令（P4-05BE）：与 P3 演示配置包同风格——
 * contentHash 为除本字段外整包内容的 CanonicalJson 规范序列化 SHA-256（复算不一致按篡改 422）。
 *
 * <p>导入顺序：凭证表 → 事件来源 → 正向事件（子事件/分类/规则/取值行）→ 冻结正向事件 →
 * 冲销事件 → 冻结冲销事件；各对象按编码幂等（已存在 SKIPPED 不覆盖）。
 */
@Schema(description = "会计侧配置包导入命令")
public record AccountingConfigPackageImportRequest(
        @Schema(description = "配置格式版本（当前 1）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "configVersion 不能为空")
        Integer configVersion,

        @Schema(description = "凭证表定义（分类绑定）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "voucherTemplate 不能为空")
        VoucherTemplateSection voucherTemplate,

        @Schema(description = "事件来源定义（正向，模式一目标表）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "eventSource 不能为空")
        EventSourceSection eventSource,

        @Schema(description = "冲销事件来源定义（B 表视图，如 v_tgt_pay_order_cancel）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "reverseEventSource 不能为空")
        EventSourceSection reverseEventSource,

        @Schema(description = "正向事件（含子事件/分类/规则/取值行）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "positiveEvent 不能为空")
        EventSection positiveEvent,

        @Schema(description = "冲销事件（三属性，正向事件引用由 forwardEventCode 解析）", requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "reverseEvent 不能为空")
        EventSection reverseEvent,

        @Schema(description = "整包内容哈希（CanonicalJson 规范序列化 SHA-256 十六进制 64 字符）",
                example = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotBlank(message = "contentHash 不能为空")
        String contentHash) {

    /** 凭证表定义段（头 + 字段行，field_code 与分录取值行对应） */
    @Schema(description = "凭证表定义段")
    public record VoucherTemplateSection(
            @Schema(description = "凭证表编码，全局唯一", example = "VT-PAY-P4", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "凭证表编码不能为空")
            String code,
            @Schema(description = "凭证表名称", example = "付款单凭证表", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "凭证表名称不能为空")
            String name,
            @Schema(description = "描述", nullable = true)
            String description,
            @Schema(description = "字段行（按 displayOrder 排序导入）", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "fields 不能为空")
            List<FieldSection> fields) {

        @Schema(description = "凭证表字段行")
        public record FieldSection(
                @Schema(description = "字段编码（分录取值行 voucherFieldCode 对应）", example = "AMOUNT", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "字段编码不能为空")
                String fieldCode,
                @Schema(description = "字段名称", example = "金额", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "字段名称不能为空")
                String fieldName,
                @Schema(description = "值类型：CHAR/NUMBER/DECIMAL/DATE/BOOLEAN", example = "DECIMAL", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "字段类型不能为空")
                String fieldType,
                @Schema(description = "是否必输（必输字段须有取值逻辑方可事件冻结）", example = "true")
                Boolean required,
                @Schema(description = "字段长度（CHAR 有意义）", nullable = true)
                Integer length,
                @Schema(description = "小数位数（DECIMAL 有意义）", nullable = true)
                Integer precision,
                @Schema(description = "汇总方式：SUM/NONE", example = "SUM", nullable = true)
                String summaryMethod,
                @Schema(description = "反冲标识（逆向账按此取相反数）", example = "false")
                Boolean reversalFlag,
                @Schema(description = "显示顺序", example = "10")
                Integer displayOrder) {
        }
    }

    /** 事件来源定义段（模式一目标表） */
    @Schema(description = "事件来源定义段")
    public record EventSourceSection(
            @Schema(description = "来源编码，全局唯一", example = "ES-PAY-ORDER-P4", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "来源编码不能为空")
            String code,
            @Schema(description = "来源名称", example = "付款单成交来源", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "来源名称不能为空")
            String name,
            @Schema(description = "描述", nullable = true)
            String description,
            @Schema(description = "来源模式（一期演示包固定 TARGET_TABLE）", example = "TARGET_TABLE", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "sourceMode 不能为空")
            String sourceMode,
            @Schema(description = "基准目标类型", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "targetType 不能为空")
            String targetType,
            @Schema(description = "基准逻辑视图", example = "v_tgt_pay_order", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "baseView 不能为空")
            String baseView) {
    }

    /** 事件定义段（正向与冲销共用；冲销事件含三属性字段） */
    @Schema(description = "事件定义段")
    public record EventSection(
            @Schema(description = "事件编码，全局唯一", example = "EV-PAY-ORDER-P4", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "事件编码不能为空")
            String code,
            @Schema(description = "事件名称", example = "付款单成交入账", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "事件名称不能为空")
            String name,
            @Schema(description = "描述", nullable = true)
            String description,
            @Schema(description = "入账日期字段（来源视图列名）", example = "trans_date", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "accountingDateField 不能为空")
            String accountingDateField,
            @Schema(description = "入账状态字段（来源视图列名）", example = "accounting_status", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "accountingStatusField 不能为空")
            String accountingStatusField,
            @Schema(description = "账务信息字段（来源视图列名）", example = "remark", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "remarkField 不能为空")
            String remarkField,
            @Schema(description = "单据编码字段（来源视图列名）", example = "biz_no", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "bizNoField 不能为空")
            String bizNoField,
            @Schema(description = "基于原单冲销（true=冲销事件）", example = "false", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "reverseBaseOriginal 不能为空")
            Boolean reverseBaseOriginal,
            @Schema(description = "正向事件编码（冲销事件必填，导入时解析为 ID）", example = "EV-PAY-ORDER-P4", nullable = true)
            String forwardEventCode,
            @Schema(description = "关联键 B 侧字段（冲销事件必填）", example = "order_no", nullable = true)
            String reverseKeyBField,
            @Schema(description = "关联键 A 侧字段（冲销事件必填）", example = "biz_no", nullable = true)
            String reverseKeyAField,
            @Schema(description = "子事件定义（至少一个）", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "subEvents 不能为空")
            List<SubEventSection> subEvents,
            @Schema(description = "分类定义（冲销事件必须为空；正向事件至少一个）", nullable = true)
            List<ClassSection> classes,
            @Schema(description = "生效日期（含当日）", example = "2026-01-01", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "effectiveFrom 不能为空")
            String effectiveFrom,
            @Schema(description = "失效日期（不含当日，空=长期有效）", nullable = true)
            String effectiveTo) {

        @Schema(description = "子事件定义段")
        public record SubEventSection(
                @Schema(description = "子事件名称（事件内唯一）", example = "成交子事件", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "子事件名称不能为空")
                String name,
                @Schema(description = "描述", nullable = true)
                String description,
                @Schema(description = "入账基准表主键字段（来源视图列名）", example = "target_id", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "primaryKeyField 不能为空")
                String primaryKeyField,
                @Schema(description = "公司段字段（一期单组织可空）", nullable = true)
                String companyField,
                @Schema(description = "单据号字段（来源视图列名）", example = "biz_no", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "bizNoField 不能为空")
                String bizNoField,
                @Schema(description = "日期字段（来源视图列名）", example = "trans_date", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "dateField 不能为空")
                String dateField,
                @Schema(description = "显示顺序", example = "10")
                Integer displayOrder) {
        }

        @Schema(description = "分类定义段（含规则与取值行）")
        public record ClassSection(
                @Schema(description = "分类编码，全局唯一", example = "CLS-PAY-P4", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "分类编码不能为空")
                String code,
                @Schema(description = "分类名称", example = "付款单标准场景", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotBlank(message = "分类名称不能为空")
                String name,
                @Schema(description = "描述", nullable = true)
                String description,
                @Schema(description = "场景筛选组编码（一期演示包不支持，须为空）", example = "null", nullable = true)
                String filterGroupCode,
                @Schema(description = "规则定义（一行分录；至少一条）", requiredMode = Schema.RequiredMode.REQUIRED)
                @NotNull(message = "rules 不能为空")
                List<RuleSection> rules) {

            @Schema(description = "规则定义段")
            public record RuleSection(
                    @Schema(description = "规则编码（分类内唯一）", example = "R-PAY-P4-DEBIT", requiredMode = Schema.RequiredMode.REQUIRED)
                    @NotBlank(message = "规则编码不能为空")
                    String code,
                    @Schema(description = "规则名称", example = "借方行", requiredMode = Schema.RequiredMode.REQUIRED)
                    @NotBlank(message = "规则名称不能为空")
                    String name,
                    @Schema(description = "描述", nullable = true)
                    String description,
                    @Schema(description = "规则级筛选组编码（一期演示包不支持，须为空）", nullable = true)
                    String filterGroupCode,
                    @Schema(description = "分录顺序", example = "10", requiredMode = Schema.RequiredMode.REQUIRED)
                    @NotNull(message = "displayOrder 不能为空")
                    Integer displayOrder,
                    @Schema(description = "取值行", requiredMode = Schema.RequiredMode.REQUIRED)
                    @NotNull(message = "fields 不能为空")
                    List<FieldSection> fields) {

                @Schema(description = "取值行段")
                public record FieldSection(
                        @Schema(description = "凭证表字段编码", example = "AMOUNT", requiredMode = Schema.RequiredMode.REQUIRED)
                        @NotBlank(message = "凭证字段编码不能为空")
                        String voucherFieldCode,
                        @Schema(description = "取值方式：SOURCE_FIELD/MAPPING/CONSTANT", example = "SOURCE_FIELD", requiredMode = Schema.RequiredMode.REQUIRED)
                        @NotBlank(message = "取值方式不能为空")
                        String valueMethod,
                        @Schema(description = "来源视图列（SOURCE_FIELD 必填）", example = "amount", nullable = true)
                        String sourceField,
                        @Schema(description = "常数值（CONSTANT 必填）", example = "DR", nullable = true)
                        String constantValue,
                        @Schema(description = "符号：+1/-1", example = "+1")
                        String symbol,
                        @Schema(description = "拼接顺序", example = "0")
                        Integer concatOrder) {
                }
            }
        }
    }
}
