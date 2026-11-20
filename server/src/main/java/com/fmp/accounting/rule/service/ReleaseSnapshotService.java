package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.infra.ReleaseMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 通用发布快照写入服务（P3-07）：按调用方给定的内容/依赖写一条不可变 {@code rule_release} 快照。
 *
 * <p>与 {@link RuleReleaseService#freeze} 的区别：freeze 负责「打包 filter_group/mapping_def
 * 内容并迁移状态」的完整用例；本服务只承担「按给定内容写不可变快照」这一通用职责——
 * 内容与依赖由调用方构建传入，版本号由本服务分配（max+1，唯一索引兜底并发），
 * 二者共用 {@link ReleaseMapper}。供 ingestion 等模块以 {@code config_type='interface_def'}
 * 写发布快照（跨模块调服务为合规方向，参照 ValueSetReadService 先例；
 * 表所有权仍在 rule，调用方不得直达 rule.infra）。
 *
 * <p>{@code content_hash} 由 {@link CanonicalJson} 规范序列化后计算（单源，同内容可复现）；
 * 有效期口径：调用方未声明有效期的配置（如 interface_def 无有效期列）统一取发布当日为
 * {@code effective_from} 并固化、{@code effective_to} 为空（长期有效，停用走配置自身状态，
 * 不经快照有效期表达）。
 */
@Service
public class ReleaseSnapshotService {

    /** 无登录上下文时的操作人缺省值（与 RuleReleaseService 一致） */
    private static final String DEFAULT_OPERATOR = "system";

    private final ReleaseMapper releaseMapper;

    public ReleaseSnapshotService(ReleaseMapper releaseMapper) {
        this.releaseMapper = releaseMapper;
    }

    /**
     * 写入一条不可变发布快照。
     *
     * @param configType 配置类型（如 {@code interface_def}；须非空白）
     * @param configId   配置对象业务主键（对应各配置头表 id）
     * @param content    内容快照（以 LinkedHashMap 固定键序、稳定列表顺序构造；序列化规范单源）
     * @param dependency 依赖版本快照（值集等；可为 {@code null}）
     * @param operator   操作人（空白按 {@code system} 处理）
     * @return 快照 release_id（供调用方留痕）
     */
    @Transactional
    public Long snapshot(String configType, Long configId,
                         Map<String, Object> content, Map<String, Object> dependency,
                         String operator) {
        if (configType == null || configType.isBlank()) {
            throw BizException.badRequest("RULE_RELEASE_INVALID_CONFIG_TYPE",
                    "configType 不能为空");
        }
        if (content == null) {
            throw BizException.badRequest("RULE_RELEASE_CONTENT_REQUIRED",
                    "发布快照内容不能为空：configType=" + configType + ", configId=" + configId);
        }
        String contentJson = CanonicalJson.serialize(content);
        String dependencyJson = dependency == null ? null : CanonicalJson.serialize(dependency);
        int versionNo = nextVersion(configType, configId);
        Release release = new Release(null, configType, configId, versionNo,
                contentJson, CanonicalJson.sha256Hex(contentJson), dependencyJson,
                LocalDate.now(), null, normalizeOperator(operator), null);
        try {
            releaseMapper.insert(release);
        } catch (DuplicateKeyException e) {
            // 并发兜底：(config_type, config_id, version_no) 唯一冲突，事务已中止，仅抛语义化 409
            throw BizException.conflict("RULE_RELEASE_VERSION_CONFLICT", "快照版本号冲突，请重试");
        }
        // Release 为 record 无 setter，主键由序列生成不回填：插入后按配置线重查（与 RuleReleaseService 一致）
        return releaseMapper.selectByConfig(configType, configId).stream()
                .filter(r -> r.versionNo().equals(release.versionNo()))
                .findFirst()
                .map(Release::releaseId)
                .orElseThrow(() -> new IllegalStateException("快照插入后读取失败"));
    }

    /** 同一配置线内版本号取 max+1（发布事务内分配，唯一索引兜底并发） */
    private int nextVersion(String configType, Long configId) {
        Integer max = releaseMapper.selectMaxVersionNo(configType, configId);
        return max == null ? 1 : max + 1;
    }

    /**
     * 查询配置线全部快照（P3-06：version_no 倒序，最新在前；只读）。
     * 供数据规则等配置的版本历史端点读取（调用方经本服务访问，不直达 rule.infra）。
     */
    @Transactional(readOnly = true)
    public List<Release> listSnapshots(String configType, Long configId) {
        return releaseMapper.selectByConfig(configType, configId);
    }

    /**
     * 按主键查询单条快照（P3-W4-09 目标穿透：按 target_record_history.rule_release_id
     * 回查快照版本号；只读。调用方经本服务访问，不直达 rule.infra）。
     *
     * @return 快照；不存在时为空
     */
    @Transactional(readOnly = true)
    public Optional<Release> findByReleaseId(Long releaseId) {
        return Optional.ofNullable(releaseMapper.selectById(releaseId));
    }

    private static String normalizeOperator(String operator) {
        if (operator == null || operator.isBlank()) {
            return DEFAULT_OPERATOR;
        }
        return operator.trim();
    }
}
