package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.MappingDefService;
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
 * 映射定义端点（P2-12 映射表格行编辑构件 CRUD；P2-13 校验端点）。
 *
 * <p>头：分页 {@code page/pageSize} + code/name 模糊；创建/更新/删除；
 * 更新携带 {@code rowVersion} 乐观锁（冲突 409）。
 *
 * <p>映射行为子资源：{@code GET/POST /api/v1/mappings/{id}/items}、
 * {@code PUT/DELETE /api/v1/mappings/{id}/items/{itemId}}。
 *
 * <p>校验：{@code POST /api/v1/mappings/{id}/validate} 只校验不落库（P2-16 冻结前校验预留）。
 */
@Tag(name = "mappings", description = "规则配置 · 映射定义")
@RestController
@RequestMapping("/api/v1")
@Validated
public class MappingDefController {

    /** 映射定义列表可排序字段白名单（{@code GET /api/v1/mappings}） */
    static final List<String> MAPPING_DEF_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final MappingDefService mappingDefService;

    public MappingDefController(MappingDefService mappingDefService) {
        this.mappingDefService = mappingDefService;
    }

    @Operation(summary = "分页查询映射定义",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping("/mappings")
    public PageResponse<MappingDefResponse> page(
            @Parameter(description = "映射编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String code,
            @Parameter(description = "映射名称模糊过滤", example = "付款")
            @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, MAPPING_DEF_SORT_FIELDS,
                "RULE_SORT_FIELD_INVALID", "RULE_SORT_ORDER_INVALID");
        return mappingDefService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建映射定义",
            description = "status 缺省 DRAFT（DRAFT/FROZEN/DISABLED）；code 全局唯一，冲突返回 409。")
    @PostMapping("/mappings")
    @ResponseStatus(HttpStatus.CREATED)
    public MappingDefResponse create(@Valid @RequestBody MappingDefCreateRequest request) {
        return mappingDefService.create(request);
    }

    @Operation(summary = "查询映射定义详情")
    @GetMapping("/mappings/{id}")
    public MappingDefResponse get(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id) {
        return mappingDefService.get(id);
    }

    @Operation(summary = "更新映射定义",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/mappings/{id}")
    public MappingDefResponse update(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody MappingDefUpdateRequest request) {
        return mappingDefService.update(id, request);
    }

    @Operation(summary = "删除映射定义",
            description = "同时删除其全部映射行。")
    @DeleteMapping("/mappings/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id) {
        mappingDefService.delete(id);
    }

    // ===== 映射行子资源 =====

    @Operation(summary = "查询映射定义的映射行列表",
            description = "按显示顺序、主键升序返回全部映射行。")
    @GetMapping("/mappings/{id}/items")
    public List<MappingItemResponse> listItems(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id) {
        return mappingDefService.listItems(id);
    }

    @Operation(summary = "新增映射行",
            description = "valueMethod 与对应字段（sourceField/constantValue/valueSetId/concatOrder）"
                    + "联动由后端校验；targetField 同一映射内唯一，冲突返回 409。")
    @PostMapping("/mappings/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public MappingItemResponse addItem(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody MappingItemCreateRequest request) {
        return mappingDefService.addItem(id, request);
    }

    @Operation(summary = "更新映射行",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/mappings/{id}/items/{itemId}")
    public MappingItemResponse updateItem(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "映射行 ID", example = "10") @PathVariable Long itemId,
            @Valid @RequestBody MappingItemUpdateRequest request) {
        return mappingDefService.updateItem(id, itemId, request);
    }

    @Operation(summary = "删除映射行")
    @DeleteMapping("/mappings/{id}/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteItem(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "映射行 ID", example = "10") @PathVariable Long itemId) {
        mappingDefService.deleteItem(id, itemId);
    }

    @Operation(summary = "校验映射定义完整性",
            description = "只校验不落库（为冻结前校验预留）：覆盖有效期、取值方式联动缺失与重复目标列，"
                    + "返回命中的校验错误明细（valid=false 时 errors 非空）。")
    @PostMapping("/mappings/{id}/validate")
    public MappingValidationResponse validate(
            @Parameter(description = "映射定义 ID", example = "1") @PathVariable Long id) {
        return mappingDefService.validate(id);
    }
}
