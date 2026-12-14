package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.ValueSetService;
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
 * 值集端点（概要设计 §10.3 主数据 {@code /value-sets}）——P1-04-a 契约示例 + P2-03 值项维护 + P2-08 引用/停用/删除。
 *
 * <p>体现实约定：分页 {@code page/pageSize} + 分页响应包裹；创建携带 {@code requestId} 幂等；
 * 响应携带 {@code version} 供后续更新乐观锁（冲突 409）。
 *
 * <p>值项为子资源：{@code GET/POST /api/v1/value-sets/{id}/items}、
 * {@code PUT/DELETE /api/v1/value-sets/{id}/items/{itemId}}。
 *
 * <p>P2-08：{@code GET /api/v1/value-sets/{id}/references} 引用查询（当前恒为空）、
 * {@code PUT /api/v1/value-sets/{id}/disable|enable} 停用/启用（状态迁移 CAS）、
 * {@code DELETE /api/v1/value-sets/{id}} 删除（被引用 409 拒绝）。
 */
@Tag(name = "value-sets", description = "主数据 · 值集")
@RestController
@RequestMapping("/api/v1/value-sets")
@Validated
public class ValueSetController {

    /** 值集列表可排序字段白名单（{@code GET /api/v1/value-sets}；status 为停用态，按 effective_to 派生） */
    static final List<String> VALUE_SET_SORT_FIELDS =
            List.of("code", "name", "definitionType", "status", "version", "updatedAt");

    private final ValueSetService valueSetService;

    public ValueSetController(ValueSetService valueSetService) {
        this.valueSetService = valueSetService;
    }

    @Operation(summary = "分页查询值集",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；codeLike 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping
    public PageResponse<ValueSetResponse> page(
            @Parameter(description = "编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String codeLike,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/definitionType/"
                    + "status/version/updatedAt；status 为停用态（按 effective_to 派生）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "definitionType", "status", "version", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, VALUE_SET_SORT_FIELDS,
                "MD_SORT_FIELD_INVALID", "MD_SORT_ORDER_INVALID");
        return valueSetService.page(codeLike, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建值集（幂等）",
            description = "命令携带 requestId：同一 requestId 重复提交返回首次创建结果；"
                    + "requestId 不同而 code 已存在返回 409。definitionType 缺省 FREE。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ValueSetResponse create(@Valid @RequestBody ValueSetCreateRequest request) {
        return valueSetService.create(request);
    }

    // ===== P2-03 值项子资源 =====

    @Operation(summary = "查询值集的值项列表",
            description = "按显示顺序、编码升序返回全部值项。")
    @GetMapping("/{id}/items")
    public List<ValueSetItemResponse> listItems(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id) {
        return valueSetService.listItems(id);
    }

    @Operation(summary = "新增值项",
            description = "同值集内 itemCode 唯一，冲突返回 409。")
    @PostMapping("/{id}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public ValueSetItemResponse addItem(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody ValueSetItemCreateRequest request) {
        return valueSetService.addItem(id, request);
    }

    @Operation(summary = "更新值项",
            description = "命令携带 version 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/{id}/items/{itemId}")
    public ValueSetItemResponse updateItem(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "值项 ID", example = "10") @PathVariable Long itemId,
            @Valid @RequestBody ValueSetItemUpdateRequest request) {
        return valueSetService.updateItem(id, itemId, request);
    }

    @Operation(summary = "删除值项",
            description = "本期无引用校验，直接物理删除（引用约束在 P2-08 补齐）。")
    @DeleteMapping("/{id}/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteItem(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "值项 ID", example = "10") @PathVariable Long itemId) {
        valueSetService.deleteItem(id, itemId);
    }

    // ===== P2-08 引用查询与停用/删除约束 =====

    @Operation(summary = "查询值集的引用方清单",
            description = "列出引用该值集的配置对象与版本。P2 阶段值集尚无真实引用方，恒返回空列表；"
                    + "P3 数据规则/映射接入后返回真实引用。")
    @GetMapping("/{id}/references")
    public List<ValueSetReferenceResponse> listReferences(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id) {
        return valueSetService.listReferences(id);
    }

    @Operation(summary = "停用值集",
            description = "状态迁移 CAS：effective_to 置为当日（PRD §4.4 截止日期），版本 + 1；"
                    + "重复停用或版本不匹配返回 409。停用后不再被新配置引用（P3 接入真实引用方后生效）。")
    @PutMapping("/{id}/disable")
    public ValueSetResponse disable(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody ValueSetStatusRequest request) {
        return valueSetService.disable(id, request);
    }

    @Operation(summary = "启用值集",
            description = "状态迁移 CAS：清空 effective_to 恢复长期有效，版本 + 1；"
                    + "未停用或版本不匹配返回 409。")
    @PutMapping("/{id}/enable")
    public ValueSetResponse enable(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody ValueSetStatusRequest request) {
        return valueSetService.enable(id, request);
    }

    @Operation(summary = "删除值集",
            description = "被引用的值集不可物理删除（409，概要设计 §5.3）；无引用才允许删除，"
                    + "并级联删除其全部值项。")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "值集 ID", example = "1") @PathVariable Long id) {
        valueSetService.delete(id);
    }
}
