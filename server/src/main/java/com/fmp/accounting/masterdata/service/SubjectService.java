package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.SubjectResponse;
import com.fmp.accounting.masterdata.api.SubjectTreeNode;
import com.fmp.accounting.masterdata.domain.Subject;
import com.fmp.accounting.masterdata.infra.SubjectMapper;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 科目查询用例（P2-02）：分页平铺列表 + 三级科目树组装。
 *
 * <p>本票只读，不提供增删改；树组装在内存中完成（科目数量有限，按编码升序保证输出稳定）。
 */
@Service
public class SubjectService {

    private final SubjectMapper subjectMapper;

    public SubjectService(SubjectMapper subjectMapper) {
        this.subjectMapper = subjectMapper;
    }

    /**
     * 分页查询平铺科目列表（按编码升序）。
     *
     * @param code        编码模糊条件，{@code null} 表示不过滤
     * @param name        名称模糊条件，{@code null} 表示不过滤
     * @param pageRequest 分页参数 page/pageSize
     */
    @Transactional(readOnly = true)
    public PageResponse<SubjectResponse> page(String code, String name, PageRequest pageRequest) {
        long total = subjectMapper.count(code, name);
        var list = subjectMapper
                .selectPage(code, name, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(SubjectService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 组装三级科目树：一级科目（{@code parentId == null} 或上级缺失）为根，
     * 下级按 {@code parentId} 挂载为 {@code children}；列表与 children 均按编码升序。
     */
    @Transactional(readOnly = true)
    public List<SubjectTreeNode> tree() {
        return buildTree(subjectMapper.selectAll());
    }

    private static List<SubjectTreeNode> buildTree(List<Subject> subjects) {
        Map<Long, SubjectTreeNode> nodeById = new LinkedHashMap<>();
        for (Subject subject : subjects) {
            nodeById.put(subject.id(), toTreeNode(subject));
        }
        List<SubjectTreeNode> roots = new ArrayList<>();
        for (Subject subject : subjects) {
            SubjectTreeNode node = nodeById.get(subject.id());
            Long parentId = subject.parentId();
            if (parentId != null && nodeById.containsKey(parentId)) {
                nodeById.get(parentId).children().add(node);
            } else {
                roots.add(node);
            }
        }
        return roots;
    }

    private static SubjectTreeNode toTreeNode(Subject s) {
        return new SubjectTreeNode(s.id(), s.parentId(), s.code(), s.name(), s.nameEn(), s.level(),
                s.attribute(), s.balanceDirection(), s.currency(), s.status(),
                s.effectiveFrom(), s.effectiveTo(), s.remark(), s.rowVersion(), s.createdAt(), s.updatedAt());
    }

    private static SubjectResponse toResponse(Subject s) {
        return new SubjectResponse(s.id(), s.parentId(), s.code(), s.name(), s.nameEn(), s.level(),
                s.attribute(), s.balanceDirection(), s.currency(), s.status(),
                s.effectiveFrom(), s.effectiveTo(), s.remark(), s.rowVersion(), s.createdAt(), s.updatedAt());
    }
}
