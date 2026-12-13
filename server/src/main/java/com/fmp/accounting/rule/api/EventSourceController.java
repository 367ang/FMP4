package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.EventSourceService;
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
 * 事件来源端点（P4-01BE）：两模式 CRUD + 冻结/解冻 + 校验/样本预览 + 快照版本。
 *
 * <p>模式一（TARGET_TABLE）：绑定 v_tgt_* 逻辑视图 + 可选筛选条件（经既有 FilterEvaluator
 * 结构化 AST 解释）；模式二（SQL_VIEW）：基准视图 + 受限 SQL（安全框架 8 项，概要设计 §5.4）。
 * 冻结写 rule_release 不可变快照（config_type='event_source'，模式二 SQL 文本与哈希内联）。
 *
 * <p>前端页（01FE）按本契约经 openapi-typescript 生成类型后实现；条件树复用条件组组件。
 */
@Tag(name = "event-sources", description = "会计配置 · 事件来源")
@RestController
@RequestMapping("/api/v1")
@Validated
public class EventSourceController {

    /** 事件来源列表可排序字段白名单（{@code GET /api/v1/event-sources}） */
    static final List<String> EVENT_SOURCE_SORT_FIELDS =
            List.of("code", "name", "status", "rowVersion", "updatedAt");

    private final EventSourceService eventSourceService;

    public EventSourceController(EventSourceService eventSourceService) {
        this.eventSourceService = eventSourceService;
    }

    @Operation(summary = "分页查询事件来源",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。"
                    + "排序（ADR-0010）：sortField（enum 白名单，非法 400）+ sortOrder（asc|desc）；"
                    + "只传 sortField 默认升序，全空 = 默认编码序。")
    @GetMapping("/event-sources")
    public PageResponse<EventSourceResponse> page(
            @Parameter(description = "编码模糊过滤", example = "ES-PAY")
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
        var sort = ListSortSupport.requireSort(sortField, sortOrder, EVENT_SOURCE_SORT_FIELDS,
                "RULE_SORT_FIELD_INVALID", "RULE_SORT_ORDER_INVALID");
        return eventSourceService.page(code, name, sort.sortField(), sort.sortOrder(), pageRequest);
    }

    @Operation(summary = "创建事件来源",
            description = "一律 DRAFT；绑定身份（sourceMode/targetType/baseView）一经创建不可变；"
                    + "模式二保存前执行受限 SQL 静态校验与 EXPLAIN（安全框架 8 项）；"
                    + "code 全局唯一冲突 409；requestId 幂等重放返回首次结果。")
    @PostMapping("/event-sources")
    @ResponseStatus(HttpStatus.CREATED)
    public EventSourceResponse create(@Valid @RequestBody EventSourceCreateRequest request) {
        return eventSourceService.create(request);
    }

    @Operation(summary = "查询事件来源详情")
    @GetMapping("/event-sources/{id}")
    public EventSourceResponse get(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id) {
        return eventSourceService.get(id);
    }

    @Operation(summary = "更新事件来源",
            description = "仅 DRAFT 可编辑（FROZEN 内容不可变）；命令携带 rowVersion 乐观锁，冲突 409；"
                    + "绑定身份不在更新范围；模式二改 SQL 时重新静态校验。")
    @PutMapping("/event-sources/{id}")
    public EventSourceResponse update(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody EventSourceUpdateRequest request) {
        return eventSourceService.update(id, request);
    }

    @Operation(summary = "删除事件来源",
            description = "仅 DRAFT 可删；FROZEN 拒绝（409）。")
    @DeleteMapping("/event-sources/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id) {
        eventSourceService.delete(id);
    }

    @Operation(summary = "冻结前校验（无副作用）",
            description = "模式一：基准视图白名单 + 筛选组存在；模式二：受限 SQL 全链（静态语法/表白名单/"
                    + "基准视图锚定/EXPLAIN 代价上限/基准表主键列/1:1 不扇出探测）。返回校验明细。")
    @PostMapping("/event-sources/{id}/validate")
    public EventSourceValidationResponse validate(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id) {
        List<String> errors = eventSourceService.validate(id);
        return new EventSourceValidationResponse(errors.isEmpty(), errors);
    }

    @Operation(summary = "样本预览（只读事务，不写正式账）",
            description = "模式一：基准视图样本行 + 筛选条件内存求值过滤；模式二：受限 SQL 经只读账号/只读事务/"
                    + "语句超时/行数上限执行，外部参数仅绑定变量。")
    @PostMapping("/event-sources/{id}/preview")
    public EventSourcePreviewResponse preview(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody EventSourcePreviewRequest request) {
        return eventSourceService.preview(id, request);
    }

    @Operation(summary = "冻结",
            description = "冻结前完整性校验未通过返回 422（details.errors 明细）；通过则状态 CAS（DRAFT→FROZEN）"
                    + "并写 rule_release 不可变快照（config_type='event_source'，模式二 SQL 文本与 SHA-256 哈希内联）。")
    @PostMapping("/event-sources/{id}/freeze")
    public ReleaseResponse freeze(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) EventSourceActionRequest request) {
        return eventSourceService.freeze(id, request == null ? null : request.operator());
    }

    @Operation(summary = "解冻",
            description = "状态 CAS（FROZEN→DRAFT，原地解冻）；冻结内容已由快照保留，历史版本可查。")
    @PostMapping("/event-sources/{id}/unfreeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfreeze(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) EventSourceActionRequest request) {
        eventSourceService.unfreeze(id, request == null ? null : request.operator());
    }

    @Operation(summary = "查询冻结快照版本历史",
            description = "version_no 倒序（最新在前）；快照不可变，历史版本保留可查（账务红线第 4 条）。")
    @GetMapping("/event-sources/{id}/releases")
    public List<ReleaseResponse> releases(
            @Parameter(description = "事件来源 ID", example = "1") @PathVariable Long id) {
        return eventSourceService.listReleases(id);
    }
}
