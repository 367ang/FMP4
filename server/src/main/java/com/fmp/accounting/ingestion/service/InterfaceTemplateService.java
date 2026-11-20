package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.audit.api.Audited;
import com.fmp.accounting.audit.domain.AuditAction;
import com.fmp.accounting.ingestion.api.InterfaceDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceTemplateField;
import com.fmp.accounting.ingestion.api.InterfaceTemplateImportRequest;
import com.fmp.accounting.ingestion.api.InterfaceTemplateInterface;
import com.fmp.accounting.ingestion.api.InterfaceTemplateResponse;
import com.fmp.accounting.ingestion.domain.InterfaceDef;
import com.fmp.accounting.ingestion.domain.InterfaceFieldDef;
import com.fmp.accounting.ingestion.infra.InterfaceDefMapper;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.CanonicalJson;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 配置模板导入/导出用例（P3-07）：接口草稿可导出为带校验哈希的配置模板，
 * 模板经完整校验后重新导入为新草稿。
 *
 * <p>导出：头 + 全部字段行 + {@code contentHash}（对 interface 内容按发布同一构建器
 * {@link InterfaceReleaseService#buildContent} 规范序列化计算，CanonicalJson 单源），
 * 同内容导出/发布哈希一致，导入回环可复算。
 *
 * <p>导入：模板格式版本支持性 → 哈希校验（与内容重算不一致按篡改拒绝 422）→
 * 发布前全量校验（复用 {@link InterfaceReleaseService#validatePublishable}）→
 * {@code code} 冲突处理：导入一律生成新草稿，code 已存在 409 不覆盖（不覆盖已发布版本），
 * 新 code 直接建 DRAFT 草稿；成功后记录审计日志（对象=新接口 code，摘要含来源哈希）。
 */
@Service
public class InterfaceTemplateService {

    private final InterfaceDefMapper interfaceDefMapper;
    private final InterfaceFieldDefMapper interfaceFieldDefMapper;
    private final InterfaceReleaseService interfaceReleaseService;

    public InterfaceTemplateService(InterfaceDefMapper interfaceDefMapper,
                                    InterfaceFieldDefMapper interfaceFieldDefMapper,
                                    InterfaceReleaseService interfaceReleaseService) {
        this.interfaceDefMapper = interfaceDefMapper;
        this.interfaceFieldDefMapper = interfaceFieldDefMapper;
        this.interfaceReleaseService = interfaceReleaseService;
    }

    /**
     * 导出配置模板：任意状态接口均可导出（发布内容导出为跨环境重建草稿的主要用途）；
     * 接口不存在 404。
     */
    @Transactional(readOnly = true)
    public InterfaceTemplateResponse export(Long interfaceId) {
        InterfaceDef def = requireInterface(interfaceId);
        List<InterfaceFieldDef> fields = interfaceFieldDefMapper.selectByInterfaceId(interfaceId);

        Map<String, Object> content = interfaceReleaseService.buildContent(
                def.code(), def.name(), def.description(), fields);
        String contentHash = CanonicalJson.sha256Hex(CanonicalJson.serialize(content));

        List<InterfaceTemplateField> rows = fields.stream()
                .map(InterfaceTemplateService::toTemplateField)
                .toList();
        return new InterfaceTemplateResponse(InterfaceTemplateResponse.TEMPLATE_VERSION,
                new InterfaceTemplateInterface(def.code(), def.name(), def.description(), rows),
                contentHash);
    }

    /**
     * 导入配置模板生成新草稿：完整校验通过后创建接口头（一律 DRAFT、requestId 为空）
     * 与全部字段行（按草稿行同一归一规则落库）；审计由 {@code AuditedAspect} 在成功后追加。
     */
    @Audited(action = AuditAction.INSERT, objectType = "interface_def",
            objectId = "#result.code",
            afterValue = "{code: #result.code, sourceHash: #request.contentHash}")
    @Transactional
    public InterfaceDefResponse importTemplate(InterfaceTemplateImportRequest request) {
        if (request.templateVersion() == null
                || request.templateVersion() != InterfaceTemplateResponse.TEMPLATE_VERSION) {
            throw BizException.unprocessable("ING_TEMPLATE_VERSION_UNSUPPORTED",
                    "模板格式版本不支持，当前支持：v" + InterfaceTemplateResponse.TEMPLATE_VERSION,
                    Map.of("errors", List.of(Map.of("rule", "TEMPLATE_VERSION_UNSUPPORTED",
                            "message", "templateVersion=" + request.templateVersion()))));
        }

        InterfaceTemplateInterface template = request.content();
        // 模板字段行 → 原样快照（不做归一）：哈希对导入内容本身复算，篡改任意取值即失配
        List<InterfaceFieldDef> fields = template.fields() == null ? List.of() : template.fields().stream()
                .map(InterfaceTemplateService::toDomainSnapshot)
                .toList();

        // 哈希校验：与发布同一构建器重建内容后重算，不一致即内容被篡改（422，拒绝导入）
        Map<String, Object> content = interfaceReleaseService.buildContent(
                template.code(), template.name(), template.description(), fields);
        String recomputed = CanonicalJson.sha256Hex(CanonicalJson.serialize(content));
        if (!recomputed.equals(request.contentHash())) {
            throw BizException.unprocessable("ING_TEMPLATE_HASH_MISMATCH",
                    "模板内容哈希校验失败，内容可能被篡改，拒绝导入",
                    Map.of("errors", List.of(Map.of("rule", "TEMPLATE_HASH_MISMATCH",
                            "message", "contentHash 与 interface 内容重算值不一致"))));
        }

        // 发布前全量校验（字段行完整性、业务唯一键、值集引用，与发布同一口径）
        interfaceReleaseService.validatePublishable(template.code(), template.name(), fields);

        // code 冲突：导入一律生成新草稿，不覆盖既有接口（含已发布版本）
        if (interfaceDefMapper.selectByCode(template.code()).isPresent()) {
            throw BizException.conflict("ING_INTERFACE_CODE_DUPLICATED",
                    "接口编码已存在，导入不覆盖既有接口：" + template.code());
        }

        try {
            interfaceDefMapper.insert(new InterfaceDef(null, template.code(), template.name(),
                    blankToNull(template.description()), "DRAFT", null, null, null, null));
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突
            throw BizException.conflict("ING_INTERFACE_CODE_DUPLICATED",
                    "接口编码已存在，导入不覆盖既有接口：" + template.code());
        }
        Long interfaceId = interfaceDefMapper.selectByCode(template.code()).orElseThrow().id();

        for (InterfaceFieldDef field : fields) {
            // 落库走草稿行同一归一：布尔缺省 false、不参与唯一键时序号置空、显示顺序缺省 0
            InterfaceDefService.FieldPayload payload = InterfaceDefService.FieldPayload.of(field);
            interfaceFieldDefMapper.insert(new InterfaceFieldDef(null, interfaceId,
                    payload.fieldCode(), payload.fieldName(), payload.scope(), payload.fieldType(),
                    payload.required(), payload.length(), payload.precision(),
                    blankToNull(payload.valueSetCode()), payload.uniqueKeyFlag(), payload.uniqueKeyOrder(),
                    payload.displayOrder() == null ? 0 : payload.displayOrder(),
                    null, null, null));
        }

        var created = interfaceDefMapper.selectByCode(template.code()).orElseThrow();
        return new InterfaceDefResponse(created.id(), created.code(), created.name(),
                created.description(), created.status(), created.rowVersion(),
                created.createdAt(), created.updatedAt());
    }

    // ===== 私有辅助 =====

    private InterfaceDef requireInterface(Long id) {
        return interfaceDefMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("ING_INTERFACE_NOT_FOUND",
                        "接口不存在：id=" + id));
    }

    /** 模板字段行 → 领域快照（原样透传，哈希复算以导入内容为准，不提前归一）。
     *  包内开放：配置包导入（P3-11）哈希复算与导入共用同一转换。 */
    static InterfaceFieldDef toDomainSnapshot(InterfaceTemplateField field) {
        return new InterfaceFieldDef(null, null, field.fieldCode(), field.fieldName(),
                field.scope(), field.fieldType(), field.required(), field.length(), field.precision(),
                field.valueSetCode(), field.uniqueKeyFlag(), field.uniqueKeyOrder(), field.displayOrder(),
                null, null, null);
    }

    /** 领域字段行 → 模板字段行（原样透传库中取值） */
    private static InterfaceTemplateField toTemplateField(InterfaceFieldDef field) {
        return new InterfaceTemplateField(field.fieldCode(), field.fieldName(), field.scope(),
                field.fieldType(), field.required(), field.length(), field.precision(),
                field.valueSetCode(), field.uniqueKeyFlag(), field.uniqueKeyOrder(), field.displayOrder());
    }

    private static String blankToNull(String value) {
        return InterfaceDefService.isBlank(value) ? null : value;
    }
}
