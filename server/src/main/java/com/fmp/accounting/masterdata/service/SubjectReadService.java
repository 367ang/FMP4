package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.domain.Subject;
import com.fmp.accounting.masterdata.infra.SubjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * 科目只读服务（供会计引擎引用主数据）。
 *
 * <p>引擎模块（accounting/posting）经本服务按编码读取 {@link Subject}
 * （分录科目快照与末级/生效校验），不直达 masterdata.infra
 * （ArchUnit 模块边界：他方 infra 是实现细节，仅属主模块可访问），
 * 与 {@link ValueSetReadService} 先例同款模式。
 */
@Service
public class SubjectReadService {

    private final SubjectMapper subjectMapper;

    public SubjectReadService(SubjectMapper subjectMapper) {
        this.subjectMapper = subjectMapper;
    }

    /**
     * 按编码查询科目（分录科目编码解析：存在性 + 末级 + 生效校验由调用方执行）。
     */
    @Transactional(readOnly = true)
    public Optional<Subject> findByCode(String code) {
        return subjectMapper.selectByCode(code);
    }
}
