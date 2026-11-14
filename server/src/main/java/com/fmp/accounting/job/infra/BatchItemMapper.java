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
}
