package com.fmp.accounting.posting.domain;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 分录落库草稿（凭证落库接缝的行入参）。
 *
 * <p>{@code attrs} 为凭证表动态字段（键 = field_code，值一律字符串化，见 ADR-0005 对齐契约）；
 * 行号由落库服务按列表顺序从 1 分配，调用方无需传入。
 *
 * @param targetRecordId 目标记录（系统分录必填，落库校验；手工分录为空）
 * @param ruleReleaseId  规则快照（系统分录必填，落库校验；手工分录为空）
 */
public record EntryLineDraft(
        Long subjectId,
        String subjectCode,
        String subjectName,
        Direction direction,
        BigDecimal amount,
        String currency,
        Long targetRecordId,
        Long ruleReleaseId,
        Map<String, String> attrs) {
}
