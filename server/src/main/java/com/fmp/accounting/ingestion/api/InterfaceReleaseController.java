package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.InterfaceReleaseService;
import com.fmp.accounting.ingestion.service.InterfaceTemplateService;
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
 * 接口发布与配置模板端点（P3-07，概要设计 §10.3 数据配置 {@code /interfaces}）。
 *
 * <p>发布生命周期：{@code POST /{id}/publish} 发布（DRAFT→FROZEN，生成不可变版本）；
 * {@code POST /{id}/unfreeze} 解冻（FROZEN/DISABLED→DRAFT，原地 CAS，不新建行）；
 * {@code POST /{id}/disable} 停用（FROZEN→DISABLED）；{@code GET /{id}/versions} 版本历史。
 * 状态迁移均走前置状态 + row_version 条件更新，前置不符或版本冲突返回 409（账务红线第 5 条）。
 *
 * <p>配置模板：{@code GET /{id}/template} 导出（头行 + 校验哈希）；
 * {@code POST /import} 导入为新草稿（完整校验，code 冲突 409 不覆盖）。
 */
@Tag(name = "interfaces", description = "数据配置 · 接口定义")
@RestController
@RequestMapping("/api/v1/interfaces")
@Validated
public class InterfaceReleaseController {

    private final InterfaceReleaseService interfaceReleaseService;
    private final InterfaceTemplateService interfaceTemplateService;

    public InterfaceReleaseController(InterfaceReleaseService interfaceReleaseService,
                                      InterfaceTemplateService interfaceTemplateService) {
        this.interfaceReleaseService = interfaceReleaseService;
        this.interfaceTemplateService = interfaceTemplateService;
    }

    @Operation(summary = "发布接口",
            description = "发布前执行全量校验（字段完整性、业务唯一键、值集引用），未通过返回 422 与 details.errors 明细；"
                    + "生成不可变 interface_version（版本号递增、内容哈希）与 rule_release 跨模块快照，"
                    + "状态 CAS 迁移 DRAFT→FROZEN；重复发布或非 DRAFT 返回 409。")
    @PostMapping("/{id}/publish")
    public InterfaceVersionResponse publish(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody(required = false) InterfaceReleaseActionRequest request) {
        return interfaceReleaseService.publish(id, request == null ? null : request.operator());
    }

    @Operation(summary = "解冻接口回草稿",
            description = "状态 CAS 原地迁移 FROZEN→DRAFT 或 DISABLED→DRAFT（停用接口重新编辑的唯一路径），"
                    + "不新建行，历史内容由发布版本快照保留；未发布/未停用或版本冲突返回 409。")
    @PostMapping("/{id}/unfreeze")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unfreeze(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        interfaceReleaseService.unfreeze(id);
    }

    @Operation(summary = "停用接口",
            description = "状态 CAS 迁移 FROZEN→DISABLED，停用后不再被上游接收选择；仅已发布接口可停用。")
    @PostMapping("/{id}/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        interfaceReleaseService.disable(id);
    }

    @Operation(summary = "查询接口发布版本历史",
            description = "返回全部发布版本（version_no 倒序），首项为当前生效版本；内容快照只读。")
    @GetMapping("/{id}/versions")
    public List<InterfaceVersionResponse> versions(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        return interfaceReleaseService.listVersions(id);
    }

    @Operation(summary = "导出接口配置模板",
            description = "返回 templateVersion/interface（头 + 全部字段行）/contentHash（对 interface 内容"
                    + "按规范序列化计算 SHA-256）；发布内容导出后可在其他编码下导入重建草稿。")
    @GetMapping("/{id}/template")
    public InterfaceTemplateResponse template(
            @Parameter(description = "接口 ID", example = "1") @PathVariable Long id) {
        return interfaceTemplateService.export(id);
    }

    @Operation(summary = "导入配置模板为新草稿",
            description = "校验模板格式版本与内容哈希（不一致按篡改拒绝 422）、执行发布前全量校验；"
                    + "导入一律生成新草稿：code 已存在返回 409 不覆盖，新 code 直接建 DRAFT；成功后记录审计日志。")
    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    public InterfaceDefResponse importTemplate(@Valid @RequestBody InterfaceTemplateImportRequest request) {
        return interfaceTemplateService.importTemplate(request);
    }
}
