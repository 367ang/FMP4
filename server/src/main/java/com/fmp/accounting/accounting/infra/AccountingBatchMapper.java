package com.fmp.accounting.accounting.infra;

import com.fmp.accounting.accounting.domain.AccountingBatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Optional;

/**
 * accounting_batch Mapper（属主：accounting；batch_job 1:1 业务扩展表）。
 */
@Mapper
public interface AccountingBatchMapper {

    /**
     * 插入执行批扩展行（batch_id 即 batch_job 主键；requestId 唯一索引兜底并发幂等）。
     */
    int insert(AccountingBatch batch);

    /**
     * 按 requestId 查询（创建幂等：重复请求返回原批次）。
     */
    Optional<AccountingBatch> selectByRequestId(@Param("requestId") String requestId);
}
