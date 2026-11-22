package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.domain.EntryLine;
import com.fmp.accounting.posting.domain.EntryLineDraft;
import com.fmp.accounting.posting.domain.EffectiveStatus;
import com.fmp.accounting.posting.domain.PostingResult;
import com.fmp.accounting.posting.domain.ReviewStatus;
import com.fmp.accounting.posting.domain.ReversalStatus;
import com.fmp.accounting.posting.domain.SourceType;
import com.fmp.accounting.posting.domain.Voucher;
import com.fmp.accounting.posting.domain.VoucherBalanceValidator;
import com.fmp.accounting.posting.domain.VoucherDraft;
import com.fmp.accounting.posting.domain.VoucherFamily;
import com.fmp.accounting.posting.domain.VoucherNoFormat;
import com.fmp.accounting.posting.infra.EntryLineMapper;
import com.fmp.accounting.posting.infra.VoucherMapper;
import com.fmp.accounting.posting.infra.VoucherSequenceMapper;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 凭证落库服务——凭证写路径的唯一接缝（P4-07；概要设计 §6.1：凭证落库归 posting）。
 *
 * <p>供 accounting 执行批（任务包 06/10）与手工凭证（任务包 11）调用：按传入快照执行落库、
 * 不做规则匹配。单次落库流程（同一本地事务，红线 3）：
 * <ol>
 *   <li>应用层校验（平衡/金额符号/必输/快照一致性，{@link VoucherBalanceValidator}）；</li>
 *   <li>按月编号：{@code (tenant, family, month)} 原子分配（§6.7），月份取会计日期所在月；</li>
 *   <li>凭证头落库：三态按来源类型派生（SYSTEM → NOT_REQUIRED+EFFECTIVE，MANUAL → PENDING+INACTIVE，
 *       红线 2 三态分离）；</li>
 *   <li>分录批量落库（行号按序从 1 分配）；数据库触发器兜底金额符号、来源完整与借贷平衡（V29）。</li>
 * </ol>
 *
 * <p>防重兜底：单记录防重与红冲防重由部分唯一索引兜底（先到先得），并发冲突以
 * {@code DuplicateKeyException} 上抛，由调用方转为业务失败（执行批置 GENERATED_ERROR）。
 */
@Service
public class VoucherPostingService {

    /** 一期单租户默认值（概要设计 §6.7：一期使用默认租户，多组织二期重做） */
    private static final String DEFAULT_TENANT = "default";

    private final VoucherMapper voucherMapper;
    private final EntryLineMapper entryLineMapper;
    private final VoucherSequenceMapper voucherSequenceMapper;

    public VoucherPostingService(VoucherMapper voucherMapper,
                                 EntryLineMapper entryLineMapper,
                                 VoucherSequenceMapper voucherSequenceMapper) {
        this.voucherMapper = voucherMapper;
        this.entryLineMapper = entryLineMapper;
        this.voucherSequenceMapper = voucherSequenceMapper;
    }

    /**
     * 落库一张凭证（加入调用方事务；独立调用时自起事务）。
     *
     * @return 凭证主键与凭证号（投影、状态联动与批次统计的关联依据）
     */
    @Transactional
    public PostingResult post(VoucherDraft draft) {
        VoucherBalanceValidator.check(draft);

        String accountingMonth = VoucherNoFormat.monthOf(draft.accountingDate());
        long sequence = voucherSequenceMapper.allocate(DEFAULT_TENANT, draft.voucherFamily(), accountingMonth);
        String voucherNo = VoucherNoFormat.format(draft.voucherFamily(), accountingMonth, sequence);

        Voucher head = new Voucher(
                null, DEFAULT_TENANT, DEFAULT_TENANT, DEFAULT_TENANT, voucherNo,
                draft.voucherFamily(), draft.accountingDate(), accountingMonth,
                deriveReviewStatus(draft.sourceType()), deriveEffectiveStatus(draft.sourceType()),
                ReversalStatus.NONE, draft.sourceType(), draft.targetRecordId(), draft.eventId(),
                draft.ruleReleaseId(), draft.batchId(), draft.entryKind(), draft.reversalOfVoucherId(),
                draft.summary(), draft.createdBy(), null, null, null, null, null);
        voucherMapper.insert(head);

        // 主键由序列生成不回填，按全局唯一凭证号重查（masterdata 同惯例）
        Long voucherId = voucherMapper.selectByVoucherNo(voucherNo).orElseThrow().id();
        entryLineMapper.insertBatch(buildLines(voucherId, draft));

        return new PostingResult(voucherId, voucherNo);
    }

    /**
     * 按主键查询凭证头（红冲「复制原凭证」与查询联动的读取入口）。
     */
    @Transactional(readOnly = true)
    public Optional<Voucher> queryVoucher(Long voucherId) {
        return voucherMapper.selectById(voucherId);
    }

    /**
     * 按凭证查询全部分录（行号升序；红冲复制取反的分录来源）。
     */
    @Transactional(readOnly = true)
    public List<EntryLine> queryLines(Long voucherId) {
        return entryLineMapper.selectByVoucherId(voucherId);
    }

    /**
     * 按目标记录与事件查询全部 NORMAL 凭证（含 ROLLED_BACK，冲销事件路径的六失败分支判别）。
     */
    @Transactional(readOnly = true)
    public List<Voucher> queryNormalByRecordEvent(Long targetRecordId, Long eventId) {
        return voucherMapper.selectNormalByRecordEvent(targetRecordId, eventId);
    }

    /**
     * 按目标记录与冲销事件查询有效冲销凭证（P4-09 REVERSAL 联动分支：回滚冲销凭证定位 V'）。
     */
    @Transactional(readOnly = true)
    public List<Voucher> queryReversalByRecordEvent(Long targetRecordId, Long eventId) {
        return voucherMapper.selectReversalByRecordEvent(targetRecordId, eventId);
    }

    /**
     * 财务回滚 CAS：凭证逻辑失效 EFFECTIVE → ROLLED_BACK（不物理删除，§6.4）。
     *
     * @return false 表示前置状态不匹配或版本冲突，调用方停止
     */
    @Transactional
    public boolean casMarkRolledBack(Long voucherId, Long rowVersion) {
        return voucherMapper.casMarkRolledBack(voucherId, rowVersion) > 0;
    }

    private ReviewStatus deriveReviewStatus(SourceType sourceType) {
        return sourceType == SourceType.SYSTEM ? ReviewStatus.NOT_REQUIRED : ReviewStatus.PENDING;
    }

    private EffectiveStatus deriveEffectiveStatus(SourceType sourceType) {
        return sourceType == SourceType.SYSTEM ? EffectiveStatus.EFFECTIVE : EffectiveStatus.INACTIVE;
    }

    private List<EntryLine> buildLines(Long voucherId, VoucherDraft draft) {
        List<EntryLine> lines = new ArrayList<>(draft.lines().size());
        int lineNo = 1;
        for (EntryLineDraft line : draft.lines()) {
            lines.add(new EntryLine(null, voucherId, lineNo++, line.subjectId(),
                    line.subjectCode(), line.subjectName(), line.direction(), line.amount(),
                    line.currency(), line.targetRecordId(), line.ruleReleaseId(),
                    jsonOf(line.attrs()), null));
        }
        return lines;
    }

    /**
     * attrs 序列化（键 = field_code，值一律字符串化；CanonicalJson 键排序保证确定字节序，
     * 与 03BE 快照规范序列化同一单源）。
     */
    private String jsonOf(Map<String, String> attrs) {
        return attrs == null || attrs.isEmpty() ? null : CanonicalJson.serialize(attrs);
    }
}
