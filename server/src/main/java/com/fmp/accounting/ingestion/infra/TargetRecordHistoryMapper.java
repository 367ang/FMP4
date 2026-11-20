package com.fmp.accounting.ingestion.infra;

import com.fmp.accounting.ingestion.domain.TargetRecordHistory;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 目标处理历史 Mapper（target_record_history，V19，属主：ingestion）。
 *
 * <p>append-only：仅插入与查询，无更新/删除（历史行不可变）。
 */
@Mapper
public interface TargetRecordHistoryMapper {

    /**
     * 追加一行处理历史（同步链首次写入 / 更正链更正成功）。
     * input_line_hash 为库端算好的行哈希（计算入口 {@link InterfaceLineMapper#computePayloadHash}，
     * 与 interface_line.payload_hash 同源同表达式）。
     *
     * @param history 历史（id/createdAt 由数据库生成）
     * @return 影响行数（恒为 1）
     */
    int insert(TargetRecordHistory history);

    /**
     * 按目标查首次写入记录（operation=INSERT，id 升序首行；P3-08 更正链反查首次写入规则）。
     * 目标无 INSERT 历史（如 07 之前的旧目标记录）返回 {@code null}。
     */
    TargetRecordHistory selectInsertByTargetId(@Param("targetRecordId") Long targetRecordId);

    /**
     * 按目标查最新一条处理历史（任意 operation，id 降序首行；P3-08 更正链同哈希幂等判定——
     * 最新记录的 input_line_hash 代表「当前已应用到目标的输入」，同哈希重提返回原结果）。
     * 目标无历史返回 {@code null}。
     */
    TargetRecordHistory selectLatestByTargetId(@Param("targetRecordId") Long targetRecordId);

    /**
     * 按目标查全部处理历史（P3-W4-09 目标穿透时间线，id 升序 = 追加顺序）。
     */
    List<TargetRecordHistory> selectByTargetId(@Param("targetRecordId") Long targetRecordId);
}
