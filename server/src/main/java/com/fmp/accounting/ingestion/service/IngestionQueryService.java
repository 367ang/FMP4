package com.fmp.accounting.ingestion.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fmp.accounting.ingestion.api.IngestBatchSummaryResponse;
import com.fmp.accounting.ingestion.api.InterfaceLineResponse;
import com.fmp.accounting.ingestion.api.TargetRecordDetailResponse;
import com.fmp.accounting.ingestion.api.TargetRecordHistoryItem;
import com.fmp.accounting.ingestion.api.TargetRecordResponse;
import com.fmp.accounting.ingestion.api.TargetSourceLineResponse;
import com.fmp.accounting.ingestion.domain.DataRule;
import com.fmp.accounting.ingestion.domain.IngestRequest;
import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.domain.TargetRecord;
import com.fmp.accounting.ingestion.domain.TargetRecordHistory;
import com.fmp.accounting.ingestion.domain.TgtPayOrder;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.IngestRequestMapper;
import com.fmp.accounting.ingestion.infra.InterfaceHeaderMapper;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordHistoryMapper;
import com.fmp.accounting.ingestion.infra.TargetRecordMapper;
import com.fmp.accounting.ingestion.infra.TgtPayOrderMapper;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.service.ReleaseSnapshotService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 导入数据查询用例（P3-W4-09 / issue #13）：批次列表、接口行分页、目标记录列表与目标穿透。
 *
 * <p>纯只读查询（不改任何写路径语义）。穿透详情关联链路（来源完整，§7.6-5）：
 * {@code target_record.source_line_id → interface_line}（原始报文 line_payload、规范化值
 * line_values、业务唯一键、行级报文哈希）→ {@code interface_header.request_id →
 * ingest_request.payload_hash}（请求级哈希）；处理历史 {@code target_record_history}
 * 经 {@code data_rule_id → data_rule}（规则编码/名称）与 {@code rule_release_id →
 * rule_release}（发布版本号，经 rule 模块 {@link ReleaseSnapshotService} 只读回查——
 * 跨模块读走服务，不直达 rule.infra）。
 *
 * <p>历史补推语义（验收 3）不在本服务：接收链天然是补推通道——目标
 * {@code accounting_date} 自报文映射值固化（07 语义），历史日期报文自动归历史期间，
 * 重复补推受 08 防覆盖约束（DUPLICATE 不重复写目标），由集成测试锁定。
 */
@Service
public class IngestionQueryService {

    private final IngestRequestMapper requestMapper;
    private final InterfaceHeaderMapper headerMapper;
    private final InterfaceLineMapper lineMapper;
    private final TargetRecordMapper targetRecordMapper;
    private final TargetRecordHistoryMapper historyMapper;
    private final TgtPayOrderMapper tgtPayOrderMapper;
    private final DataRuleMapper dataRuleMapper;
    private final ReleaseSnapshotService releaseSnapshotService;
    private final ObjectMapper objectMapper;

    public IngestionQueryService(IngestRequestMapper requestMapper,
                                 InterfaceHeaderMapper headerMapper,
                                 InterfaceLineMapper lineMapper,
                                 TargetRecordMapper targetRecordMapper,
                                 TargetRecordHistoryMapper historyMapper,
                                 TgtPayOrderMapper tgtPayOrderMapper,
                                 DataRuleMapper dataRuleMapper,
                                 ReleaseSnapshotService releaseSnapshotService,
                                 ObjectMapper objectMapper) {
        this.requestMapper = requestMapper;
        this.headerMapper = headerMapper;
        this.lineMapper = lineMapper;
        this.targetRecordMapper = targetRecordMapper;
        this.historyMapper = historyMapper;
        this.tgtPayOrderMapper = tgtPayOrderMapper;
        this.dataRuleMapper = dataRuleMapper;
        this.releaseSnapshotService = releaseSnapshotService;
        this.objectMapper = objectMapper;
    }

