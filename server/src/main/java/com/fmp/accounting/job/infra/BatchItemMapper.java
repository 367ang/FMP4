package com.fmp.accounting.job.infra;

import com.fmp.accounting.job.domain.BatchItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * batch_item Mapper。item_key 在同批次内唯一，是重跑幂等的兜底。
 */
@Mapper
public interface BatchItemMapper {

    int insert(BatchItem item);

    BatchItem selectById(@Param("id") long id);

    /**
     * 幂等插入：同批次同 item_key 已存在时不插入，返回 0。
     * 调用方依据返回值决定是否真正执行处理逻辑。
     */
    int insertIfAbsent(BatchItem item);

    /**
     * CAS 置终态：仅当仍为 PENDING 且版本匹配时更新。
     * 重跑时已 SUCCEEDED/FAILED/SKIPPED 的项不会被覆盖。
     */
    int finishWithCas(@Param("id") long id,
                      @Param("expectedVersion") int expectedVersion,
                      @Param("targetStatus") String targetStatus,
                      @Param("resultMessage") String resultMessage);

    List<BatchItem> selectByBatchId(@Param("batchId") long batchId);

    List<BatchItem> selectPendingByBatchId(@Param("batchId") long batchId);

    BatchItem selectByBatchIdAndKey(@Param("batchId") long batchId, @Param("itemKey") String itemKey);

    /**
     * 按 batch_id 分组的状态计数（SQL 聚合，不读全量明细）：返回行含
     * {@code batch_id / status / cnt}，供批次列表与详情统计（工单 09）。
     */
    List<java.util.Map<String, Object>> countByBatchIds(@Param("batchIds") List<Long> batchIds);

    /**
     * 重跑回置（工单 09）：把该批次全部 FAILED 明细 CAS 置回 PENDING（清 result_message）。
     * FAILED 批次重跑时失败项已是终态，selectPendingByBatchId 不会重新处理它们，
     * 必须与 batch_job 置回 PENDING 同事务执行。
     */
    int resetFailedToPending(@Param("batchId") long batchId);

    /** 逐条明细分页总数（工单 09b：可选 status 过滤，供批次详情抽屉逐条结果）。 */
    long countByBatchId(@Param("batchId") long batchId, @Param("status") String status);

    /**
     * 逐条明细分页（工单 09b）：updated_at 倒序、再按 id，不读全量明细。
     */
    List<BatchItem> selectPageByBatchId(@Param("batchId") long batchId,
                                        @Param("status") String status,
                                        @Param("limit") int limit,
                                        @Param("offset") int offset);
}
