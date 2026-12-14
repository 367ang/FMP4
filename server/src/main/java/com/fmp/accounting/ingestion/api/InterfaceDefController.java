package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.InterfaceDefService;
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
 * 接口定义端点（概要设计 §10.3 数据配置 {@code /interfaces}）——P3-05 头行结构维护。
 *
 * <p>头：分页 {@code page/pageSize} + code/name 模糊；创建/更新/删除；
 * 创建携带 {@code requestId} 幂等，更新携带 {@code rowVersion} 乐观锁（冲突 409）。
 * 一期仅 DRAFT 草稿维护，发布流转归后续票。
 *
 * <p>字段行为子资源：{@code GET/POST /api/v1/interfaces/{id}/fields}、
 * {@code PUT/DELETE /api/v1/interfaces/{id}/fields/{fieldId}}。
 */
@Tag(name = "interfaces", description = "数据配置 · 接口定义")
@RestController
@RequestMapping("/api/v1/interfaces")
@Validated
public class InterfaceDefController {

    /** 接口列表可排序字段白名单（{@code GET /api/v1/interfaces}） */
    static final List<String> INTERFACE_DEF_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final InterfaceDefService interfaceDefService;

    public InterfaceDefController(InterfaceDefService interfaceDefService) {
        this.interfaceDefService = interfaceDefService;
    }

    @Operation(summary = "分页查询接口",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping
    public PageResponse<InterfaceDefResponse> page(
            @Parameter(description = "接口编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String code,
            @Parameter(description = "接口名称模糊过滤", example = "付款")
            @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, INTERFACE_DEF_SORT_FIELDS,
                "ING_SORT_FIELD_INVALID", "ING_SORT_ORDER_INVALID");
        return interfaceDefService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建接口",
            description = "status 缺省 DRAFT（DRAFT/FROZEN/DISABLED，FROZEN 语义为已发布）；code 全局唯一，冲突返回 409。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InterfaceDefResponse create(@Valid @RequestBody InterfaceDefCreateRequest request) {
        return interfaceDefService.create(request);
    }

    @Operation(summary = "查询接口详情")
    @GetMapping("/{id}")
    public InterfaceDefResponse get(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        return interfaceDefService.get(id);
    }

    @Operation(summary = "更新接口",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409；仅 DRAFT 可编辑。")
    @PutMapping("/{id}")
    public InterfaceDefResponse update(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody InterfaceDefUpdateRequest request) {
        return interfaceDefService.update(id, request);
    }

    @Operation(summary = "删除接口",
            description = "同时删除其全部字段行；已有发布版本历史或已被数据规则绑定的接口不可删除"
                    + "（409 ING_INTERFACE_HAS_VERSIONS / ING_INTERFACE_BOUND_BY_DATA_RULE）。")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        interfaceDefService.delete(id);
    }

    // ===== 字段行子资源 =====

    @Operation(summary = "查询接口的字段行列表",
            description = "按显示顺序、字段编码升序返回全部字段行（含头/行范围与业务唯一键声明）。")
    @GetMapping("/{id}/fields")
    public List<InterfaceFieldDefResponse> listFields(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        return interfaceDefService.listFields(id);
    }

    @Operation(summary = "新增字段行",
            description = "同接口内 fieldCode 唯一、业务唯一键序号唯一，冲突返回 409。")
    @PostMapping("/{id}/fields")
    @ResponseStatus(HttpStatus.CREATED)
    public InterfaceFieldDefResponse addField(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody InterfaceFieldDefCreateRequest request) {
        return interfaceDefService.addField(id, request);
    }

    @Operation(summary = "更新字段行",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409；仅 DRAFT 接口可编辑。")
    @PutMapping("/{id}/fields/{fieldId}")
    public InterfaceFieldDefResponse updateField(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "字段行 ID", example = "10") @PathVariable Long fieldId,
            @Valid @RequestBody InterfaceFieldDefUpdateRequest request) {
        return interfaceDefService.updateField(id, fieldId, request);
    }

    @Operation(summary = "删除字段行",
            description = "本期无引用校验，直接物理删除（引用约束在后续票补齐）。")
    @DeleteMapping("/{id}/fields/{fieldId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteField(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "字段行 ID", example = "10") @PathVariable Long fieldId) {
        interfaceDefService.deleteField(id, fieldId);
    }
}