    /**
     * 批次分页查询（GET /api/v1/ingestion/batches）：interfaceCode/status 精确过滤、
     * receivedFrom/receivedTo 接收日期范围（含两端），received_at 倒序 + id 倒序；
     * lineCount 为批次落库行数（标量子查询随行返回）。
     */
    @Transactional(readOnly = true)
    public PageResponse<IngestBatchSummaryResponse> listBatches(String interfaceCode, String status,
                                                                LocalDate receivedFrom, LocalDate receivedTo,
                                                                String sortField, String sortOrder,
                                                                PageRequest pageRequest) {
        long total = requestMapper.countPage(interfaceCode, status, receivedFrom, receivedTo);
        List<IngestBatchSummaryResponse> list = requestMapper
                .selectPage(interfaceCode, status, receivedFrom, receivedTo, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(this::toBatchSummary)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 接口行分页查询（GET /api/v1/ingestion/interface-lines，P3-05 既有端点扩展筛选，
     * 原参数 batchId/status 语义不变）：interfaceCode/bizNo 精确、keyword 对业务单号与
     * 业务唯一键模糊、receivedFrom/receivedTo 接收日期范围（含两端）。
     */
    @Transactional(readOnly = true)
    public PageResponse<InterfaceLineResponse> listLines(Long batchId, String status,
                                                         String interfaceCode, String bizNo, String keyword,
                                                         LocalDate receivedFrom, LocalDate receivedTo,
                                                         PageRequest pageRequest) {
        long total = lineMapper.countPage(batchId, status, interfaceCode, bizNo, keyword,
                receivedFrom, receivedTo);
        List<InterfaceLineResponse> list = lineMapper
                .selectPage(batchId, status, interfaceCode, bizNo, keyword, receivedFrom, receivedTo,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(line -> new InterfaceLineResponse(line.getId(), line.getRequestId(),
                        line.getInterfaceCode(), line.getLineNo(), line.getBizNo(),
                        line.getSourceRecordKey(), line.getStatus(), line.getErrorMessage(),
                        parseErrorDetails(line.getErrorDetails()), line.getReceivedAt()))
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 目标记录分页查询（GET /api/v1/ingestion/target-records）：targetType/accountingStatus/
     * bizNo/sourceRecordKey 精确、accountingDateFrom/To 会计日期范围（含两端），
     * 默认 accounting_date 倒序 + id 倒序；排序契约（ADR-0010）白名单字段由
     * {@code sortField}/{@code sortOrder} 透传 mapper {@code <choose>} 固定列名映射。
     */
    @Transactional(readOnly = true)
    public PageResponse<TargetRecordResponse> listTargetRecords(String targetType, String accountingStatus,
                                                                LocalDate accountingDateFrom,
                                                                LocalDate accountingDateTo,
                                                                String bizNo, String sourceRecordKey,
                                                                String sortField, String sortOrder,
                                                                PageRequest pageRequest) {
        long total = targetRecordMapper.countPage(targetType, accountingStatus,
                accountingDateFrom, accountingDateTo, bizNo, sourceRecordKey);
        List<TargetRecordResponse> list = targetRecordMapper
                .selectPage(targetType, accountingStatus, accountingDateFrom, accountingDateTo,
                        bizNo, sourceRecordKey, sortField, sortOrder,
                        pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(IngestionQueryService::toTargetRecord)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 目标穿透详情（GET /api/v1/ingestion/target-records/{id}）：目标全字段 + 来源接口行
     * （原始报文/规范化值/唯一键/行级哈希）+ 请求级 payload_hash + 业务扩展字段 +
     * 处理历史（数据规则编码/名称 + 发布版本号快照回查）。
     */
    @Transactional(readOnly = true)
    public TargetRecordDetailResponse targetRecordDetail(Long id) {
        TargetRecord target = targetRecordMapper.findById(id);
        if (target == null) {
            throw BizException.notFound("ING_TARGET_RECORD_NOT_FOUND", "目标记录不存在：id=" + id);
        }
        InterfaceLine sourceLine = lineMapper.findById(target.getSourceLineId());
        if (sourceLine == null) {
            throw new IllegalStateException("目标记录来源行缺失（数据不一致）：targetId=" + id
                    + ", sourceLineId=" + target.getSourceLineId());
        }
        // 请求级哈希：行 → 头 → 请求（来源完整链路）
        InterfaceHeader header = headerMapper.findById(sourceLine.getHeaderId());
        String requestPayloadHash = header == null ? null : requestMapper.findPayloadHash(header.getRequestId());

        TgtPayOrder payOrder = tgtPayOrderMapper.findByTargetId(id);
        TargetRecordDetailResponse.PayOrder payOrderResponse = payOrder == null ? null
                : new TargetRecordDetailResponse.PayOrder(payOrder.getTransDate(), payOrder.getAmount(),
                        payOrder.getDirection(), payOrder.getCurrency());

        List<TargetRecordHistoryItem> history =
                toHistoryItems(historyMapper.selectByTargetId(id));
        return new TargetRecordDetailResponse(toTargetRecord(target), toSourceLine(sourceLine),
                requestPayloadHash, payOrderResponse, history);
    }

    // ===== 组装辅助 =====

    private IngestBatchSummaryResponse toBatchSummary(IngestRequest request) {
        return new IngestBatchSummaryResponse(request.getId(), request.getInterfaceCode(),
                request.getSourceSystem(), request.getStatus(), request.getErrorMessage(),
                request.getTraceId() == null ? "" : request.getTraceId(),
                request.getReceivedAt(), request.getLineCount());
    }

    private static TargetRecordResponse toTargetRecord(TargetRecord target) {
        return new TargetRecordResponse(target.getId(), target.getTargetType(), target.getBizNo(),
                target.getAccountingDate(), target.getAccountingStatus(), target.getReversalStatus(),
                target.getReversalDate(), target.getRemark(), target.getBatchId(), target.getSourceLineId(),
                target.getSourceRecordKey(), target.getSourceVersion(), target.getSourcePayloadHash(),
                target.getRowVersion(), target.getCreatedAt(), target.getUpdatedAt());
    }

    private static TargetSourceLineResponse toSourceLine(InterfaceLine line) {
        return new TargetSourceLineResponse(line.getId(), line.getRequestId(), line.getInterfaceCode(),
                line.getLineNo(), line.getBizNo(), line.getSourceRecordKey(), line.getLinePayload(),
                line.getLineValues(), line.getPayloadHash(), line.getStatus(), line.getReceivedAt());
    }

    /**
     * 历史行 → 关联展示项：数据规则编码/名称经 {@code data_rule_id}（ingestion 自有表），
     * 发布版本号经 {@code rule_release_id} 快照回查（rule 服务只读）。
     * 同 id 的规则/快照按 Map 缓存去重，避免时间线逐行重复查询。
     */
    private List<TargetRecordHistoryItem> toHistoryItems(List<TargetRecordHistory> histories) {
        Map<Long, DataRule> ruleCache = new HashMap<>();
        Map<Long, Release> releaseCache = new HashMap<>();
        return histories.stream()
                .map(item -> {
                    DataRule rule = item.getDataRuleId() == null ? null
                            : ruleCache.computeIfAbsent(item.getDataRuleId(),
                                    ruleId -> dataRuleMapper.selectById(ruleId).orElse(null));
                    Release release = item.getRuleReleaseId() == null ? null
                            : releaseCache.computeIfAbsent(item.getRuleReleaseId(),
                                    releaseId -> releaseSnapshotService.findByReleaseId(releaseId).orElse(null));
                    return new TargetRecordHistoryItem(item.getId(), item.getOperation(),
                            item.getSourceVersion(), item.getInputLineHash(), item.getRuleReleaseId(),
                            item.getDataRuleId(), item.getOperator(), item.getCreatedAt(),
                            rule == null ? null : rule.code(), rule == null ? null : rule.name(),
                            release == null ? null : release.versionNo());
                })
                .toList();
    }

    /** error_details JSONB 文本 → 结构化明细列表（空/NULL 返回 null；自产 JSON 解析失败即终止） */
    private List<Map<String, Object>> parseErrorDetails(String errorDetailsJson) {
        if (errorDetailsJson == null || errorDetailsJson.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(errorDetailsJson, new TypeReference<>() {
            });
        } catch (Exception e) {
            throw new IllegalStateException("error_details 解析失败：" + e.getMessage(), e);
        }
    }
}
