package com.fmp.accounting.rule.domain;

/**
 * 引用指定值集的映射定义摘要（供 masterdata「引用约束」查询使用）。
 *
 * <p>由 rule 模块通过自身 Mapper 计算，masterdata 仅经
 * {@code MappingDefService} 服务边界消费，不得直达 rule.infra。
 */
public record MappingDefReference(
        Long id,
        String code,
        String name,
        Long rowVersion) {
}
