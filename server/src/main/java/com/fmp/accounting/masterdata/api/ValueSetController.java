package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.ValueSetService;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 值集端点（概要设计 §10.3 主数据 {@code /value-sets}）——P1-04-a 契约示例。
 *
 * <p>体现实约定：分页 {@code page/pageSize} + 分页响应包裹；创建携带 {@code requestId} 幂等；
 * 响应携带 {@code version} 供后续更新乐观锁（冲突 409）。
 */
@Tag(name = "value-sets", description = "主数据 · 值集")
@RestController
@RequestMapping("/api/v1/value-sets")
@Validated
public class ValueSetController {

    private final ValueSetService valueSetService;

    public ValueSetController(ValueSetService valueSetService) {
        this.valueSetService = valueSetService;
    }

    @Operation(summary = "分页查询值集",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；codeLike 可选模糊过滤。")
    @GetMapping
    public PageResponse<ValueSetResponse> page(
            @Parameter(description = "编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String codeLike,
            @ParameterObject @Valid PageRequest pageRequest) {
        return valueSetService.page(codeLike, pageRequest);
    }

    @Operation(summary = "创建值集（幂等）",
            description = "命令携带 requestId：同一 requestId 重复提交返回首次创建结果；"
                    + "requestId 不同而 code 已存在返回 409。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ValueSetResponse create(@Valid @RequestBody ValueSetCreateRequest request) {
        return valueSetService.create(request);
    }
}
