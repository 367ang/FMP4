package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetReferenceResponse;
import com.fmp.accounting.rule.service.MappingDefService;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 引用查询服务（P2-08 值集 + P2-07 科目删除约束复用，概要设计 §5.3「被引用的对象不可物理删除」）。
 *
 * <p>masterdata 的「引用约束」职责：删除前查询引用方。具体查询由被引用方归属模块的
 * 服务边界提供（值集 → rule 的 {@code MappingDefService#listValueSetReferences}），
 * 本服务只做对象类型分派与契约映射，不跨模块直达 infra（ArchUnit 模块边界）。
 */
@Service
public class ReferenceQueryService {

    /** 值集对象类型标识（保持对 P2-08 值集调用的兼容） */
    private static final String OBJECT_TYPE_VALUE_SET = "VALUE_SET";

    /** 映射定义引用值集时报告的引用方对象类型（与 ValueSetReferenceResponse 契约一致） */
    private static final String REFERENCE_TYPE_MAPPING_DEF = "MAPPING_DEF";

    private final MappingDefService mappingDefService;

    public ReferenceQueryService(MappingDefService mappingDefService) {
        this.mappingDefService = mappingDefService;
    }

    /**
     * 查询引用指定值集的配置对象清单（P2-08 原签名，向后兼容）。
     *
     * @param valueSetId 值集 ID
     * @return 引用方清单；无引用返回空列表
     */
    public List<ValueSetReferenceResponse> listReferences(Long valueSetId) {
        return listReferences(OBJECT_TYPE_VALUE_SET, valueSetId);
    }

    /**
     * 查询引用指定主数据对象的配置对象清单（P2-07 科目删除约束复用）。
     *
     * @param objectType 被引用对象类型，如 {@code VALUE_SET} / {@code SUBJECT}
     * @param objectId   被引用对象 ID
     * @return 引用方清单；无引用返回空列表
     */
    public List<ValueSetReferenceResponse> listReferences(String objectType, Long objectId) {
        if (!OBJECT_TYPE_VALUE_SET.equals(objectType)) {
            // 其他主数据对象的真实引用在后续阶段接入（如数据规则引用科目），当前无引用方
            return List.of();
        }
        return mappingDefService.listValueSetReferences(objectId).stream()
                .map(ref -> new ValueSetReferenceResponse(REFERENCE_TYPE_MAPPING_DEF,
                        ref.code(), ref.name(), String.valueOf(ref.rowVersion())))
                .toList();
    }
}
