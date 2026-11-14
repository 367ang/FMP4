package com.fmp.accounting.masterdata.api;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 科目树节点（GET /api/v1/subjects/tree 列表项）：科目字段 + 下级科目 {@code children}。
 */
@Schema(description = "科目树节点")
public record SubjectTreeNode(
        @Schema(description = "主键", example = "1") Long id,
        @Schema(description = "上级科目 ID，NULL 表示一级科目", example = "1", nullable = true) Long parentId,
        @Schema(description = "科目编码", example = "1001") String code,
        @Schema(description = "科目名称", example = "库存现金") String name,
        @Schema(description = "英文名称", nullable = true) String nameEn,
        @Schema(description = "科目级别：1/2/3", example = "1") Integer level,
        @Schema(description = "六类科目属性编码（会计科目属性值集）", example = "ASSET") String attribute,
        @Schema(description = "余额方向：DEBIT/CREDIT", example = "DEBIT") String balanceDirection,
        @Schema(description = "币种（币种值集）", example = "CNY") String currency,
        @Schema(description = "配置状态：DRAFT/FROZEN/DISABLED", example = "DRAFT") String status,
        @Schema(description = "生效日期（含当日）", example = "2026-01-01") LocalDate effectiveFrom,
        @Schema(description = "失效日期（不含当日，空表示长期有效）", example = "2027-01-01", nullable = true) LocalDate effectiveTo,
        @Schema(description = "说明", nullable = true) String remark,
        @Schema(description = "乐观锁版本号", example = "0") Long rowVersion,
        @Schema(description = "创建时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime createdAt,
        @Schema(description = "更新时间（ISO 8601）", example = "2026-11-14T00:30:01+08:00") OffsetDateTime updatedAt,
        @Schema(description = "下级科目（三级科目为空列表）") List<SubjectTreeNode> children) {

    /**
     * 构造叶节点（children 初始为空，由服务层组装时填充）。
     */
    public SubjectTreeNode(Long id, Long parentId, String code, String name, String nameEn,
                           Integer level, String attribute, String balanceDirection, String currency,
                           String status, LocalDate effectiveFrom, LocalDate effectiveTo, String remark,
                           Long rowVersion, OffsetDateTime createdAt, OffsetDateTime updatedAt) {
        this(id, parentId, code, name, nameEn, level, attribute, balanceDirection, currency, status,
                effectiveFrom, effectiveTo, remark, rowVersion, createdAt, updatedAt, new ArrayList<>());
    }
}
