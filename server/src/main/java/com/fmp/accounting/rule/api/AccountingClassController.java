package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.AccountingClassService;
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
 * 会计分类与分录规则端点（P4-03BE）：场景分类 CRUD/复制/停用/删除 + 分录规则与取值行 +
 * 冻结前校验 + 样本预览（不写正式账）。
 *
 * <p>冲销事件不出现分类/分录规则配置入口（后端约束：分类创建拒绝引用冲销事件，与 02FE
 * 前端约束双重）；分类/规则无独立冻结——事件级冻结产品抓手（概要设计 §5.2），事件冻结时
 * 全部非停用分类连同比录取值内联进 rule_release（AccountingEventService.freeze）。
 */
@Tag(name = "accounting-classes", description = "会计配置 · 会计分类与分录规则")
@RestController
@RequestMapping("/api/v1")
@Validated
public class AccountingClassController {

    /** 会计分类列表可排序字段白名单（{@code GET /api/v1/accounting-classes}） */
    static final List<String> ACCOUNTING_CLASS_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final AccountingClassService accountingClassService;

    public AccountingClassController(AccountingClassService accountingClassService) {
        this.accountingClassService = accountingClassService;
    }

    @Operation(summary = "分页查询会计分类",
            description = "分页参数 page/pageSize；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping("/accounting-classes")
    public PageResponse<AccountingClassResponse> page(
            @Parameter(description = "编码模糊过滤") @RequestParam(required = false) String code,
            @Parameter(description = "名称模糊过滤") @RequestParam(required = false) String name,
            @Parameter(description = "排序字段（enum 白名单，非法 400）：code/name/status/rowVersion/updatedAt；"
                    + "只传 sortField 默认升序，全空 = 默认编码序",
                    schema = @Schema(allowableValues = {"code", "name", "status", "rowVersion", "updatedAt"}))
            @RequestParam(required = false) String sortField,
            @Parameter(description = "排序方向（须与 sortField 同时提供）",
                    schema = @Schema(allowableValues = {"asc", "desc"}))
            @RequestParam(required = false) String sortOrder,
            @ParameterObject @Valid PageRequest pageRequest) {
        var sort = ListSortSupport.requireSort(sortField, sortOrder, ACCOUNTING_CLASS_SORT_FIELDS,
                "RULE_SORT_FIELD_INVALID", "RULE_SORT_ORDER_INVALID");
        return accountingClassService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建会计分类",
            description = "事件须存在且非冲销事件（冲销事件不配置分类/分录规则，后端约束）；"
                    + "子事件须属于该事件；绑定身份一经创建不可变；code 全局唯一冲突 409；requestId 幂等。")
    @PostMapping("/accounting-classes")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountingClassResponse create(@Valid @RequestBody AccountingClassCreateRequest request) {
        return accountingClassService.create(request);
    }

    @Operation(summary = "查询会计分类详情")
    @GetMapping("/accounting-classes/{id}")
    public AccountingClassResponse get(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id) {
        return accountingClassService.get(id);
    }

    @Operation(summary = "更新会计分类",
            description = "绑定身份（子事件/凭证表）保存后不可更改（BR-C3）；rowVersion 乐观锁冲突 409。")
    @PutMapping("/accounting-classes/{id}")
    public AccountingClassResponse update(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody AccountingClassUpdateRequest request) {
        return accountingClassService.update(id, request);
    }

    @Operation(summary = "停用/恢复会计分类",
            description = "CAS DRAFT→DISABLED（disable=true）或反向；停用后不被事件级快照内联，历史快照仍可读取。")
    @PostMapping("/accounting-classes/{id}/status")
    public void setStatus(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "true=停用，false=恢复") @RequestParam boolean disable) {
        accountingClassService.setStatus(id, disable);
    }

    @Operation(summary = "复制会计分类",
            description = "名称=原名称+_复制；规则与取值行全复制，复制后默认可修改状态（PRD §6.4）。")
    @PostMapping("/accounting-classes/{id}/copy")
    public AccountingClassResponse copy(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id) {
        return accountingClassService.copy(id);
    }

    @Operation(summary = "删除会计分类",
            description = "级联删规则与取值行（聚合根语义）；历史事件快照自包含不受影响。")
    @DeleteMapping("/accounting-classes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@Parameter(description = "分类 ID", example = "1") @PathVariable Long id) {
        accountingClassService.delete(id);
    }

    @Operation(summary = "冻结前校验（无副作用）",
            description = "至少一条非停用规则；凭证表全部必输字段均有取值逻辑（分类规则取值行并集覆盖，"
                    + "概要设计 §5.3）；映射引用有效。")
    @PostMapping("/accounting-classes/{id}/validate")
    public AccountingEventValidationResponse validate(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id) {
        List<String> errors = accountingClassService.validate(id);
        return new AccountingEventValidationResponse(errors.isEmpty(), errors);
    }

