package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetReferenceResponse;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 值集引用查询服务（P2-08，概要设计 §5.3「被引用的值集不可物理删除」）。
 *
 * <p>P2 阶段值集尚无真实业务引用方：{@code filter_field_meta} 仅为字段名白名单、
 * {@code filter_condition} 亦不引用值集，P3 数据规则/数据映射接入后才产生真实引用。
 * 因此当前实现恒返回空列表，由前端展示「暂无引用方」。
 *
 * <p>P3 接入扩展点：在 {@link #listReferences(Long)} 中扫描 {@code mapping_def}、
 * {@code data_rule} 等配置表（含发布版本），返回引用方对象类型、编码、名称与版本；
 * 删除前校验将自动生效。届时同时补「停用值集不得被新配置引用、历史引用仍可读」的校验
 * （PRD §4.4「截止日期之后不可被系统其他地方引用」）。
 */
@Service
public class ReferenceQueryService {

    /**
     * 查询引用指定值集的配置对象清单。
     *
     * @param valueSetId 值集 ID
     * @return 引用方清单；当前版本恒为空列表
     */
    public List<ValueSetReferenceResponse> listReferences(Long valueSetId) {
        // P2 阶段无真实引用方，P3 数据规则接入后在此实现真实引用查询
        return List.of();
    }
}
