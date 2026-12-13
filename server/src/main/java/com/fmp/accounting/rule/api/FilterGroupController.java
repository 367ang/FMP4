package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.FilterGroupService;
import com.fmp.accounting.shared.api.ListSortSupport;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 条件组端点（P2-05，结构化 AST 建模 + CRUD）。
 *
 * <p>头：分页 {@code page/pageSize} + code/name 模糊；创建/更新/删除；
 * 更新携带 {@code rowVersion} 乐观锁（冲突 409）。
 *
 * <p>条件叶子为子资源：{@code GET/POST /api/v1/filter-groups/{id}/conditions}、
 * {@code PUT/DELETE /api/v1/filter-groups/{id}/conditions/{conditionId}}。
 *
 * <p>字段名元数据白名单：{@code GET /api/v1/filter-fields}（供前端元数据选择，概要设计 §4.3）。
 */
@Tag(name = "filter-groups", description = "规则配置 · 条件组")
@RestController
@RequestMapping("/api/v1")
@Validated
public class FilterGroupController {

    /** 条件组列表可排序字段白名单（{@code GET /api/v1/filter-groups}） */
    static final List<String> FILTER_GROUP_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final FilterGroupService filterGroupService;

    public FilterGroupController(FilterGroupService filterGroupService) {
        this.filterGroupService = filterGroupService;
    }

    @Operation(summary = "分页查询条件组",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping("/filter-groups")
    public PageResponse<FilterGroupResponse> page(
            @Parameter(description = "条件组编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String code,
            @Parameter(description = "条件组名称模糊过滤", example = "付款")
            @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, FILTER_GROUP_SORT_FIELDS,
                "RULE_SORT_FIELD_INVALID", "RULE_SORT_ORDER_INVALID");
        return filterGroupService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建条件组",
            description = "logic 缺省 AND（AND/OR）；status 缺省 DRAFT（DRAFT/FROZEN/DISABLED）；code 全局唯一，冲突返回 409。")
    @PostMapping("/filter-groups")
    @ResponseStatus(HttpStatus.CREATED)
    public FilterGroupResponse create(@Valid @RequestBody FilterGroupCreateRequest request) {
        return filterGroupService.create(request);
    }

    @Operation(summary = "查询条件组详情")
    @GetMapping("/filter-groups/{id}")
    public FilterGroupResponse get(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id) {
        return filterGroupService.get(id);
    }

    @Operation(summary = "更新条件组",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/filter-groups/{id}")
    public FilterGroupResponse update(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody FilterGroupUpdateRequest request) {
        return filterGroupService.update(id, request);
    }

    @Operation(summary = "删除条件组",
            description = "同时删除其全部叶子条件；存在子组时拒绝（返回 409）。")
    @DeleteMapping("/filter-groups/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id) {
        filterGroupService.delete(id);
    }

    // ===== 条件叶子子资源 =====

    @Operation(summary = "查询条件组的叶子条件列表",
            description = "按显示顺序、主键升序返回全部叶子条件。")
    @GetMapping("/filter-groups/{id}/conditions")
    public List<FilterConditionResponse> listConditions(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id) {
        return filterGroupService.listConditions(id);
    }

    @Operation(summary = "新增叶子条件",
            description = "fieldName 须在字段元数据白名单内；operator 与 value 格式由后端校验。")
    @PostMapping("/filter-groups/{id}/conditions")
    @ResponseStatus(HttpStatus.CREATED)
    public FilterConditionResponse addCondition(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody FilterConditionCreateRequest request) {
        return filterGroupService.addCondition(id, request);
    }

    @Operation(summary = "更新叶子条件",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/filter-groups/{id}/conditions/{conditionId}")
    public FilterConditionResponse updateCondition(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "条件 ID", example = "10") @PathVariable Long conditionId,
            @Valid @RequestBody FilterConditionUpdateRequest request) {
        return filterGroupService.updateCondition(id, conditionId, request);
    }

    @Operation(summary = "删除叶子条件")
    @DeleteMapping("/filter-groups/{id}/conditions/{conditionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCondition(
            @Parameter(description = "条件组 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "条件 ID", example = "10") @PathVariable Long conditionId) {
        filterGroupService.deleteCondition(id, conditionId);
    }

    // ===== 字段元数据白名单 =====

    @Operation(summary = "查询字段元数据白名单",
            description = "返回 filter_field_meta 全部字段（fieldName/fieldType/description），供前端元数据选择。")
    @GetMapping("/filter-fields")
    public List<FilterFieldMetaResponse> listFields() {
        return filterGroupService.listFields();
    }
}
