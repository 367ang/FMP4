package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.ConfigPreviewService;
import com.fmp.accounting.rule.service.ConfigValidateService;
import com.fmp.accounting.rule.service.RuleReleaseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 规则发布快照端点（P2-14：冻结生成快照 + 解冻复制草稿）。
 *
 * <p>单表模型：{@code POST /api/v1/releases/freeze} 对 filter_group/mapping_def 冻结并写
 * 不可变 {@code rule_release}；{@code POST /api/v1/releases/unfreeze} 解冻回 DRAFT（不新建行）；
 * {@code GET /api/v1/releases} 返回配置线全部快照（version_no 倒序）；
 * {@code POST /api/v1/releases/validate} 执行冻结前完整性校验（P2-16，只校验不落库）；
 * {@code POST /api/v1/releases/preview} 执行样本预览（P2-17，只读事务，不写任何表）。
 *
 * <p>运行时不得回查“当前最新”：P3/P4 执行批次显式引用 release_id（账务红线第 4 条）。
 */
@Tag(name = "releases", description = "规则配置 · 发布快照")
@RestController
@RequestMapping("/api/v1/releases")
@Validated
public class RuleReleaseController {

    private final RuleReleaseService ruleReleaseService;
    private final ConfigValidateService configValidateService;
    private final ConfigPreviewService configPreviewService;

    public RuleReleaseController(RuleReleaseService ruleReleaseService,
                                 ConfigValidateService configValidateService,
                                 ConfigPreviewService configPreviewService) {
        this.ruleReleaseService = ruleReleaseService;
        this.configValidateService = configValidateService;
        this.configPreviewService = configPreviewService;
    }

    @Operation(summary = "冻结配置生成不可变快照",
            description = "对 filter_group/mapping_def 执行冻结：打包 content_json/dependency_json、计算 content_hash，"
                    + "写 rule_release 并 CAS 迁移 status DRAFT→FROZEN；重复冻结返回 409。")
    @PostMapping("/freeze")
    @ResponseStatus(HttpStatus.CREATED)
    public ReleaseResponse freeze(@Valid @RequestBody ReleaseActionRequest request) {
        return ruleReleaseService.freeze(request.configType(), request.configId(), request.operator());
    }

    @Operation(summary = "冻结前完整性校验",
            description = "对 filter_group/mapping_def 执行 §5.3 冻结前完整性校验（只校验不落库），"
                    + "返回 valid 与 errors[path/rule/message] 明细；对象不存在返回 404。")
    @PostMapping("/validate")
    public ConfigValidationResponse validate(@Valid @RequestBody ReleaseActionRequest request) {
        return configValidateService.validate(request.configType(), request.configId());
    }

    @Operation(summary = "样本预览",
            description = "用一行样本记录解释 filter_group（命中结果 + 逐条件明细）或 mapping_def"
                    + "（目标字段计算值 + 缺失来源/值集未匹配明细）；预览在只读事务中执行，不写任何表。")
    @PostMapping("/preview")
    public PreviewResponse preview(@Valid @RequestBody PreviewRequest request) {
        return configPreviewService.preview(request.configType(), request.configId(), request.sample());
    }

    @Operation(summary = "解冻配置回草稿",
            description = "单表模型下旧内容已由冻结快照保留，解冻即 CAS 迁移 status FROZEN→DRAFT，行回到可编辑，不新建行。")
    @PostMapping("/unfreeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfreeze(@Valid @RequestBody ReleaseActionRequest request) {
        ruleReleaseService.unfreeze(request.configType(), request.configId(), request.operator());
    }

    @Operation(summary = "查询配置线全部发布快照",
            description = "按 configType/configId 返回全部快照（version_no 倒序），首项为最新冻结快照（当前生效版本）。")
    @GetMapping
    public List<ReleaseResponse> list(
            @Parameter(description = "配置类型：filter_group/mapping_def", example = "filter_group")
            @RequestParam String configType,
            @Parameter(description = "配置对象业务主键", example = "1")
            @RequestParam Long configId) {
        return ruleReleaseService.listReleases(configType, configId);
    }
}
