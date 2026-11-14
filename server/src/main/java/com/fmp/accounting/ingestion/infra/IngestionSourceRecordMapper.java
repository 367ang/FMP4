package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.IngestionSourceRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 上游接收表 Mapper（ingestion 模块表属主）。
 */
@Mapper
public interface IngestionSourceRecordMapper {

    /**
     * 幂等插入：source_record_key 冲突时不覆盖、不报错，返回影响行数 0
     * （at-least-once 消费 + 唯一键兜底，重复投递不重复入库）。
     *
     * @return 1=首次插入；0=重复键被忽略
     */
    int insertOnConflictDoNothing(IngestionSourceRecord record);

    IngestionSourceRecord findBySourceRecordKey(@Param("sourceRecordKey") String sourceRecordKey);

    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("errorMessage") String errorMessage);

    long count();
}
