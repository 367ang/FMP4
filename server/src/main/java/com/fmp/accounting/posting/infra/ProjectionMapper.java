package com.fmp.accounting.posting.infra;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.List;

/**
 * 投影 Mapper（属主：posting；概要设计 §7.7 汇总与余额算法）。
 *
 * <p>增量 upsert 由数据库单条 {@code INSERT ... SELECT ... ON CONFLICT DO UPDATE} 完成：
 * 幂等抢占经 {@code projection_ledger} 唯一键（§7.6-6），固定维度顺序与固定写行顺序
 * 降低并发热点死锁；{@code sign} 参数化 APPLY（+1）/REVERSE（-1）保证严格对称。
 */
@Mapper
public interface ProjectionMapper {

    /**
     * 幂等抢占投影台账：{@code INSERT ... ON CONFLICT DO NOTHING RETURNING}。
     * APPLY 登记时固化维度（V32），供红冲/回滚按台账维度对冲（不重算，红线 6）。
     *
     * @return 抢占成功返回台账行 id；返回 null 表示该操作已登记（重放，跳过本次投影）
     */
    Long claim(@Param("voucherId") Long voucherId,
               @Param("operation") String operation,
               @Param("dimensionJson") String dimensionJson,
               @Param("dimensionHash") String dimensionHash);

    /**
     * 读取凭证 APPLY 台账固化的维度 JSON（红冲/回滚的维度复制来源）。
     *
     * @return 维度 JSON 文本；未投影返回 null
     */
    String selectApplyDimension(@Param("voucherId") Long voucherId);

    /**
     * 凭证是否已有 APPLY 台账（REVERSE 严格对称的前置校验）。
     */
    boolean hasApply(@Param("voucherId") Long voucherId);

    /**
     * 凭证分录按「日 + 汇总维度」增量写入 entry_daily_summary。
     *
     * @param dimensionJson 维度 JSON（CanonicalJson 键序固定）
     * @param dimensionHash SHA-256(dimensionJson)
     * @param sign          +1 APPLY / -1 REVERSE（金额带符号累加，严格对称）
     * @return 影响行数（0 或 1）
     */
    int upsertEntryDailySummary(@Param("voucherId") Long voucherId,
                                @Param("dimensionJson") String dimensionJson,
                                @Param("dimensionHash") String dimensionHash,
                                @Param("sign") BigDecimal sign);

    /**
     * 凭证分录按「日 + 末级科目 + 币种」增量写入 subject_daily_activity
     * （ORDER BY 固定写行顺序，降低并发交叉死锁）。
     *
     * @param sign +1 APPLY / -1 REVERSE
     * @return 影响行数（≥0）
     */
    int upsertSubjectDailyActivity(@Param("voucherId") Long voucherId, @Param("sign") BigDecimal sign);

    /**
     * 台账完整性差异：EFFECTIVE 凭证缺 APPLY 台账行（投影可重算的完整性检查之一）。
     *
     * @return 差异描述清单，空表示一致
     */
    List<String> ledgerIntegrityDiff();

    /**
     * 科目层重算比对：已投影凭证（APPLY 台账存在）的有效分录聚合 vs subject_daily_activity 投影行。
     * 「投影 == SUM(有效分录)」的关账平衡校验 SQL，供 P5-04 关账检查调用。
     *
     * @return 差异描述清单，空表示一致（漂移即 S1 停机排查）
     */
    List<String> subjectReconcileDiff();
}
