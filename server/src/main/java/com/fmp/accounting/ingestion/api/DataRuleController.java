package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.DataRuleService;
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
 * 数据规则端点（P3-06，概要设计 §10.3 数据配置）——头 CRUD + 字段传递行 CRUD。
 *
 * <p>头：分页 {@code page/pageSize} + code/name 模糊；创建/更新/删除。
 * {@code interfaceId} 与 {@code targetType} 为绑定身份：仅在创建命令中出现，
 * 一经创建不可变（issue #10 验收项 3）；创建携带 {@code requestId} 幂等，
 * 更新携带 {@code rowVersion} 乐观锁（冲突 409）。
 *
 * <p>字段传递行为子资源：{@code GET/POST /api/v1/data-rules/{id}/fields}、
 * {@code PUT/DELETE /api/v1/data-rules/{id}/fields/{fieldId}}。
 * 发布生命周期（publish/unfreeze/disable/versions/validate）见
 * {@link DataRuleReleaseController}。
 */
@Tag(name = "data-rules", description = "数据配置 · 数据规则")
@RestController
@RequestMapping("/api/v1/data-rules")
@Validated
public class DataRuleController {

    /** 数据规则列表可排序字段白名单（{@code GET /api/v1/data-rules}） */
    static final List<String> DATA_RULE_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final DataRuleService dataRuleService;

    public DataRuleController(DataRuleService dataRuleService) {
        this.dataRuleService = dataRuleService;
    }

    @Operation(summary = "分页查询数据规则",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping
    public PageResponse<DataRuleResponse> page(
            @Parameter(description = "数据规则编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String code,
            @Parameter(description = "数据规则名称模糊过滤", example = "付款")
            @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, DATA_RULE_SORT_FIELDS,
                "ING_SORT_FIELD_INVALID", "ING_SORT_ORDER_INVALID");
        return dataRuleService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建数据规则",
            description = "status 缺省 DRAFT（DRAFT/FROZEN/DISABLED，FROZEN 语义为已发布）；绑定接口与目标类型为绑定身份，创建后不可变；"
                    + "code 全局唯一冲突返回 409；绑定接口不存在返回 404、筛选门控条件组不存在返回 422。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DataRuleResponse create(@Valid @RequestBody DataRuleCreateRequest request) {
        return dataRuleService.create(request);
    }

    @Operation(summary = "查询数据规则详情")
    @GetMapping("/{id}")
    public DataRuleResponse get(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        return dataRuleService.get(id);
    }

    @Operation(summary = "更新数据规则",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409；仅 DRAFT 可编辑。"
                    + "绑定身份（interfaceId/targetType）不可变：更新请求不含二者；筛选门控/更新方式等其余内容经发布新版本调整。")
    @PutMapping("/{id}")
    public DataRuleResponse update(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody DataRuleUpdateRequest request) {
        return dataRuleService.update(id, request);
    }

    @Operation(summary = "删除数据规则",
            description = "同时删除其全部字段行；仅 DRAFT 可删除；已有发布版本历史（rule_release 快照）的规则不可删除（409 ING_DATA_RULE_HAS_VERSIONS）。")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        dataRuleService.delete(id);
    }

    // ===== 字段传递行子资源 =====

    @Operation(summary = "查询数据规则的字段传递行列表",
            description = "按显示顺序、目标字段升序返回全部字段行。")
    @GetMapping("/{id}/fields")
    public List<DataRuleFieldResponse> listFields(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        return dataRuleService.listFields(id);
    }

    @Operation(summary = "新增字段传递行",
            description = "目标字段须在 filter_field_meta 白名单；SOURCE_FIELD 来源字段须存在于绑定接口且类型相容"
                    + "（允许同型直传、NUMBER→DECIMAL、CHAR→DECIMAL、CHAR→DATE）；CONSTANT 按目标类型解析；"
                    + "MAPPING 映射须存在且未停用；违反返回 422 与 details.errors 完整明细。"
                    + "目标字段同规则内唯一、SOURCE_FIELD 来源字段编码同规则内唯一，冲突返回 409。")
    @PostMapping("/{id}/fields")
    @ResponseStatus(HttpStatus.CREATED)
    public DataRuleFieldResponse addField(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody DataRuleFieldCreateRequest request) {
        return dataRuleService.addField(id, request);
    }

    @Operation(summary = "更新字段传递行",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409；仅 DRAFT 规则可编辑。校验口径同新增。")
    @PutMapping("/{id}/fields/{fieldId}")
    public DataRuleFieldResponse updateField(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "字段行 ID", example = "10") @PathVariable Long fieldId,
            @Valid @RequestBody DataRuleFieldUpdateRequest request) {
        return dataRuleService.updateField(id, fieldId, request);
    }

    @Operation(summary = "删除字段传递行",
            description = "直接物理删除；发布前完整性校验会拦截目标必输字段缺失。")
    @DeleteMapping("/{id}/fields/{fieldId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteField(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "字段行 ID", example = "10") @PathVariable Long fieldId) {
        dataRuleService.deleteField(id, fieldId);
    }
}
