package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.VoucherTemplateService;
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
 * 凭证表端点（概要设计 §10.3 主数据 {@code /voucher-templates}）——P2-04 头行结构维护。
 *
 * <p>头：分页 {@code page/pageSize} + code/name 模糊；创建/更新/删除；
 * 更新携带 {@code rowVersion} 乐观锁（冲突 409）。
 *
 * <p>字段行为子资源：{@code GET/POST /api/v1/voucher-templates/{id}/fields}、
 * {@code PUT/DELETE /api/v1/voucher-templates/{id}/fields/{fieldId}}。
 */
@Tag(name = "voucher-templates", description = "主数据 · 凭证表")
@RestController
@RequestMapping("/api/v1/voucher-templates")
@Validated
public class VoucherTemplateController {

    /** 凭证表列表可排序字段白名单（{@code GET /api/v1/voucher-templates}） */
    static final List<String> VOUCHER_TEMPLATE_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final VoucherTemplateService voucherTemplateService;

    public VoucherTemplateController(VoucherTemplateService voucherTemplateService) {
        this.voucherTemplateService = voucherTemplateService;
    }

    @Operation(summary = "分页查询凭证表",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping
    public PageResponse<VoucherTemplateResponse> page(
            @Parameter(description = "凭证表编码模糊过滤", example = "PAY")
            @RequestParam(required = false) String code,
            @Parameter(description = "凭证表名称模糊过滤", example = "付款")
            @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, VOUCHER_TEMPLATE_SORT_FIELDS,
                "MD_SORT_FIELD_INVALID", "MD_SORT_ORDER_INVALID");
        return voucherTemplateService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建凭证表",
            description = "status 缺省 DRAFT（DRAFT/FROZEN/DISABLED）；code 全局唯一，冲突返回 409。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public VoucherTemplateResponse create(@Valid @RequestBody VoucherTemplateCreateRequest request) {
        return voucherTemplateService.create(request);
    }

    @Operation(summary = "查询凭证表详情")
    @GetMapping("/{id}")
    public VoucherTemplateResponse get(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id) {
        return voucherTemplateService.get(id);
    }

    @Operation(summary = "更新凭证表",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/{id}")
    public VoucherTemplateResponse update(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody VoucherTemplateUpdateRequest request) {
        return voucherTemplateService.update(id, request);
    }

    @Operation(summary = "删除凭证表",
            description = "同时删除其全部字段行；被下游配置引用的删除保护在 P2 后续补齐。")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id) {
        voucherTemplateService.delete(id);
    }

    // ===== 字段行子资源 =====

    @Operation(summary = "冻结凭证表",
            description = "状态迁移 CAS：DRAFT → FROZEN（rowVersion 前置），影响行数 0 即 409；"
                    + "冻结后内容不可变，手工凭证方可引用该凭证表（P2-04 补交付/M4 收口）；"
                    + "解冻因「被会计事件冻结快照引用」的约束语义未定暂不交付（P5 立项）。")
    @PutMapping("/{id}/freeze")
    public VoucherTemplateResponse freeze(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody VoucherTemplateStatusRequest request) {
        return voucherTemplateService.freeze(id, request);
    }

    @Operation(summary = "查询凭证表的字段行列表",
            description = "按显示顺序、字段编码升序返回全部字段行。")
    @GetMapping("/{id}/fields")
    public List<VoucherTemplateFieldResponse> listFields(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id) {
        return voucherTemplateService.listFields(id);
    }

    @Operation(summary = "新增字段行",
            description = "同凭证表内 fieldCode 唯一，冲突返回 409。")
    @PostMapping("/{id}/fields")
    @ResponseStatus(HttpStatus.CREATED)
    public VoucherTemplateFieldResponse addField(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody VoucherTemplateFieldCreateRequest request) {
        return voucherTemplateService.addField(id, request);
    }

    @Operation(summary = "更新字段行",
            description = "命令携带 rowVersion 乐观锁：前置版本不匹配返回 409。")
    @PutMapping("/{id}/fields/{fieldId}")
    public VoucherTemplateFieldResponse updateField(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "字段行 ID", example = "10") @PathVariable Long fieldId,
            @Valid @RequestBody VoucherTemplateFieldUpdateRequest request) {
        return voucherTemplateService.updateField(id, fieldId, request);
    }

    @Operation(summary = "删除字段行",
            description = "本期无引用校验，直接物理删除（引用约束在 P2 后续补齐）。")
    @DeleteMapping("/{id}/fields/{fieldId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteField(
            @Parameter(description = "凭证表 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "字段行 ID", example = "10") @PathVariable Long fieldId) {
        voucherTemplateService.deleteField(id, fieldId);
    }
}
