package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.domain.ViewColumn;
import com.fmp.accounting.rule.service.AccountingEventService;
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
 * 会计事件端点（P4-02BE）：事件与子事件 CRUD + 冲销事件三属性 + 冻结/解冻 + 校验/版本历史。
 *
 * <p>事件与来源一对一；冲销事件（基于原单冲销）不配置分类与分录规则（后端约束在
 * 分类/分录端点拒绝引用冲销事件，包 03 落地）；字段选择走视图列元数据（{@code /view-columns}），
 * 不手输列名。前端页（02FE）按本契约经 openapi-typescript 生成类型后实现。
 */
@Tag(name = "accounting-events", description = "会计配置 · 会计事件")
@RestController
@RequestMapping("/api/v1")
@Validated
public class AccountingEventController {

    /** 会计事件列表可排序字段白名单（{@code GET /api/v1/accounting-events}） */
    static final List<String> ACCOUNTING_EVENT_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final AccountingEventService accountingEventService;

    public AccountingEventController(AccountingEventService accountingEventService) {
        this.accountingEventService = accountingEventService;
    }

    @Operation(summary = "分页查询会计事件",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping("/accounting-events")
    public PageResponse<AccountingEventResponse> page(
            @Parameter(description = "编码模糊过滤", example = "EV-PAY")
            @RequestParam(required = false) String code,
            @Parameter(description = "名称模糊过滤", example = "付款")
            @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, ACCOUNTING_EVENT_SORT_FIELDS,
                "RULE_SORT_FIELD_INVALID", "RULE_SORT_ORDER_INVALID");
        return accountingEventService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "查询会计事件来源逻辑视图的列元数据",
            description = "字段选择走元数据（不手输列名）：返回视图列名与数据类型；视图须在 v_tgt_* 白名单内。")
    @GetMapping("/accounting-events/view-columns")
    public List<ViewColumn> viewColumns(
            @Parameter(description = "逻辑视图名（v_tgt_*）", example = "v_tgt_pay_order")
            @RequestParam String baseView) {
        return accountingEventService.listViewColumns(baseView);
    }

    @Operation(summary = "创建会计事件",
            description = "一律 DRAFT；事件与来源一对一（同一来源仅一个事件）；绑定身份一经创建不可变；"
                    + "字段映射须存在于来源视图列；冲销事件须提供正向事件引用与关联键映射；"
                    + "code 全局唯一冲突 409；requestId 幂等重放返回首次结果。")
    @PostMapping("/accounting-events")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountingEventResponse create(@Valid @RequestBody AccountingEventCreateRequest request) {
        return accountingEventService.create(request);
    }

    @Operation(summary = "查询会计事件详情（含子事件）")
    @GetMapping("/accounting-events/{id}")
    public AccountingEventResponse get(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id) {
        return accountingEventService.get(id);
    }

    @Operation(summary = "更新会计事件",
            description = "仅 DRAFT 可编辑（FROZEN 内容不可变）；命令携带 rowVersion 乐观锁，冲突 409；"
                    + "eventSourceId 为绑定身份不在更新范围。")
    @PutMapping("/accounting-events/{id}")
    public AccountingEventResponse update(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody AccountingEventUpdateRequest request) {
        return accountingEventService.update(id, request);
    }

    @Operation(summary = "删除会计事件",
            description = "仅 DRAFT 可删；FROZEN 拒绝（409）；被冲销事件引用（正向事件）拒绝（409）；先删子事件。")
    @DeleteMapping("/accounting-events/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id) {
        accountingEventService.delete(id);
    }

    @Operation(summary = "新增子事件",
            description = "所属事件仅 DRAFT 可编辑；名称事件内唯一（冲突 409）；字段映射须存在于来源视图列；"
                    + "公司段字段一期单组织可空。")
    @PostMapping("/accounting-events/{id}/sub-events")
    @ResponseStatus(HttpStatus.CREATED)
    public SubEventResponse addSubEvent(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody SubEventCreateRequest request) {
        return accountingEventService.addSubEvent(id, request);
    }

    @Operation(summary = "更新子事件",
            description = "所属事件仅 DRAFT 可编辑；命令携带 rowVersion 乐观锁，冲突 409。")
    @PutMapping("/accounting-events/{id}/sub-events/{subEventId}")
    public SubEventResponse updateSubEvent(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "子事件 ID", example = "1") @PathVariable Long subEventId,
            @Valid @RequestBody SubEventUpdateRequest request) {
        return accountingEventService.updateSubEvent(id, subEventId, request);
    }

    @Operation(summary = "删除子事件",
            description = "所属事件仅 DRAFT 可删除。")
    @DeleteMapping("/accounting-events/{id}/sub-events/{subEventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSubEvent(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "子事件 ID", example = "1") @PathVariable Long subEventId) {
        accountingEventService.deleteSubEvent(id, subEventId);
    }

    @Operation(summary = "冻结前校验（无副作用）",
            description = "概要设计 §5.3 完整性：来源一对一、账务字段存在于来源视图、子事件非空且字段完整、"
                    + "有效期合法；冲销事件：正向事件引用存在且已冻结且非冲销事件、关联键两侧字段存在于"
                    + "各自逻辑视图且类型相容、无借贷结构校验（复制语义保证结构恒成立）。")
    @PostMapping("/accounting-events/{id}/validate")
    public AccountingEventValidationResponse validate(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id) {
        List<String> errors = accountingEventService.validate(id);
        return new AccountingEventValidationResponse(errors.isEmpty(), errors);
    }

    @Operation(summary = "冻结",
            description = "冻结前完整性校验未通过返回 422（details.errors 明细）；通过则状态 CAS（DRAFT→FROZEN）"
                    + "并写 rule_release 不可变快照（config_type='accounting_event'，三属性连同子事件内联，"
                    + "来源视图列元数据与正向事件关键属性内联 dependency_json）。")
    @PostMapping("/accounting-events/{id}/freeze")
    public ReleaseResponse freeze(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) AccountingEventActionRequest request) {
        return accountingEventService.freeze(id, request == null ? null : request.operator());
    }

    @Operation(summary = "解冻",
            description = "状态 CAS（FROZEN→DRAFT，原地解冻）；冻结内容已由快照保留，历史版本可查。")
    @PostMapping("/accounting-events/{id}/unfreeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfreeze(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) AccountingEventActionRequest request) {
        accountingEventService.unfreeze(id, request == null ? null : request.operator());
    }

    @Operation(summary = "查询冻结快照版本历史",
            description = "version_no 倒序（最新在前）；快照不可变，历史版本保留可查（账务红线第 4 条）。")
    @GetMapping("/accounting-events/{id}/releases")
    public List<ReleaseResponse> releases(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long id) {
        return accountingEventService.listReleases(id);
    }
}
