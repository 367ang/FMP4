package com.fmp.accounting.ingestion.api;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * PAY_ORDER 演示配置包导入命令（P3-11 / issue #15）。
 *
 * <p>报文结构（{@code config/pay-order/README.md} 有完整说明）：
 * <pre>
 * {
 *   "interfaceTemplate": {{"templateVersion":1,"interface":{{...}},"contentHash":"..."}},   // 07 接口模板格式
 *   "dataRule": {{"configVersion":1,"rule":{{...}},"contentHash":"..."}}                   // 数据规则新格式
 * }
 * </pre>
 * 导入单事务、可重复（code 已存在一律 SKIPPED 不覆盖，含已发布版本），
 * 接口模板/数据规则 contentHash 篡改拒绝（422）。
 */
@Schema(description = "PAY_ORDER 演示配置包导入命令")
public record ConfigPackageImportRequest(

        @Schema(description = "接口配置模板（P3-07 模板导出格式：templateVersion/interface/contentHash）",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "interfaceTemplate 不能为空")
        @Valid
        InterfaceTemplateImportRequest interfaceTemplate,

        @Schema(description = "数据规则配置（configVersion/rule/contentHash）",
                requiredMode = Schema.RequiredMode.REQUIRED)
        @NotNull(message = "dataRule 不能为空")
        @Valid
        DataRulePackageImportRequest dataRule) {

    /**
     * 数据规则配置（新格式，自解释）：rule 头 + 字段传递行 + contentHash
     * （对 rule 节点整体按 CanonicalJson 规范序列化计算，导入复算一致才可导入）。
     */
    @Schema(description = "数据规则配置包对象")
    public record DataRulePackageImportRequest(

            @Schema(description = "配置格式版本（当前支持 1）", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "configVersion 不能为空")
            Integer configVersion,

            @Schema(description = "数据规则内容（头 + fields[] 字段传递行）", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "rule 不能为空")
            @Valid
            DataRulePackageRule rule,

            @Schema(description = "内容哈希：对 rule 节点 CanonicalJson 规范序列化的 SHA-256，篡改拒绝（422）",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "contentHash 不能为空")
            String contentHash) {
    }

    /**
     * 数据规则头内容：绑定接口以 {@code interfaceCode} 表达（导入时转换为 interfaceId）；
     * 一期演示配置包不带筛选门控（filterGroupCode 固定 null）与映射取值。
     */
    @Schema(description = "数据规则头内容")
    public record DataRulePackageRule(

            @Schema(description = "数据规则编码（全局唯一）", example = "PAY_ORDER_DEFAULT", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "code 不能为空")
            String code,

            @Schema(description = "数据规则名称", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "name 不能为空")
            String name,

            @Schema(description = "描述")
            String description,

            @Schema(description = "绑定接口编码", example = "PAY_ORDER", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "interfaceCode 不能为空")
            String interfaceCode,

            @Schema(description = "目标业务类型（以 TargetSpecs 注册为准：PAY_ORDER/PAY_ORDER_CANCEL）", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "targetType 不能为空")
            String targetType,

            @Schema(description = "记录级筛选门控条件组编码（一期演示配置包固定 null）")
            String filterGroupCode,

            @Schema(description = "记录级插入/更新方式（true=允许显式更正）")
            Boolean updateExisting,

            @Schema(description = "字段传递行（targetField/sourceType/sourceFieldCode/constantValue/mappingDefId/symbol/updateFlag/displayOrder）",
                    requiredMode = Schema.RequiredMode.REQUIRED)
            @NotNull(message = "fields 不能为空")
            @Valid
            List<DataRulePackageField> fields) {
    }

    /**
     * 数据规则字段传递行（与发布 content_json.fields[] 同键名，键序由 CanonicalJson 排序）。
     */
    @Schema(description = "数据规则字段传递行")
    public record DataRulePackageField(

            @Schema(description = "目标字段（v_tgt_pay_order 白名单）", example = "biz_no", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "targetField 不能为空")
            String targetField,

            @Schema(description = "取值方式：SOURCE_FIELD/CONSTANT/MAPPING", example = "SOURCE_FIELD", requiredMode = Schema.RequiredMode.REQUIRED)
            @NotBlank(message = "sourceType 不能为空")
            String sourceType,

            @Schema(description = "来源字段编码（SOURCE_FIELD 使用）", example = "bizNo")
            String sourceFieldCode,

            @Schema(description = "常数值（CONSTANT 使用，金额十进制字符串）")
            String constantValue,

            @Schema(description = "映射定义 ID（MAPPING 使用；一期演示配置包固定 null）")
            Long mappingDefId,

            @Schema(description = "金额符号（DECIMAL 目标可 '-1' 取相反数）", example = "+1")
            String symbol,

            @Schema(description = "字段级更新旗标")
            Boolean updateFlag,

            @Schema(description = "显示顺序")
            Integer displayOrder) {
    }
}
