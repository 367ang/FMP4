package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 值集引用方对象（P2-08，概要设计 §5.3「被引用的值集不可物理删除」）。
 *
 * <p>P2 阶段值集尚无真实业务引用方（P3 数据规则/数据映射才引用值集），
 * 当前引用查询恒返回空列表；本字段定义即未来真实引用的契约。
 */
@Schema(description = "值集引用方对象")
public record ValueSetReferenceResponse(
        @Schema(description = "引用方对象类型，如 data_rule / mapping_def", example = "data_rule") String objectType,
        @Schema(description = "引用方对象编码", example = "PAY_ORDER_DATA_RULE") String objectCode,
        @Schema(description = "引用方对象名称", example = "支付订单数据规则") String objectName,
        @Schema(description = "引用方对象版本号", example = "3") String version) {
}
