package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetReferenceResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 引用查询服务（P2-08 值集 + P2-07 科目删除约束复用，概要设计 §5.3「被引用的对象不可物理删除」）。
 *
 * <p>P2 阶段主数据尚无真实业务引用方：{@code filter_field_meta} 仅为字段名白名单、
 * {@code filter_condition} 亦不引用值集，P3 数据规则/数据映射接入后才产生真实引用。
 * 因此当前实现恒返回空列表，由前端展示「暂无引用方」。
 *
 * <p>P3 接入扩展点：在 {@link #listReferences(String, Long)} 中扫描 {@code mapping_def}、
 * {@code data_rule} 等配置表（含发布版本），返回引用方对象类型、编码、名称与版本；
 * 删除前校验将自动生效。届时同时补「停用值集不得被新配置引用、历史引用仍可读」的校验
 * （PRD §4.4「截止日期之后不可被系统其他地方引用」）。
 */
@Service
public class ReferenceQueryService {

    /** 值集对象类型标识（保持对 P2-08 值集调用的兼容） */
    private static final String OBJECT_TYPE_VALUE_SET = "VALUE_SET";

    /**
     * 查询引用指定值集的配置对象清单（P2-08 原签名，向后兼容）。
     *
     * @param valueSetId 值集 ID
     * @return 引用方清单；当前版本恒为空列表
     */
    public List<ValueSetReferenceResponse> listReferences(Long valueSetId) {
        return listReferences(OBJECT_TYPE_VALUE_SET, valueSetId);
    }

    /**
     * 查询引用指定主数据对象的配置对象清单（P2-07 科目删除约束复用）。
     *
     * @param objectType 被引用对象类型，如 {@code VALUE_SET} / {@code SUBJECT}
     * @param objectId   被引用对象 ID
     * @return 引用方清单；当前版本恒为空列表
     */
    public List<ValueSetReferenceResponse> listReferences(String objectType, Long objectId) {
        // P2 阶段无真实引用方，P3 数据规则接入后在此实现真实引用查询
        return List.of();
    }
}
