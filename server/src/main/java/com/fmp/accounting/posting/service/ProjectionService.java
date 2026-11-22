package com.fmp.accounting.posting.service;

import com.fmp.accounting.posting.infra.ProjectionMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 投影服务——凭证事实生效后的汇总层/科目层增量维护（P4-08；概要设计 §7.7，红线 3）。
 *
 * <p>调用契约：由调用方在凭证落库/复核通过/红冲/回滚的**同一本地事务**内调用（红线 3 同事务投影），
 * 本服务不自建事务边界外的投影。维度值（凭证表汇总字段）由持有快照的调用方提取传入——
 * posting 按传入维度落投影、不解释快照。
 *
 * <p>幂等模型（§7.6-6）：{@code projection_ledger (voucher_id, APPLY|REVERSE)} 各自唯一，
 * 抢占失败即重放跳过（重放只生效一次）；REVERSE 与 APPLY 严格对称（对同一维度行带符号累加，
 * sign = ±1），回滚重试不重复冲减；红冲凭证（负数分录）走 APPLY 按自身维度落负向值（R1 表示，
 * 无借贷互换），同期间红冲对净 0。
 *
 * <p>「投影可重算」：{@link #verifyIntegrity()} 提供「投影 == SUM(有效分录)」的关账平衡校验 SQL
 * 接口（P5-04 调用）；不交付运行时重算命令，漂移视为 S1 停机排查（grilling 决议 D14）。
 */
@Service
public class ProjectionService {

    /** APPLY 正向累加 */
    private static final BigDecimal SIGN_POSITIVE = BigDecimal.ONE;

    /** REVERSE 对称冲减 */
    private static final BigDecimal SIGN_NEGATIVE = BigDecimal.ONE.negate();

    private final ProjectionMapper projectionMapper;

    /** 台账维度 JSON 解析（读取自 CanonicalJson 序列化产物，键序确定） */
    private static final ObjectMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final TypeReference<Map<String, String>> DIMENSION_TYPE = new TypeReference<>() { };

    public ProjectionService(ProjectionMapper projectionMapper) {
        this.projectionMapper = projectionMapper;
    }

    /**
     * 正向应用投影：凭证生效/红冲凭证落库时调用。
     *
     * @param voucherId       已落库凭证（分录非空）
     * @param dimensionValues 凭证表汇总维度值（键 = field_code，值字符串化；非空）
     */
    @Transactional
    public void apply(Long voucherId, Map<String, String> dimensionValues) {
        requireDimension(dimensionValues);
        // 幂等抢占（§7.6-6）：抢占失败即重放，只生效一次；APPLY 登记固化维度（V32）
        String dimensionJson = CanonicalJson.serialize(dimensionValues);
        if (projectionMapper.claim(voucherId, "APPLY", dimensionJson,
                CanonicalJson.sha256Hex(dimensionJson)) == null) {
            return;
        }
        upsert(voucherId, dimensionValues, SIGN_POSITIVE);
    }

    /**
     * 反向冲减投影：财务回滚原凭证逻辑失效时调用。
     *
     * <p>严格对称：仅对已 APPLY 的凭证冲减同一维度行（红冲/回滚必发生在已生效凭证上）；
     * 幂等抢占由 {@code (voucher_id, REVERSE)} 唯一兜底，回滚重试不重复冲减。
     */
    @Transactional
    public void reverse(Long voucherId, Map<String, String> dimensionValues) {
        requireDimension(dimensionValues);
        if (!projectionMapper.hasApply(voucherId)) {
            throw BizException.conflict("POST_PROJECTION_REVERSE_WITHOUT_APPLY",
                    "凭证尚未正向投影，不得反向冲减：" + voucherId);
        }
        if (projectionMapper.claim(voucherId, "REVERSE", null, null) == null) {
            return;
        }
        upsert(voucherId, dimensionValues, SIGN_NEGATIVE);
    }

    /**
     * 投影完整性校验（只读）：台账完整性 + 科目层「投影 == SUM(已投影凭证有效分录)」重算比对。
     *
     * @return 差异描述清单；空表示一致，非空即 S1 漂移（停机排查）
     */
    @Transactional(readOnly = true)
    public List<String> verifyIntegrity() {
        List<String> diffs = new ArrayList<>();
        diffs.addAll(projectionMapper.ledgerIntegrityDiff());
        diffs.addAll(projectionMapper.subjectReconcileDiff());
        return diffs;
    }

    private void requireDimension(Map<String, String> dimensionValues) {
        if (dimensionValues == null || dimensionValues.isEmpty()) {
            throw BizException.badRequest("POST_PROJECTION_DIMENSION_REQUIRED",
                    "投影维度值不能为空（凭证表汇总字段至少一项）");
        }
    }

    /**
     * 读取凭证 APPLY 台账固化的维度值（红冲复制同维度对冲、回滚按原凭证维度冲减，红线 6 不重算）。
     *
     * @throws BizException 凭证未投影或台账维度缺失
     */
    @Transactional(readOnly = true)
    public Map<String, String> dimensionOf(Long voucherId) {
        String json = projectionMapper.selectApplyDimension(voucherId);
        if (json == null || json.isBlank()) {
            throw BizException.conflict("POST_PROJECTION_DIMENSION_MISSING",
                    "凭证 APPLY 台账缺少维度记录：" + voucherId);
        }
        try {
            return JSON_MAPPER.readValue(json, DIMENSION_TYPE);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("台账维度 JSON 解析失败：" + voucherId, e);
        }
    }

    private void upsert(Long voucherId, Map<String, String> dimensionValues, BigDecimal sign) {
        // CanonicalJson 键序固定 + 金额十进制字符串 → 同维度产出同 dimension_hash（重放/比对可复现）
        String dimensionJson = CanonicalJson.serialize(dimensionValues);
        String dimensionHash = CanonicalJson.sha256Hex(dimensionJson);
        projectionMapper.upsertEntryDailySummary(voucherId, dimensionJson, dimensionHash, sign);
        projectionMapper.upsertSubjectDailyActivity(voucherId, sign);
    }
}