    @Operation(summary = "分类样本预览（不写正式账）",
            description = "从事件来源基准视图取样，按规则筛选命中生成凭证草稿值（SOURCE_FIELD/MAPPING/CONSTANT + 拼接 + 符号）。")
    @PostMapping("/accounting-classes/{id}/preview")
    public ClassPreviewResponse preview(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) ClassPreviewRequest request) {
        return accountingClassService.previewClass(id, request == null ? new ClassPreviewRequest(null) : request);
    }

    @Operation(summary = "事件级样本预览（不写正式账）",
            description = "模拟执行：场景分类命中（FilterEvaluator，零命中/多命中在 errors 明细标注，"
                    + "概要设计 §5.3 执行时记失败不取第一条）→ 命中分类规则取值生成凭证草稿。")
    @PostMapping("/accounting-events/{eventId}/preview")
    public EventClassPreviewResponse previewEvent(
            @Parameter(description = "会计事件 ID", example = "1") @PathVariable Long eventId,
            @Valid @RequestBody(required = false) EventClassPreviewRequest request) {
        return accountingClassService.preview(eventId,
                request == null ? new EventClassPreviewRequest(null) : request);
    }

    // ===== 规则（一行分录） =====

    @Operation(summary = "查询分类分录规则列表",
            description = "按 display_order、主键升序返回该分类全部规则行（含停用，停用行仅供编辑参考）。")
    @GetMapping("/accounting-classes/{id}/rules")
    public List<AccountingRuleResponse> listRules(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id) {
        return accountingClassService.getClassRules(id);
    }

    @Operation(summary = "新增会计规则（一行分录）",
            description = "分类存在且非停用；编码分类内唯一；筛选组存在（可空）；requestId 幂等。")
    @PostMapping("/accounting-classes/{id}/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountingRuleResponse addRule(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody AccountingRuleRequest request) {
        return accountingClassService.addRule(id, request);
    }

    @Operation(summary = "更新会计规则", description = "rowVersion 乐观锁冲突 409。")
    @PutMapping("/accounting-classes/{id}/rules/{ruleId}")
    public AccountingRuleResponse updateRule(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId,
            @Valid @RequestBody AccountingRuleRequest request) {
        return accountingClassService.updateRule(id, ruleId, request);
    }

    @Operation(summary = "复制会计规则",
            description = "名称=原名称+_复制；取值行全复制（PRD §6.4）。")
    @PostMapping("/accounting-classes/{id}/rules/{ruleId}/copy")
    public AccountingRuleResponse copyRule(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId) {
        return accountingClassService.copyRule(id, ruleId);
    }

    @Operation(summary = "停用/恢复会计规则", description = "CAS DRAFT→DISABLED 或反向。")
    @PostMapping("/accounting-classes/{id}/rules/{ruleId}/status")
    public void setRuleStatus(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId,
            @Parameter(description = "true=停用，false=恢复") @RequestParam boolean disable) {
        accountingClassService.setRuleStatus(id, ruleId, disable);
    }

    @Operation(summary = "删除会计规则", description = "级联删取值行。")
    @DeleteMapping("/accounting-classes/{id}/rules/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRule(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId) {
        accountingClassService.deleteRule(id, ruleId);
    }

    // ===== 取值行 =====

    @Operation(summary = "查询规则取值行列表",
            description = "按 concat_order、主键升序返回该规则的取值行；规则不属于该分类时 404。")
    @GetMapping("/accounting-classes/{id}/rules/{ruleId}/fields")
    public List<AccountingRuleFieldResponse> listRuleFields(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId) {
        return accountingClassService.getRuleFields(id, ruleId);
    }

    @Operation(summary = "新增取值行",
            description = "凭证表字段须存在（不手输）；取值方式与必填项相容（SOURCE_FIELD/MAPPING/CONSTANT）。")
    @PostMapping("/accounting-classes/{id}/rules/{ruleId}/fields")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountingRuleFieldResponse addFieldLine(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId,
            @Valid @RequestBody AccountingRuleFieldRequest request) {
        return accountingClassService.addFieldLine(id, ruleId, request);
    }

    @Operation(summary = "更新取值行", description = "rowVersion 乐观锁冲突 409。")
    @PutMapping("/accounting-classes/{id}/rules/{ruleId}/fields/{fieldId}")
    public AccountingRuleFieldResponse updateFieldLine(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId,
            @Parameter(description = "取值行 ID", example = "1") @PathVariable Long fieldId,
            @Valid @RequestBody AccountingRuleFieldRequest request) {
        return accountingClassService.updateFieldLine(id, ruleId, fieldId, request);
    }

    @Operation(summary = "删除取值行")
    @DeleteMapping("/accounting-classes/{id}/rules/{ruleId}/fields/{fieldId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFieldLine(
            @Parameter(description = "分类 ID", example = "1") @PathVariable Long id,
            @Parameter(description = "规则 ID", example = "1") @PathVariable Long ruleId,
            @Parameter(description = "取值行 ID", example = "1") @PathVariable Long fieldId) {
        accountingClassService.deleteFieldLine(id, ruleId, fieldId);
    }
}
