package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.SubjectService;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 科目端点（概要设计 §10.3 主数据 {@code /subjects}）——P2-02 只读查询。
 *
 * <p>分页 {@code page/pageSize} 返回平铺列表；{@code /tree} 返回三级树（children 嵌套）。
 */
@Tag(name = "subjects", description = "主数据 · 科目")
@RestController
@RequestMapping("/api/v1/subjects")
@Validated
public class SubjectController {

    private final SubjectService subjectService;

    public SubjectController(SubjectService subjectService) {
        this.subjectService = subjectService;
    }

    @Operation(summary = "分页查询科目（平铺）",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。")
    @GetMapping
    public PageResponse<SubjectResponse> page(
            @Parameter(description = "科目编码模糊过滤", example = "1001")
            @RequestParam(required = false) String code,
            @Parameter(description = "科目名称模糊过滤", example = "现金")
            @RequestParam(required = false) String name,
            @ParameterObject @Valid PageRequest pageRequest) {
        return subjectService.page(code, name, pageRequest);
    }

    @Operation(summary = "查询科目树",
            description = "返回三级树：一级科目为根，children 嵌套下级；空数据返回空列表。")
    @GetMapping("/tree")
    public List<SubjectTreeNode> tree() {
        return subjectService.tree();
    }
}
