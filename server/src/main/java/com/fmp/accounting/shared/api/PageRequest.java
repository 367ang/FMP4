package com.fmp.accounting.shared.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 通用分页请求（概要设计 §10.1）：查询参数 {@code page/pageSize}，1 起页。
 */
@Schema(description = "通用分页请求")
public class PageRequest {

    /** 单页最大条数上限，防止全量拉取 */
    public static final int MAX_PAGE_SIZE = 200;

    @Schema(description = "页码，从 1 开始", defaultValue = "1", example = "1")
    @Min(value = 1, message = "page 最小为 1")
    private int page = 1;

    @Schema(description = "每页条数", defaultValue = "20", example = "20")
    @Min(value = 1, message = "pageSize 最小为 1")
    @Max(value = MAX_PAGE_SIZE, message = "pageSize 最大为 " + MAX_PAGE_SIZE)
    private int pageSize = 20;

    public int getPage() {
        return page;
    }

    public void setPage(int page) {
        this.page = page;
    }

    public int getPageSize() {
        return pageSize;
    }

    public void setPageSize(int pageSize) {
        this.pageSize = pageSize;
    }

    /** MyBatis LIMIT/OFFSET 用偏移量 */
    public int offset() {
        return (page - 1) * pageSize;
    }
}
