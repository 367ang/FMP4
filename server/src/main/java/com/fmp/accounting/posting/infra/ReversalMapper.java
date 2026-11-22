package com.fmp.accounting.posting.infra;

import com.fmp.accounting.posting.domain.TargetRecordStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDate;

/**
 * 红冲协作 Mapper（属主：posting；P4-10）。
 *
 * <p>两个协作口径：
 * <ul>
 *   <li>{@code target_record} 属主为 ingestion（创建侧），但「冲销状态/日期」列由 P4 账务处理域
 *       启用（V14 列注释）——红冲在同一事务内以 CAS 写账务状态，Java 依赖层面不引入
 *       posting → ingestion（ArchUnit 白名单不变），SQL 层面按概要设计 §6.5 条 5 联动；</li>
 *   <li>{@code rule_release} 属主为 rule，红冲按 V1.rule_release_id 只读引用快照内容
 *       （红线 4/6：凭证表定义取自生成时快照，不按当前凭证表重算）。</li>
 * </ul>
 */
@Mapper
public interface ReversalMapper {

    /**
     * 目标记录红冲状态 CAS：GENERATED → REV_GENERATED + reversal_date（红线 5 带前置状态）。
     *
     * @return 影响行数（0 表示前置状态不匹配或版本冲突，调用方停止）
     */
    int markTargetRecordReversed(@Param("targetRecordId") Long targetRecordId,
                                 @Param("reversalDate") LocalDate reversalDate,
                                 @Param("rowVersion") Integer rowVersion);

    /**
     * 只读引用规则发布快照内容。
     *
     * @return content_json 文本；快照不存在返回 null
     */
    String selectReleaseContentJson(@Param("releaseId") Long releaseId);

    /**
     * 只读引用规则发布快照依赖（取反范围凭证表字段清单的来源——03BE 定稿：
     * {@code dependency_json.voucherTemplates[{ fields 按 display_order 排序 }]}，仅非冲销事件打包）。
     *
     * @return dependency_json 文本；快照不存在返回 null
     */
    String selectReleaseDependencyJson(@Param("releaseId") Long releaseId);

    /**
     * 目标记录账务状态快照（红冲联动 CAS 的前置状态与版本读取）。
     *
     * @return 状态快照；目标记录不存在返回 null
     */
    TargetRecordStatus selectTargetRecordStatus(@Param("targetRecordId") Long targetRecordId);
}
