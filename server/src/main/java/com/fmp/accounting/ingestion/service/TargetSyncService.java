package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.domain.DataRule;
import com.fmp.accounting.ingestion.domain.IngestRequest;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceHeader;
import com.fmp.accounting.ingestion.domain.InterfaceLine;
import com.fmp.accounting.ingestion.infra.DataRuleMapper;
import com.fmp.accounting.ingestion.infra.IngestRequestMapper;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceHeaderMapper;
import com.fmp.accounting.ingestion.infra.InterfaceLineMapper;
import com.fmp.accounting.ingestion.infra.InterfaceVersionMapper;
import com.fmp.accounting.rule.domain.FilterFieldMeta;
import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.service.ReleaseSnapshotService;
import com.fmp.accounting.shared.api.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 目标同步批编排服务（P3-07 / issue #11：数据规则执行 → 目标层同步）。
 *
 * <p><b>触发方式</b>：接收事务提交后，同请求线程对本次批次的 VALIDATED 行执行同步批
 * （「同步批」= 一次接收请求的有效行集合，启动时机 = 接收完成）。HTTPS Controller 与
 * Kafka Listener（P3-W4-10 统一管线）在 receive 成功路径后调用 {@link #syncBatch}，
 * 响应摘要携带同步结果；无异步 worker（批次调度归票据 11 的后续票）、无新端点
 * （同步随接收自动执行，批次查询可查终态）。
 * traceId 沿用 TraceContext（同步与接收同请求线程，天然同 trace）。
 *
 * <p><b>版本固定（账务红线第 4 条）</b>：同步批启动时，按接口查全部 FROZEN 状态的
 * data_rule（每条规则独立执行筛选门控，多规则入同一目标为 BR-B2 场景），每条取其
 * {@code rule_release}（config_type='data_rule'，{@link ReleaseSnapshotService} 只读）最新版本的
 * content_json + dependency_json 作为唯一执行材料（还原见 {@link DataRuleSnapshotParser}，
 * P3-W4-08 起与显式更正共用）——运行时不查 data_rule_field / mapping_def / filter_group
 * 草稿表。批内一次读取、全程固定；重试沿用原版本（重跑归后续票）。
 *
 * <p><b>执行链（每行 × 每规则）</b>：筛选门控（复用 rule 模块 FilterEvaluator，row 为
 * line_values + header_values 合并值，未命中跳过不计失败）→ 字段传递（SOURCE_FIELD /
 * CONSTANT / MAPPING，映射经 rule 模块 MappingExecutor 纯函数）→ 金额符号（'-1' 取反）
 * → 类型兜底（解析失败行 SYNC_FAILED）→ 写目标（行级事务 + 处理历史，见
 * {@link TargetSyncLineExecutor}；防覆盖收窄见该类说明——同步批内不再自动更新任何已有目标）。
 *
 * <p><b>请求状态机</b>（ingest_request.status）：
 * <table border="1">
 *   <tr><th>同步结果</th><th>请求状态</th></tr>
 *   <tr><td>全部参与行 SYNCED</td><td>VALIDATED → SYNCED</td></tr>
 *   <tr><td>存在 SYNC_FAILED 行</td><td>VALIDATED → SYNC_FAILED（error_message 承载摘要统计）</td></tr>
 *   <tr><td>无参与行（全部 DUPLICATE/筛选跳过/无 FROZEN 规则）</td><td>保持 VALIDATED</td></tr>
 * </table>
 * 状态迁移使用带前置状态（VALIDATED）的条件更新（账务红线第 5 条 CAS 风格）。
 * 验证阶段 DUPLICATE 行不参与同步（保持 DUPLICATE）；幂等重放/已同步/REJECTED 请求直接跳过。
 *
 * <p>红线：金额全程 BigDecimal（NUMERIC(28,2)），禁止浮点与规则内 now()/随机（确定性，红线 8）；
 * HTTPS 与 Kafka（P3-W4-10 统一管线）两通道共用本服务，同步与防覆盖语义单源。
 */
@Service
public class TargetSyncService {

    private static final Logger log = LoggerFactory.getLogger(TargetSyncService.class);

    /** 请求状态（V14 ingest_request.status；目标同步由 VALIDATED 迁移至 SYNCED/SYNC_FAILED） */
    private static final String STATUS_VALIDATED = "VALIDATED";
    private static final String STATUS_SYNCED = "SYNCED";
    private static final String STATUS_SYNC_FAILED = "SYNC_FAILED";

    /** ingest_request.error_message 列宽（VARCHAR(1024)） */
    private static final int ERROR_MESSAGE_MAX = 1024;

    private final IngestRequestMapper requestMapper;
    private final InterfaceLineMapper lineMapper;
    private final InterfaceHeaderMapper headerMapper;
    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceVersionMapper interfaceVersionMapper;
    private final DataRuleMapper dataRuleMapper;
    private final TargetSyncLineExecutor lineExecutor;
    private final ReleaseSnapshotService releaseSnapshotService;
    private final DataRuleSnapshotParser snapshotParser;

    public TargetSyncService(IngestRequestMapper requestMapper,
                             InterfaceLineMapper lineMapper,
                             InterfaceHeaderMapper headerMapper,
                             InterfaceDefMapper interfaceDefMapper,
                             InterfaceVersionMapper interfaceVersionMapper,
                             DataRuleMapper dataRuleMapper,
                             TargetSyncLineExecutor lineExecutor,
                             ReleaseSnapshotService releaseSnapshotService,
                             DataRuleSnapshotParser snapshotParser) {
        this.requestMapper = requestMapper;
        this.lineMapper = lineMapper;
        this.headerMapper = headerMapper;
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceVersionMapper = interfaceVersionMapper;
        this.dataRuleMapper = dataRuleMapper;
        this.lineExecutor = lineExecutor;
        this.releaseSnapshotService = releaseSnapshotService;
        this.snapshotParser = snapshotParser;
    }

    /**
     * 同步结果摘要（响应透出）：syncStatus 为请求终态（SYNCED/SYNC_FAILED/保持 VALIDATED）；
     * syncMessage 为同步摘要统计（同步/失败/重复/跳过行数与首错）。
     */
    public record SyncOutcome(String syncStatus, String syncMessage) {
    }

    /**
     * 对一个接收批次执行同步批：版本固定 → 逐行执行（行级事务）→ 请求状态汇总。
     * 仅 VALIDATED 请求有待同步行；重放/已同步/REJECTED 直接跳过（重复推送不产生重复目标事实，
     * 首要防线为接收验证 DUPLICATE 不入库，此处为幂等重放不重复执行的兜底）。
     */
    public SyncOutcome syncBatch(Long batchId) {
        IngestRequest request = requestMapper.findById(batchId);
        if (request == null) {
            throw BizException.notFound("ING_BATCH_NOT_FOUND", "接收批次不存在：batchId=" + batchId);
        }
        if (!STATUS_VALIDATED.equals(request.getStatus())) {
            return new SyncOutcome(request.getStatus(), "请求状态 " + request.getStatus() + "，无待同步行");
        }
        List<InterfaceLine> lines = lineMapper.selectByRequestId(batchId).stream()
                .filter(line -> STATUS_VALIDATED.equals(line.getStatus()))
                .toList();
        if (lines.isEmpty()) {
            return new SyncOutcome(STATUS_VALIDATED, "无验证通过（VALIDATED）的参与行，跳过同步");
        }

        // 版本固定（红线 4）：FROZEN 规则清单 + 每条最新发布快照，批内一次读取、全程固定
        InterfaceDef def = interfaceDefMapper.selectByCode(request.getInterfaceCode())
                .orElseThrow(() -> new IllegalStateException("接口不存在（接收链保证存在）："
                        + request.getInterfaceCode()));
        List<DataRuleSnapshot> rules = loadFrozenRules(def.id());
        if (rules.isEmpty()) {
            return new SyncOutcome(STATUS_VALIDATED, "接口无已发布（FROZEN）数据规则，参与行保持 VALIDATED 待同步");
        }

        // 执行材料：头值（筛选可引用头字段）+ 行值合并；筛选求值字段白名单（接口发布版本字段）
        InterfaceHeader header = headerMapper.findByRequestId(batchId);
        Map<String, Object> headerValues = header == null ? Map.of() : snapshotParser.parseValues(header.getHeaderValues());
        List<FilterFieldMeta> filterFieldMetas = snapshotParser.filterFieldMetasOf(
                interfaceVersionMapper.selectByInterfaceId(def.id()));

        // 逐行执行（行级事务：写目标 + 行状态同事务；单行失败隔离，不回滚其他行）
        int synced = 0;
        int failed = 0;
        int untouched = 0;
        int duplicateRules = 0;
        String firstError = null;
        for (InterfaceLine line : lines) {
            Map<String, Object> row = snapshotParser.mergeRow(headerValues, line.getLineValues());
            TargetSyncLineExecutor.LineSyncResult result = lineExecutor.processLine(
                    line, row, rules, filterFieldMetas, request.getPayloadHash());
            switch (result.status()) {
                case STATUS_SYNCED -> synced++;
                case STATUS_SYNC_FAILED -> {
                    failed++;
                    if (firstError == null) {
                        firstError = result.firstError();
                    }
                }
                default -> untouched++;
            }
            duplicateRules += result.duplicateRules();
        }

        // 请求状态汇总（条件更新 WHERE status='VALIDATED'；无 SYNCED/SYNC_FAILED 行保持 VALIDATED）
        String syncStatus;
        String syncMessage;
        if (failed > 0) {
            syncStatus = STATUS_SYNC_FAILED;
            syncMessage = "同步完成 " + synced + " 行、失败 " + failed + " 行"
                    + (duplicateRules > 0 ? "、目标已存在 " + duplicateRules + " 规则次" : "")
                    + (firstError == null ? "" : "；首错：" + firstError);
            requestMapper.updateSyncStatus(batchId, STATUS_SYNC_FAILED, truncate(syncMessage));
        } else if (synced > 0) {
            syncStatus = STATUS_SYNCED;
            syncMessage = "同步完成 " + synced + " 行"
                    + (untouched > 0 ? "、" + untouched + " 行无规则写入保持 VALIDATED" : "")
                    + (duplicateRules > 0 ? "、目标已存在 " + duplicateRules + " 规则次" : "");
            requestMapper.updateSyncStatus(batchId, STATUS_SYNCED, duplicateRules == 0 ? null : truncate(syncMessage));
        } else {
            syncStatus = STATUS_VALIDATED;
            syncMessage = "全部 " + untouched + " 行无规则写入（筛选未命中/目标已存在），行保持 VALIDATED";
        }
        log.info("目标同步批完成, interfaceCode={}, batchId={}, 规则数={}, 参与行={}, synced={}, "
                        + "failed={}, untouched={}, duplicateRules={}",
                request.getInterfaceCode(), batchId, rules.size(), lines.size(),
                synced, failed, untouched, duplicateRules);
        return new SyncOutcome(syncStatus, syncMessage);
    }

    // ===== 版本固定：快照还原（批内一次读取，全程固定） =====

    /**
     * 按接口查全部 FROZEN 数据规则并还原执行快照（release_id 取每条规则最新版本，
     * {@code releaseSnapshotService.listSnapshots} version_no 倒序首行；规则按 id 升序执行，确定性）。
     * FROZEN 而无快照属数据损坏（发布事务保证快照同写），终止同步避免静默漏执行。
     */
    private List<DataRuleSnapshot> loadFrozenRules(Long interfaceId) {
        List<DataRule> frozen = dataRuleMapper.selectFrozenByInterfaceId(interfaceId);
        List<DataRuleSnapshot> snapshots = new ArrayList<>();
        for (DataRule rule : frozen) {
            List<Release> releases = releaseSnapshotService.listSnapshots(
                    DataRuleReleaseService.SNAPSHOT_CONFIG_TYPE, rule.id());
            if (releases.isEmpty()) {
                throw new IllegalStateException("数据规则已发布但无快照（发布事务保证快照同写）：" + rule.code());
            }
            snapshots.add(snapshotParser.toSnapshot(releases.get(0)));
        }
        return snapshots;
    }

    /** error_message 列宽截断（VARCHAR(1024)） */
    private static String truncate(String message) {
        if (message == null || message.length() <= ERROR_MESSAGE_MAX) {
            return message;
        }
        return message.substring(0, ERROR_MESSAGE_MAX);
    }
}
