package com.fmp.accounting.ingestion.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 目标穿透详情（P3-W4-09 / issue #13）：
 * {@code GET /api/v1/ingestion/target-records/{id}}——目标记录全字段 + 来源接口行 +
 * 请求级 payload_hash + 业务扩展字段（金额，十进制字符串）+ 数据规则版本与处理历史。
 *
 * <p>关联链路：{@code target_record.source_line_id → interface_line}（原始报文/行哈希）→
 * {@code interface_header.request_id → ingest_request.payload_hash}（请求级哈希）；
 * {@code target_record_history} 经 {@code data_rule_id → data_rule}（规则编码/名称）与
 * {@code rule_release_id → rule_release}（发布版本号）关联展示。
 * 金额为十进制字符串（红线 1：禁止浮点，前端仅格式化展示）。
 */
@Schema(description = "目标穿透详情（目标 + 来源行 + 哈希链路 + 规则版本 + 处理历史）")
public record TargetRecordDetailResponse(
        @Schema(description = "目标记录全字段") TargetRecordResponse target,
        @Schema(description = "来源接口行（原始报文/规范化值/唯一键/行级哈希）") TargetSourceLineResponse sourceLine,
        @Schema(description = "请求级报文哈希（ingest_request.payload_hash，接收请求留痕）") String requestPayloadHash,
        @Schema(description = "业务扩展字段：支付订单（tgt_pay_order，一期唯一目标类型；非该类型为空）")
        PayOrder payOrder,
        @Schema(description = "处理历史（id 升序时间线；每行含数据规则编码与发布版本号）")
        List<TargetRecordHistoryItem> history) {

    /**
     * 业务扩展字段（tgt_pay_order，金额 NUMERIC(28,2) 十进制字符串传输——禁浮点红线；
     * {@code @Schema(type = "string")} 固化契约声明与 ToStringSerializer 序列化一致）。
     */
    @Schema(description = "支付订单业务字段（tgt_pay_order）")
    public record PayOrder(
            @Schema(description = "业务日期", example = "2026-01-15") LocalDate transDate,
            @Schema(type = "string", description = "金额（十进制字符串，NUMERIC(28,2)）",
                    example = "1000.00") BigDecimal amount,
            @Schema(description = "方向（DEBIT/CREDIT 等）", example = "CREDIT") String direction,
            @Schema(description = "币种", example = "CNY") String currency) {
    }
}
