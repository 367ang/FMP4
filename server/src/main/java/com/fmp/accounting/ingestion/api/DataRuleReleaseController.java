package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.DataRuleReleaseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 数据规则发布端点（P3-06，概要设计 §10.3 数据配置）。
 *
 * <p>发布生命周期与接口发布（#7）同款：{@code POST /{id}/publish} 发布（DRAFT→FROZEN，
 * 生成不可变快照）；{@code POST /{id}/unfreeze} 解冻（FROZEN/DISABLED→DRAFT，原地 CAS，
 * 不新建行）；{@code POST /{id}/disable} 停用（FROZEN→DISABLED）；
 * {@code GET /{id}/versions} 版本历史（rule_release 快照，config_type='data_rule'）；
 * {@code POST /{id}/validate} 校验预览（只校验不落库）。
 * 状态迁移均走前置状态 + row_version 条件更新，前置不符或版本冲突返回 409（账务红线第 5 条）。
 */
@Tag(name = "data-rules", description = "数据配置 · 数据规则")
@RestController
@RequestMapping("/api/v1/data-rules")
@Validated
public class DataRuleReleaseController {

    private final DataRuleReleaseService dataRuleReleaseService;

    public DataRuleReleaseController(DataRuleReleaseService dataRuleReleaseService) {
        this.dataRuleReleaseService = dataRuleReleaseService;
    }

    @Operation(summary = "发布数据规则",
            description = "发布前执行全量校验（字段完整性、目标必输字段、引用有效性与类型相容），"
                    + "未通过返回 422 与 details.errors 明细；生成不可变 rule_release 快照"
                    + "（config_type='data_rule'，内联筛选组树/映射/值集/接口绑定/目标结构与内容哈希），"
                    + "状态 CAS 迁移 DRAFT→FROZEN；重复发布或非 DRAFT 返回 409。")
    @PostMapping("/{id}/publish")
    public DataRuleVersionResponse publish(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) DataRuleActionRequest request) {
        return dataRuleReleaseService.publish(id, request == null ? null : request.operator());
    }

    @Operation(summary = "解冻数据规则回草稿",
            description = "状态 CAS 原地迁移 FROZEN→DRAFT 或 DISABLED→DRAFT（停用规则重新编辑的唯一路径），"
                    + "不新建行，历史内容由发布快照保留；未发布/未停用或版本冲突返回 409。")
    @PostMapping("/{id}/unfreeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfreeze(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        dataRuleReleaseService.unfreeze(id);
    }

    @Operation(summary = "停用数据规则",
            description = "状态 CAS 迁移 FROZEN→DISABLED，停用后不再被执行批次选择；仅已发布规则可停用。")
    @PostMapping("/{id}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        dataRuleReleaseService.disable(id);
    }

    @Operation(summary = "查询数据规则发布版本历史",
            description = "返回全部发布快照（version_no 倒序），首项为当前生效版本；内容与依赖快照只读。")
    @GetMapping("/{id}/versions")
    public List<DataRuleVersionResponse> versions(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        return dataRuleReleaseService.listVersions(id);
    }

    @Operation(summary = "校验预览数据规则",
            description = "执行与发布前完全相同的完整性校验（只校验不落库、不迁移状态），"
                    + "返回 valid 与 errors[targetField/rule/message] 完整明细。")
    @PostMapping("/{id}/validate")
    public DataRuleValidateResponse validate(
            @Parameter(description = "数据规则 ID", example = "1") @PathVariable Long id) {
        return dataRuleReleaseService.validate(id);
    }
}
