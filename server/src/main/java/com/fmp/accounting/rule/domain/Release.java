package com.fmp.accounting.rule.domain;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * 规则发布快照（对应表 {@code rule_release}，属主：rule）。
 *
 * <p>冻结时生成，不可变：内容内联或固定依赖版本，运行时不得回查“当前最新”。
 * 有效期统一 {@code [effectiveFrom, effectiveTo)}，空失效日表示长期有效（账务红线第 7 条）。
 */
public record Release(
        Long releaseId,
        String configType,
        Long configId,
        Integer versionNo,
        String contentJson,
        String contentHash,
        String dependencyJson,
        LocalDate effectiveFrom,
        LocalDate effectiveTo,
        String operator,
        OffsetDateTime createdAt) {
}
