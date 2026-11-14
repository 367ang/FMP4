package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetReferenceResponse;
import com.fmp.accounting.rule.infra.MappingDefMapper;
import com.fmp.accounting.rule.infra.MappingItemMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 引用查询服务（P2-08 值集 + P2-07 科目删除约束复用，概要设计 §5.3「被引用的对象不可物理删除」）。
 *
 * <p>已接入真实引用：{@code mapping_item.value_set_id} 引用值集（映射行取值方式 VALUESET），
 * 值集删除前该查询非空即拒绝（409）。其他主数据对象（如 SUBJECT）的引用方在后续阶段接入后
 * 在此扩展对应查询分支，删除前校验将自动生效。
 */
@Service
public class ReferenceQueryService {

    /** 值集对象类型标识（保持对 P2-08 值集调用的兼容） */
    private static final String OBJECT_TYPE_VALUE_SET = "VALUE_SET";

    /** 映射定义引用值集时报告的引用方对象类型（与 ValueSetReferenceResponse 契约一致） */
    private static final String REFERENCE_TYPE_MAPPING_DEF = "MAPPING_DEF";

    private final MappingItemMapper mappingItemMapper;
    private final MappingDefMapper mappingDefMapper;

    public ReferenceQueryService(MappingItemMapper mappingItemMapper,
                                 MappingDefMapper mappingDefMapper) {
        this.mappingItemMapper = mappingItemMapper;
        this.mappingDefMapper = mappingDefMapper;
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
        List<ValueSetReferenceResponse> references = new ArrayList<>();
        for (Long mappingId : mappingItemMapper.selectMappingIdsByValueSetId(objectId)) {
            mappingDefMapper.selectById(mappingId).ifPresent(def -> references.add(
                    new ValueSetReferenceResponse(REFERENCE_TYPE_MAPPING_DEF, def.code(), def.name(),
                            String.valueOf(def.rowVersion()))));
        }
        return references;
    }
}
