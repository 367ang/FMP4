package com.fmp.accounting.shared.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.function.Function;

/**
 * 通用分页响应包裹（概要设计 §10.1）：{@code total/page/pageSize/list}。
 *
 * @param <T> 列表元素类型
 */
@Schema(description = "通用分页响应")
public record PageResponse<T>(
        @Schema(description = "总条数", example = "57") long total,
        @Schema(description = "当前页码", example = "1") int page,
        @Schema(description = "每页条数", example = "20") int pageSize,
        @Schema(description = "当前页数据列表") List<T> list) {

    public static <T> PageResponse<T> of(long total, PageRequest pageRequest, List<T> list) {
        return new PageResponse<>(total, pageRequest.getPage(), pageRequest.getPageSize(), list);
    }

    /** 元素类型转换（如 DO → DTO），分页元数据不变 */
    public <R> PageResponse<R> map(Function<T, R> mapper) {
        return new PageResponse<>(total, page, pageSize, list.stream().map(mapper).toList());
    }
}
