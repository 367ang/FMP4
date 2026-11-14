package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.SubjectService;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 科目端点（概要设计 §10.3 主数据 {@code /subjects}）——P2-02 只读查询 + P2-06 新增/编辑/导入 + P2-07 冻结/解冻/删除。
 *
 * <p>分页 {@code page/pageSize} 返回平铺列表；{@code /tree} 返回三级树（children 嵌套）；
 * {@code POST /} 新增、{@code PUT /{id}} 编辑（不可改项服务端比对拒绝）；
 * {@code GET /import-template} 下载导入模板、{@code POST /import} 批量导入返回行级明细。
 *
 * <p>P2-07：{@code PUT /{id}/freeze|unfreeze} 冻结/解冻（状态迁移 CAS，冲突 409）、
 * {@code DELETE /{id}} 删除（有子级/冻结/被引用均 409 拒绝）。
 */
@Tag(name = "subjects", description = "主数据 · 科目")
@RestController
@RequestMapping("/api/v1/subjects")
@Validated
public class SubjectController {

    private final SubjectService subjectService;

    public SubjectController(SubjectService subjectService) {
        this.subjectService = subjectService;
    }

    @Operation(summary = "分页查询科目（平铺）",
            description = "分页参数 page/pageSize，响应包裹 total/page/pageSize/list；code/name 可选模糊过滤。")
    @GetMapping
    public PageResponse<SubjectResponse> page(
            @Parameter(description = "科目编码模糊过滤", example = "1001")
            @RequestParam(required = false) String code,
            @Parameter(description = "科目名称模糊过滤", example = "现金")
            @RequestParam(required = false) String name,
            @ParameterObject @Valid PageRequest pageRequest) {
        return subjectService.page(code, name, pageRequest);
    }

    @Operation(summary = "查询科目树",
            description = "返回三级树：一级科目为根，children 嵌套下级；空数据返回空列表。")
    @GetMapping("/tree")
    public List<SubjectTreeNode> tree() {
        return subjectService.tree();
    }

    @Operation(summary = "新增科目",
            description = "code 为本级编码段：无上级（一级）时为完整编码，有上级时按父级编码+本级段生成完整编码；"
                    + "名称+币种重复与编码重复均返回 409。")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SubjectResponse create(@Valid @RequestBody SubjectCreateRequest request) {
        return subjectService.create(request);
    }

    @Operation(summary = "更新科目",
            description = "更新携带 rowVersion 乐观锁（冲突 409）；编码/级别/属性/余额方向与库中值比对，不一致返回 400。")
    @PutMapping("/{id}")
    public SubjectResponse update(
            @Parameter(description = "科目 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody SubjectUpdateRequest request) {
        return subjectService.update(id, request);
    }

    // ===== P2-07 冻结/解冻与删除约束 =====

    @Operation(summary = "冻结科目",
            description = "状态迁移 CAS：DRAFT → FROZEN（rowVersion 前置），影响行数 0 即 409；"
                    + "冻结后内容不可变，需解冻后才能修改或删除。")
    @PutMapping("/{id}/freeze")
    public SubjectResponse freeze(
            @Parameter(description = "科目 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody SubjectStatusRequest request) {
        return subjectService.freeze(id, request);
    }

    @Operation(summary = "解冻科目",
            description = "状态迁移 CAS：FROZEN → DRAFT（rowVersion 前置），影响行数 0 即 409；"
                    + "重复冻结、DISABLED→FROZEN 等非法迁移返回明确错误体。")
    @PutMapping("/{id}/unfreeze")
    public SubjectResponse unfreeze(
            @Parameter(description = "科目 ID", example = "1") @PathVariable Long id,
            @Valid @RequestBody SubjectStatusRequest request) {
        return subjectService.unfreeze(id, request);
    }

    @Operation(summary = "删除科目",
            description = "有子级（父级不可删）、已冻结（需先解冻）、已被引用（概要设计 §5.3）均 409 拒绝；"
                    + "已生成凭证（P3 扩展点）同样拒绝。删除成功返回 204。")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @Parameter(description = "科目 ID", example = "1") @PathVariable Long id) {
        subjectService.delete(id);
    }

    @Operation(summary = "下载科目初始化导入模板",
            description = "返回 UTF-8 CSV 模板：以 # 开头的列说明行 + 表头行；导入时忽略 # 行与表头行。")
    @GetMapping(value = "/import-template", produces = "text/csv;charset=UTF-8")
    public String importTemplate() {
        return subjectService.importTemplate();
    }

    @Operation(summary = "批量导入科目",
            description = "上传 CSV（multipart 字段 file），逐行校验并写入；失败行不中断其余行，返回行级明细。")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SubjectImportResult importSubjects(
            @Parameter(description = "CSV 导入文件") @RequestParam("file") MultipartFile file) {
        return subjectService.importSubjects(file);
    }
}
