package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.ValueSetCreateRequest;
import com.fmp.accounting.masterdata.api.ValueSetResponse;
import com.fmp.accounting.masterdata.domain.ValueSet;
import com.fmp.accounting.masterdata.infra.ValueSetMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 值集用例（P1-04-a 契约示例）：分页查询 + 幂等创建。
 */
@Service
public class ValueSetService {

    private final ValueSetMapper valueSetMapper;

    public ValueSetService(ValueSetMapper valueSetMapper) {
        this.valueSetMapper = valueSetMapper;
    }

    @Transactional(readOnly = true)
    public PageResponse<ValueSetResponse> page(String codeLike, PageRequest pageRequest) {
        long total = valueSetMapper.count(codeLike);
        var list = valueSetMapper
                .selectPage(codeLike, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(ValueSetService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 幂等创建（概要设计 §10.1）：
     *
     * <ol>
     *   <li>同一 {@code requestId} 重放：返回首次创建结果（HTTP 语义由调用方按 200 处理，
     *       此处直接返回已有记录，由数据库部分唯一索引兜底并发）；</li>
     *   <li>{@code requestId} 不同但 {@code code} 已存在：409 冲突。</li>
     * </ol>
     */
    @Transactional
    public ValueSetResponse create(ValueSetCreateRequest request) {
        if (request.effectiveFrom() != null && request.effectiveTo() != null
                && !request.effectiveFrom().isBefore(request.effectiveTo())) {
            throw BizException.badRequest("MD_VALUE_SET_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
        }

        var existing = valueSetMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        // requestId 不同而 code 已存在：409（PostgreSQL 唯一违例会中止当前事务，须先查后插，不做脏事务内捕获）
        if (valueSetMapper.selectByCode(request.code()).isPresent()) {
            throw BizException.conflict("MD_VALUE_SET_CODE_DUPLICATED",
                    "值集编码已存在：" + request.code());
        }

        try {
            var valueSet = new ValueSet(null, request.code(), request.name(), request.description(),
                    request.effectiveFrom(), request.effectiveTo(), request.requestId(), null, null, null);
            valueSetMapper.insert(valueSet);
            return toResponse(valueSetMapper.selectByCode(request.code()).orElseThrow());
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("MD_VALUE_SET_CODE_DUPLICATED",
                    "值集编码已存在：" + request.code());
        }
    }

    private static ValueSetResponse toResponse(ValueSet valueSet) {
        return new ValueSetResponse(valueSet.id(), valueSet.code(), valueSet.name(),
                valueSet.description(), valueSet.effectiveFrom(), valueSet.effectiveTo(),
                valueSet.version(), valueSet.createdAt(), valueSet.updatedAt());
    }
}
