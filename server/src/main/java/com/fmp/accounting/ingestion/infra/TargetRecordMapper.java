package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TargetRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 目标层 Mapper（ingestion 模块表属主）。
 */
@Mapper
public interface TargetRecordMapper {

    /**
     * 幂等插入：source_record_key 冲突时不覆盖（重复推送不生成重复目标事实，§8.2）。
     *
     * @return 1=首次插入；0=重复键被忽略
     */
    int insertOnConflictDoNothing(TargetRecord record);

    TargetRecord findBySourceRecordKey(@Param("sourceRecordKey") String sourceRecordKey);

    long count();
}
