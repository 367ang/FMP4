package com.fmp.accounting.accounting.infra;

/**
 * 原单穿透接口行（{@code interface_line} + {@code interface_header} 连接；Mapper 构造映射的行载体，
 * 由 {@code EventAccountingQueryService} 转换为 api 层响应 DTO）。
 *
 * <p>interface_line/interface_header 属主为 ingestion，SQL 层面只读引用。
 */
public record EventSourceLineRow(
        Long sourceLineId,
        String interfaceCode,
        Integer lineNo,
        String lineBizNo,
        String lineStatus) {
}
