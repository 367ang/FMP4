package com.fmp.accounting.posting.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * 凭证落库草稿——posting 落库接缝的统一入参（供 accounting 执行批与手工凭证调用，概要设计 §6.1）。
 *
 * <p>posting 按传入快照执行落库、不做规则匹配；三态初始值由落库服务按 {@code sourceType}
 * 派生（SYSTEM → NOT_REQUIRED + EFFECTIVE；MANUAL → PENDING + INACTIVE），调用方不传三态。
 *
 * <p>编号族：正常生成路径 {@code voucherFamily} 与来源类型对应（SYSTEM→SYS、MANUAL→MAN）；
 * 红冲凭证沿用原凭证编号族（§6.5 条 6），由调用方复制原凭证族传入。
 *
 * @param templateSnapshot 凭证表结构快照字段清单（可空）：执行批传事件级冻结快照的字段清单，
 *                         手工凭证传凭证表定义清单；红冲凭证复制原凭证 attrs 不重校验，传空跳过
 */
public record VoucherDraft(
        SourceType sourceType,
        VoucherFamily voucherFamily,
        EntryKind entryKind,
        LocalDate accountingDate,
        String summary,
        Long reversalOfVoucherId,
        Long targetRecordId,
        Long eventId,
        Long ruleReleaseId,
        Long batchId,
        List<VoucherTemplateSnapshot> templateSnapshot,
        String createdBy,
        List<EntryLineDraft> lines) {
}
