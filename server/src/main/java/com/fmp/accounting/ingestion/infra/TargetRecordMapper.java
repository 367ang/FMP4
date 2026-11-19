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

    /**
     * 状态 CAS 触碰（P3-07 目标同步 update_existing=true 路径）：仅目标
     * {@code accounting_status='NEW'} 时更新 {@code updated_at}（状态判定与审计一并完成），
     * 不递增 source_version——版本递增/显式更正归票据 08（账务红线第 5 条 CAS 风格）。
     *
     * @return 影响行数（0 = 目标非 NEW 或不存在，调用方按状态冲突处理）
     */
    int touchIfNewBySourceRecordKey(@Param("sourceRecordKey") String sourceRecordKey);

    long count();
}
