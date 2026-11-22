package com.fmp.accounting.posting.infra;

import com.fmp.accounting.posting.domain.Voucher;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Optional;

/**
 * voucher Mapper（属主：posting）。
 */
@Mapper
public interface VoucherMapper {

    /**
     * 插入凭证头（主键由序列生成，不回填；插入后按全局唯一凭证号重查获取 id）。
     *
     * @return 影响行数（恒为 1）
     */
    int insert(Voucher voucher);

    /**
     * 按全局唯一凭证号查询（插入后获取主键的唯一途径，并发安全）。
     */
    Optional<Voucher> selectByVoucherNo(@Param("voucherNo") String voucherNo);

    /**
     * 按主键查询凭证头。
     */
    Optional<Voucher> selectById(@Param("id") Long id);

    /**
     * 原凭证红冲占用 CAS：reversal_status NONE → REVERSED（红线 5 带前置状态与版本；
     * 先到先得的 Java 层防线，数据库 uk_voucher_reversal_active 为另一道防线）。
     *
     * @return 影响行数（0 表示已被并发红冲或前置状态不匹配，调用方停止）
     */
    int casReversalStatus(@Param("id") Long id, @Param("rowVersion") Long rowVersion);

    /**
     * 按目标记录与事件查询正向凭证（不限生效状态，含 ROLLED_BACK）：
     * 冲销事件路径定位原凭证 V1 并区分「未生成 / 已回滚失效」（六失败分支判别，P4-06）。
     */
    List<Voucher> selectNormalByRecordEvent(@Param("targetRecordId") Long targetRecordId,
                                            @Param("eventId") Long eventId);

    /**
     * 按目标记录与冲销事件查询有效冲销凭证（P4-09 REVERSAL 联动分支：回滚冲销凭证定位 V'）。
     */
    List<Voucher> selectReversalByRecordEvent(@Param("targetRecordId") Long targetRecordId,
                                              @Param("eventId") Long eventId);

    /**
     * 财务回滚 CAS：凭证逻辑失效 EFFECTIVE → ROLLED_BACK（不物理删除，血缘/审计完整，红线 5）。
     *
     * @return 影响行数（0 表示前置状态不匹配或版本冲突，调用方停止）
     */
    int casMarkRolledBack(@Param("id") Long id, @Param("rowVersion") Long rowVersion);

    /**
     * 手工凭证登记凭证表引用（保存时写入，动态表单/复核维度提取依据）。
     */
    int updateVoucherTemplateId(@Param("id") Long id, @Param("voucherTemplateId") Long voucherTemplateId);

    /**
     * 查询凭证的凭证表引用（复核投影维度提取依据；未登记返回 null）。
     */
    Long selectVoucherTemplateId(@Param("id") Long id);

    /**
     * 复核通过 CAS：PENDING+INACTIVE → APPROVED+EFFECTIVE（红线 2/5：凭证版本 + 前置状态；
     * 并发复核只有一方成功，ATS-4 通过只应用一次投影的 Java 层防线）。
     */
    int casReviewApprove(@Param("id") Long id, @Param("rowVersion") Long rowVersion,
                         @Param("operator") String operator);

    /**
     * 驳回 CAS：PENDING → REJECTED + 驳回原因（仅改复核状态，不产生投影）。
     */
    int casReviewReject(@Param("id") Long id, @Param("rowVersion") Long rowVersion,
                        @Param("reason") String reason, @Param("operator") String operator);

    /**
     * 编辑重提 CAS：仅 PENDING/REJECTED 的未生效手工凭证可编辑（已生效只能红冲/回滚）；
     * 更新摘要并复位 PENDING、清驳回原因（分录行由调用方同事务替换）。
     */
    int casEditResubmit(@Param("id") Long id, @Param("summary") String summary,
                        @Param("rowVersion") Long rowVersion);
}
