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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目标同步批编排服务（P3-07 / issue #11：数据规则执行 → 目标层同步）。
 *
 * <p><b>触发方式</b>：接收事务提交后，同请求线程对本次批次的 VALIDATED 行执行同步批
 * （「同步批」= 一次接收请求的有效行集合，启动时机 = 接收完成）。HTTPS Controller 与
 * Kafka Listener（P3-W4-10 统一管线）在 receive 成功路径后调用 {@link #syncBatch}，
 * 响应摘要携带同步结果。P3-11 起另有失败重跑定时链路：job 调度器（scheduled_job 种子
 * INGESTION_SYNC）创建批次 → worker 经 shared BatchHandler SPI 调
 * {@code IngestionSyncBatchHandler} → {@link #syncRetry}（失败重试/补同步，本类）。
 * traceId 沿用 TraceContext（接收与首次同步同请求线程，天然同 trace；定时重跑链路为后台任务）。
 *
 * <p><b>版本固定（账务红线第 4 条）</b>：同步批启动时，按接口查全部 FROZEN 状态的
 * data_rule（每条规则独立执行筛选门控，多规则入同一目标为 BR-B2 场景），每条取其
 * {@code rule_release}（config_type='data_rule'，{@link ReleaseSnapshotService} 只读）最新版本的
 * content_json + dependency_json 作为唯一执行材料（还原见 {@link DataRuleSnapshotParser}，
 * P3-W4-08 起与显式更正共用）——运行时不查 data_rule_field / mapping_def / filter_group
 * 草稿表。批内一次读取、全程固定；首次同步把本次还原的快照版本集合首写
 * {@code ingest_request.sync_release_ids}（V21），失败重跑读它还原原快照、不再取最新发布版本。
 *
 * <p><b>失败重跑（P3-11 / issue #15，验收 2）</b>：{@link #syncRetry} 为 job 定时任务
 * （{@code IngestionSyncBatchHandler}，jobType=INGESTION_SYNC）的重跑入口——
 * SYNC_FAILED 行重试（行状态回 VALIDATED 重新执行）、SYNCED 行跳过（不重复写，
 * 防覆盖语义沿用 08）、DUPLICATE 行保持；重跑快照来源 = {@code sync_release_ids}
 * 原固定版本（为空时按当前最新发布版本并首写集合，语义等同首次同步）。
 * 重跑依赖记录幂等（target_record.source_record_key 唯一 + 同步批内 DUPLICATE 不覆盖），
 * 不假定上次未执行，INTERRUPTED 批次可安全重跑。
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
    private final ObjectMapper objectMapper;

    public TargetSyncService(IngestRequestMapper requestMapper,
                             InterfaceLineMapper lineMapper,
                             InterfaceHeaderMapper headerMapper,
                             InterfaceDefMapper interfaceDefMapper,
                             InterfaceVersionMapper interfaceVersionMapper,
                             DataRuleMapper dataRuleMapper,
                             TargetSyncLineExecutor lineExecutor,
                             ReleaseSnapshotService releaseSnapshotService,
                             DataRuleSnapshotParser snapshotParser,
                             ObjectMapper objectMapper) {
        this.requestMapper = requestMapper;
        this.lineMapper = lineMapper;
        this.headerMapper = headerMapper;
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceVersionMapper = interfaceVersionMapper;
        this.dataRuleMapper = dataRuleMapper;
        this.lineExecutor = lineExecutor;
        this.releaseSnapshotService = releaseSnapshotService;
        this.snapshotParser = snapshotParser;
        this.objectMapper = objectMapper;
    }

    /**
     * 同步结果摘要（响应透出）：syncStatus 为请求终态（SYNCED/SYNC_FAILED/保持 VALIDATED）；
     * syncMessage 为同步摘要统计（同步/失败/重复/跳过行数与首错）。
     */
    public record SyncOutcome(String syncStatus, String syncMessage) {
    }

    /**
     * 固定版本集合条目（{@code sync_release_ids} JSONB 数组元素）。
     */
    public record SyncReleaseRef(long dataRuleId, long releaseId) {
    }

    /**
     * 对一个接收批次执行首次同步批：版本固定 → 首写固定版本集合 → 逐行执行（行级事务）→
     * 请求状态汇总。仅 VALIDATED 请求有待同步行；重放/已同步/REJECTED 直接跳过
     * （重复推送不产生重复目标事实，首要防线为接收验证 DUPLICATE 不入库，此处为
     * 幂等重放不重复执行的兜底）。
     */
    public SyncOutcome syncBatch(Long batchId) {
        IngestRequest request = requireRequest(batchId);
        if (!STATUS_VALIDATED.equals(request.getStatus())) {
            return new SyncOutcome(request.getStatus(), "请求状态 " + request.getStatus() + "，无待同步行");
        }
        List<InterfaceLine> lines = validatedLines(batchId);
        if (lines.isEmpty()) {
            return new SyncOutcome(STATUS_VALIDATED, "无验证通过（VALIDATED）的参与行，跳过同步");
        }
        InterfaceDef def = requireInterfaceDef(request.getInterfaceCode());
        List<DataRuleSnapshot> rules = loadFrozenRules(def.id());
        if (rules.isEmpty()) {
            return new SyncOutcome(STATUS_VALIDATED, "接口无已发布（FROZEN）数据规则，参与行保持 VALIDATED 待同步");
        }
        // 首写固定版本集合（V21 红线 4）：重跑读它还原原快照；已有集合（并发/重放）不覆盖
        requestMapper.setSyncReleaseIdsIfAbsent(batchId, serializeReleaseRefs(rules));
        return executeSync(request, lines, rules, STATUS_VALIDATED, false);
    }

    /**
     * 失败重跑入口（P3-11，job 定时任务 IngestionSyncBatchHandler 的 processItem 落点）：
     * 按固定版本集合重执行同步——SYNC_FAILED 行重试（状态回 VALIDATED）、SYNCED 行跳过
     * （不重复写）、DUPLICATE 行保持；重跑快照来源 = {@code sync_release_ids} 原固定版本
     * （红线 4，改规则发布新版本不影响重跑语义；为空时按当前最新发布版本并首写集合）。
     *
     * <p>门控：请求状态 VALIDATED（待同步/规则补同步）或 SYNC_FAILED（同步失败重试）；
     * 其他状态返回摘要不执行。失败行全部无写入（目标已存在/筛选跳过）时失败原因已消除，
     * 请求终态化 SYNCED，防止定时任务对同批次的无效反复重试。
     */
    public SyncOutcome syncRetry(Long batchId) {
        IngestRequest request = requireRequest(batchId);
        String fromStatus = request.getStatus();
        if (!STATUS_VALIDATED.equals(fromStatus) && !STATUS_SYNC_FAILED.equals(fromStatus)) {
            return new SyncOutcome(fromStatus, "请求状态 " + fromStatus + "，无待同步行");
        }
        // SYNC_FAILED 行重试：状态回 VALIDATED 并清空错误承载（SYNCED 行不在选数内，自然跳过不重复写）
        lineMapper.resetSyncFailedByRequest(batchId);
        List<InterfaceLine> lines = validatedLines(batchId);
        if (lines.isEmpty()) {
            return new SyncOutcome(fromStatus, "无待同步行（" + fromStatus + "），跳过重跑");
        }
        List<DataRuleSnapshot> rules = restoreRulesForRetry(request);
        if (rules.isEmpty()) {
            return new SyncOutcome(fromStatus, "接口无已发布（FROZEN）数据规则，参与行保持 VALIDATED 待同步");
        }
        return executeSync(request, lines, rules, fromStatus, true);
    }

    // ===== 执行链（首次同步与失败重跑共用） =====

    /**
     * 逐行执行（行级事务）+ 请求状态汇总（CAS：WHERE status = fromStatus，账务红线第 5 条）。
     * retry 且无写入时终态化失败请求（失败原因已消除，防定时任务反复无效重试）。
     */
    private SyncOutcome executeSync(IngestRequest request, List<InterfaceLine> lines,
                                    List<DataRuleSnapshot> rules, String fromStatus, boolean retry) {
        Long batchId = request.getId();
        // 执行材料：头值（筛选可引用头字段）+ 行值合并；筛选求值字段白名单（接口发布版本字段）
        InterfaceHeader header = headerMapper.findByRequestId(batchId);
        Map<String, Object> headerValues = header == null ? Map.of() : snapshotParser.parseValues(header.getHeaderValues());
        InterfaceDef def = requireInterfaceDef(request.getInterfaceCode());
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

        // 请求状态汇总（条件更新 WHERE status = fromStatus；无 SYNCED/SYNC_FAILED 行保持）
        String syncStatus;
        String syncMessage;
        if (failed > 0) {
            syncStatus = STATUS_SYNC_FAILED;
            syncMessage = "同步完成 " + synced + " 行、失败 " + failed + " 行"
                    + (duplicateRules > 0 ? "、目标已存在 " + duplicateRules + " 规则次" : "")
                    + (firstError == null ? "" : "；首错：" + firstError);
            requestMapper.updateSyncStatus(batchId, fromStatus, STATUS_SYNC_FAILED, truncate(syncMessage));
        } else if (synced > 0) {
            syncStatus = STATUS_SYNCED;
            syncMessage = "同步完成 " + synced + " 行"
                    + (untouched > 0 ? "、" + untouched + " 行无规则写入保持 VALIDATED" : "")
                    + (duplicateRules > 0 ? "、目标已存在 " + duplicateRules + " 规则次" : "");
            requestMapper.updateSyncStatus(batchId, fromStatus, STATUS_SYNCED, duplicateRules == 0 ? null : truncate(syncMessage));
        } else if (retry && STATUS_SYNC_FAILED.equals(fromStatus)) {
            syncStatus = STATUS_SYNCED;
            syncMessage = "重试完成，无新增写入（目标已存在/筛选未命中），失败已消除";
            requestMapper.updateSyncStatus(batchId, fromStatus, STATUS_SYNCED, truncate(syncMessage));
        } else {
            syncStatus = fromStatus;
            syncMessage = "全部 " + untouched + " 行无规则写入（筛选未命中/目标已存在），行保持 VALIDATED";
        }
        log.info("目标同步批完成, interfaceCode={}, batchId={}, retry={}, 规则数={}, 参与行={}, synced={}, "
                        + "failed={}, untouched={}, duplicateRules={}",
                request.getInterfaceCode(), batchId, retry, rules.size(), lines.size(),
                synced, failed, untouched, duplicateRules);
        return new SyncOutcome(syncStatus, syncMessage);
    }

    /** 读请求（不存在 404）。 */
    private IngestRequest requireRequest(Long batchId) {
        IngestRequest request = requestMapper.findById(batchId);
        if (request == null) {
            throw BizException.notFound("ING_BATCH_NOT_FOUND", "接收批次不存在：batchId=" + batchId);
        }
        return request;
    }

    /** 请求的待同步行（行状态 VALIDATED；重跑入口先重置 SYNC_FAILED 行再取）。 */
    private List<InterfaceLine> validatedLines(Long batchId) {
        return lineMapper.selectByRequestId(batchId).stream()
                .filter(line -> STATUS_VALIDATED.equals(line.getStatus()))
                .toList();
    }

    private InterfaceDef requireInterfaceDef(String interfaceCode) {
        return interfaceDefMapper.selectByCode(interfaceCode)
                .orElseThrow(() -> new IllegalStateException("接口不存在（接收链保证存在）："
                        + interfaceCode));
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

    /**
     * 重跑执行材料（红线 4）：优先按 {@code sync_release_ids} 固定集合逐条还原原快照
     * （{@code releaseSnapshotService.findByReleaseId} 只读；快照不可变，改规则发布新版本
     * 不影响重跑语义）；集合为空（首次定时补同步/历史数据）按当前最新发布快照并首写集合
     * （语义等同首次同步）。快照缺失属数据损坏，终止重跑避免静默漏执行。
     */
    private List<DataRuleSnapshot> restoreRulesForRetry(IngestRequest request) {
        String refsJson = request.getSyncReleaseIds();
        if (refsJson == null || refsJson.isBlank()) {
            InterfaceDef def = requireInterfaceDef(request.getInterfaceCode());
            List<DataRuleSnapshot> rules = loadFrozenRules(def.id());
            if (!rules.isEmpty()) {
                requestMapper.setSyncReleaseIdsIfAbsent(request.getId(), serializeReleaseRefs(rules));
            }
            return rules;
        }
        List<SyncReleaseRef> refs = parseReleaseRefs(refsJson);
        List<DataRuleSnapshot> snapshots = new ArrayList<>();
        for (SyncReleaseRef ref : refs) {
            Release release = releaseSnapshotService.findByReleaseId(ref.releaseId())
                    .orElseThrow(() -> new IllegalStateException(
                            "固定版本快照不存在（发布快照不可变，属数据损坏）：releaseId=" + ref.releaseId()));
            if (!DataRuleReleaseService.SNAPSHOT_CONFIG_TYPE.equals(release.configType())) {
                throw new IllegalStateException("固定版本快照配置类型不符（数据损坏）：releaseId="
                        + ref.releaseId() + ", configType=" + release.configType());
            }
            snapshots.add(snapshotParser.toSnapshot(release));
        }
        return snapshots;
    }

    /** 规则快照 → 固定版本集合 JSON 文本（数组序 = 规则执行序）。 */
    private String serializeReleaseRefs(List<DataRuleSnapshot> rules) {
        List<Map<String, Object>> refs = new ArrayList<>();
        for (DataRuleSnapshot rule : rules) {
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("dataRuleId", rule.ruleId());
            ref.put("releaseId", rule.releaseId());
            refs.add(ref);
        }
        try {
            return objectMapper.writeValueAsString(refs);
        } catch (Exception e) {
            throw new IllegalStateException("固定版本集合序列化失败", e);
        }
    }

    private List<SyncReleaseRef> parseReleaseRefs(String refsJson) {
        try {
            return objectMapper.readValue(refsJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, SyncReleaseRef.class));
        } catch (Exception e) {
            throw new IllegalStateException("固定版本集合解析失败（数据损坏）：" + e.getMessage(), e);
        }
    }

    /** error_message 列宽截断（VARCHAR(1024)） */
    private static String truncate(String message) {
        if (message == null || message.length() <= ERROR_MESSAGE_MAX) {
            return message;
        }
        return message.substring(0, ERROR_MESSAGE_MAX);
    }
}
