package com.fmp.accounting.masterdata.service;

import com.fmp.accounting.masterdata.api.SubjectCreateRequest;
import com.fmp.accounting.masterdata.api.SubjectImportResult;
import com.fmp.accounting.masterdata.api.SubjectResponse;
import com.fmp.accounting.masterdata.api.SubjectStatusRequest;
import com.fmp.accounting.masterdata.api.SubjectTreeNode;
import com.fmp.accounting.masterdata.api.SubjectUpdateRequest;
import com.fmp.accounting.masterdata.domain.Subject;
import com.fmp.accounting.masterdata.infra.SubjectMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageRequest;
import com.fmp.accounting.shared.api.PageResponse;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 科目用例（P2-02 查询 + P2-06 新增/编辑/初始化导入 + P2-07 冻结/解冻与删除约束）。
 *
 * <p>不可改项（编码/级别/属性/余额方向）在编辑时与库中值比对，不一致拒绝（PRD §4.2）；
 * 名称+币种重复校验（PRD §4.2「该科目已存在，无需增加」）；编码按「父级编码 + 本级段」生成；
 * 导入整批在同一事务内执行：行级校验失败记录行级错误、不中断其余行，但任一行数据库写入失败
 * （如编码重复触发唯一索引）会使事务中止，整批回滚、不部分落库。
 *
 * <p>冻结/解冻为状态迁移 CAS（账务红线第 5 条）：带前置状态 + {@code row_version} 条件更新，
 * 影响行数 0 即停止并返回 409；删除前校验子级/冻结/引用/凭证约束（概要设计 §5.3 + PRD §4.2）。
 */
@Service
public class SubjectService {

    /** 配置状态三值（与 rule 模块 ConfigStatus 一致） */
    private static final Set<String> STATUSES = Set.of("DRAFT", "FROZEN", "DISABLED");

    /** 余额方向二值（V8 列注释 + PRD §4.2） */
    private static final Set<String> BALANCE_DIRECTIONS = Set.of("DEBIT", "CREDIT");

    private static final String DEFAULT_STATUS = "DRAFT";

    /** 导入模板表头（与解析列一一对应） */
    private static final String IMPORT_HEADER = "parentCode,code,name,nameEn,level,attribute,balanceDirection,"
            + "currency,status,effectiveFrom,effectiveTo,remark";

    private final SubjectMapper subjectMapper;
    private final ReferenceQueryService referenceQueryService;

    public SubjectService(SubjectMapper subjectMapper, ReferenceQueryService referenceQueryService) {
        this.subjectMapper = subjectMapper;
        this.referenceQueryService = referenceQueryService;
    }

    /**
     * 分页查询平铺科目列表（按编码升序）。
     *
     * @param code        编码模糊条件，{@code null} 表示不过滤
     * @param name        名称模糊条件，{@code null} 表示不过滤
     * @param pageRequest 分页参数 page/pageSize
     */
    @Transactional(readOnly = true)
    public PageResponse<SubjectResponse> page(String code, String name, PageRequest pageRequest) {
        long total = subjectMapper.count(code, name);
        var list = subjectMapper
                .selectPage(code, name, pageRequest.getPageSize(), pageRequest.offset())
                .stream()
                .map(SubjectService::toResponse)
                .toList();
        return PageResponse.of(total, pageRequest, list);
    }

    /**
     * 组装三级科目树：一级科目（{@code parentId == null} 或上级缺失）为根，
     * 下级按 {@code parentId} 挂载为 {@code children}；列表与 children 均按编码升序。
     */
    @Transactional(readOnly = true)
    public List<SubjectTreeNode> tree() {
        return buildTree(subjectMapper.selectAll());
    }

    /**
     * 新增科目（P2-06）：{@code code} 为本级段，有上级时完整编码 = 父级编码 + 本级段；
     * 无上级（一级科目）时完整编码即 {@code code}。
     *
     * <p>同一 {@code requestId} 重放返回首次创建结果（概要设计 §10.1，数据库部分唯一索引兜底并发；
     * 幂等查询置于业务校验之前，避免重放时因 code/名称+币种已存在误报 409）。
     *
     * <p>校验：有效期、状态、余额方向、级别与上级一致性、编码唯一、名称+币种唯一
     * （数据库唯一索引兜底并发）。
     */
    @Transactional
    public SubjectResponse create(SubjectCreateRequest request) {
        var existing = subjectMapper.selectByRequestId(request.requestId());
        if (existing.isPresent()) {
            // 幂等重放：同一 requestId 返回首次创建结果
            return toResponse(existing.get());
        }
        Subject subject = validateAndBuildNew(request.parentId(), request.code(), request.name(),
                request.nameEn(), request.level(), request.attribute(), request.balanceDirection(),
                request.currency(), DEFAULT_STATUS, request.effectiveFrom(), request.effectiveTo(),
                request.remark(), request.requestId());
        try {
            subjectMapper.insert(subject);
        } catch (DuplicateKeyException e) {
            // 并发兜底：唯一索引冲突时事务已中止，仅向上抛出语义化冲突，不再访问数据库
            throw BizException.conflict("MD_SUBJECT_CODE_DUPLICATED",
                    "科目编码已存在：" + subject.code());
        }
        return toResponse(requireByCode(subject.code()));
    }

    /**
     * 更新科目（P2-06）：编码/级别/属性/余额方向与库中值比对，不一致拒绝（PRD §4.2）；
     * 乐观锁 {@code rowVersion} 条件更新，冲突 409；名称+币种重复校验排除自身。
     */
    @Transactional
    public SubjectResponse update(Long id, SubjectUpdateRequest request) {
        Subject existing = requireExists(id);
        requireDraftForUpdate(existing.status(), "MD_SUBJECT_FROZEN", "科目");
        requireUnchanged("编码", existing.code(), request.code());
        requireUnchanged("级别", existing.level(), request.level());
        requireUnchanged("属性", existing.attribute(), request.attribute());
        requireUnchanged("余额方向", existing.balanceDirection(), request.balanceDirection());

        validatePeriod(request.effectiveFrom(), request.effectiveTo());
        requireBalanceDirection(request.balanceDirection());

        if (subjectMapper.countByNameAndCurrency(request.name(), request.currency(), id) > 0) {
            throw BizException.conflict("MD_SUBJECT_NAME_CURRENCY_DUPLICATED",
                    "该科目已存在，无需增加（名称+币种重复）：" + request.name() + "/" + request.currency());
        }

        var updated = new Subject(id, existing.parentId(), existing.code(), request.name(),
                request.nameEn(), existing.level(), existing.attribute(), existing.balanceDirection(),
                request.currency(), existing.status(), request.effectiveFrom(), request.effectiveTo(),
                request.remark(), existing.requestId(), request.rowVersion(), null, null);
        int rows = subjectMapper.update(updated);
        if (rows == 0) {
            throw BizException.conflict("MD_SUBJECT_VERSION_CONFLICT",
                    "科目已被其他操作更新，请刷新后重试");
        }
        return toResponse(requireExists(id));
    }

    // ===== P2-07 冻结/解冻与删除约束 =====

    /**
     * 冻结科目（P2-07，概要设计 §5.2：FROZEN 内容不可变）。
     *
     * <p>状态迁移 CAS（账务红线第 5 条）：前置 DRAFT + {@code row_version} 条件更新，
     * 成功后 FROZEN 且 {@code row_version + 1}；影响行数 0 即停止——先区分版本冲突（409），
     * 否则为非法状态迁移（重复冻结、DISABLED→FROZEN 等，409）。
     */
    @Transactional
    public SubjectResponse freeze(Long id, SubjectStatusRequest request) {
        requireExists(id);
        int rows = subjectMapper.freeze(id, request.rowVersion());
        if (rows == 0) {
            throw statusConflict(id, request.rowVersion(), "FROZEN", "DRAFT", "冻结");
        }
        return toResponse(requireExists(id));
    }

    /**
     * 解冻科目（P2-07，与冻结对称）：前置 FROZEN + {@code row_version} 条件更新，
     * 成功后 DRAFT 且 {@code row_version + 1}；影响行数 0 即停止（版本冲突或非法迁移，409）。
     */
    @Transactional
    public SubjectResponse unfreeze(Long id, SubjectStatusRequest request) {
        requireExists(id);
        int rows = subjectMapper.unfreeze(id, request.rowVersion());
        if (rows == 0) {
            throw statusConflict(id, request.rowVersion(), "DRAFT", "FROZEN", "解冻");
        }
        return toResponse(requireExists(id));
    }

    /**
     * 删除科目（P2-07，概要设计 §5.3「已被引用不可物理删除」+ PRD §4.2 删除约束）：
     *
     * <ol>
     *   <li>有子级科目 → 409（父级不可删，除非无子级）；</li>
     *   <li>FROZEN 状态 → 409（冻结态拒绝删除，需先解冻——冻结语义为内容不可变）；</li>
     *   <li>被其他配置引用 → 409（复用 {@link ReferenceQueryService}，P3 接入真实引用后自动生效）；</li>
     *   <li>已生成凭证 → 当前 P2 无凭证生成，预留扩展点（P3 账务明细/科目明细按 subject_id
     *       引用科目后，在此补校验拒绝删除）；</li>
     *   <li>均通过 → 物理删除。</li>
     * </ol>
     */
    @Transactional
    public void delete(Long id) {
        Subject existing = requireExists(id);
        if (subjectMapper.countChildren(id) > 0) {
            throw BizException.conflict("MD_SUBJECT_HAS_CHILDREN",
                    "科目存在下级科目，不可删除（请先删除或迁移子级）：id=" + id);
        }
        if ("FROZEN".equals(existing.status())) {
            throw BizException.conflict("MD_SUBJECT_FROZEN",
                    "科目已冻结，不可删除（请先解冻）：id=" + id);
        }
        if (!referenceQueryService.listReferences("SUBJECT", id).isEmpty()) {
            throw BizException.conflict("MD_SUBJECT_REFERENCED",
                    "科目已被引用，不可删除：id=" + id);
        }
        // P3 扩展点：已生成凭证（posting 模块账务明细/科目明细引用 subject_id）时拒绝删除
        subjectMapper.deleteById(id);
    }

    /**
     * 状态迁移 CAS 失败判定：先区分版本冲突（409），否则为非法状态迁移（当前状态非期望前置态，409）。
     */
    private BizException statusConflict(Long id, Long rowVersion, String targetStatus,
                                        String expectedStatus, String action) {
        var current = requireExists(id);
        if (!current.rowVersion().equals(rowVersion)) {
            return BizException.conflict("MD_SUBJECT_VERSION_CONFLICT",
                    "科目已被其他操作更新，请刷新后重试");
        }
        return BizException.conflict("MD_SUBJECT_INVALID_STATUS_TRANSITION",
                action + "仅支持 " + expectedStatus + " → " + targetStatus + "，当前状态：" + current.status());
    }

    /**
     * 科目初始化导入模板：CSV 文本（UTF-8），{@code #} 开头行为列说明（解析时忽略），
     * 其后为表头行与数据行。
     */
    @Transactional(readOnly = true)
    public String importTemplate() {
        return "# 科目初始化导入模板（# 开头为说明行，导入时忽略）\n"
                + "# parentCode 为空表示一级科目；code 为本级段（有上级时最终编码=父级编码+本级段）\n"
                + "# level 与上级对应：一级=1、二级=2、三级=3；balanceDirection 取值 DEBIT/CREDIT\n"
                + "# status 可留空（缺省 DRAFT），取值 DRAFT/FROZEN/DISABLED；日期格式 yyyy-MM-dd\n"
                + IMPORT_HEADER + "\n";
    }

    /**
     * 批量导入科目（P2-06）：解析 CSV，逐行校验并写入。
     *
     * <p>整批在同一事务内执行：行级校验失败记录行级错误、不中断其余行；但任一行数据库写入失败
     * （如编码重复触发唯一索引）会使 PG 事务中止，整批回滚、不部分落库——
     * 同一事务内先捕获再统一抛出的失败不会部分落库。
     */
    @Transactional
    public SubjectImportResult importSubjects(MultipartFile file) {
        List<String> lines;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            lines = reader.lines().toList();
        } catch (IOException e) {
            throw BizException.badRequest("MD_SUBJECT_IMPORT_READ_FAILED", "导入文件读取失败：" + e.getMessage());
        }

        List<SubjectImportResult.Row> rows = new ArrayList<>();
        int successCount = 0;
        int failedCount = 0;
        int total = 0;

        for (int i = 0; i < lines.size(); i++) {
            int lineNo = i + 1;
            String raw = lines.get(i);
            String trimmed = raw == null ? "" : raw.trim();
            // 空行与 # 说明行忽略
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            List<String> cells = parseCsvLine(raw);
            if (total == 0 && !cells.isEmpty() && "parentcode".equalsIgnoreCase(cells.get(0).trim())) {
                // 表头行不计入数据
                continue;
            }
            total++;
            SubjectImportResult.Row row = importRow(lineNo, cells);
            rows.add(row);
            if (row.success()) {
                successCount++;
            } else {
                failedCount++;
            }
        }
        return new SubjectImportResult(total, successCount, failedCount, rows);
    }

    /** 解析并校验单个数据行：校验失败返回错误明细（不抛出），数据库写入失败（如编码重复）会使事务中止 */
    private SubjectImportResult.Row importRow(int lineNo, List<String> cells) {
        if (cells.size() < 8) {
            return fail(lineNo, "列数不足：至少需要 parentCode/code/name/nameEn/level/attribute/balanceDirection/currency 八列");
        }
        String parentCode = trimToNull(cells.get(0));
        String segment = trimToNull(cells.get(1));
        String name = trimToNull(cells.get(2));
        String nameEn = trimToNull(cells.get(3));
        String levelText = trimToNull(cells.get(4));
        String attribute = trimToNull(cells.get(5));
        String balanceDirection = trimToNull(cells.get(6));
        String currency = trimToNull(cells.get(7));
        String status = trimToNull(cells.size() > 8 ? cells.get(8) : null);
        String effectiveFromText = trimToNull(cells.size() > 9 ? cells.get(9) : null);
        String effectiveToText = trimToNull(cells.size() > 10 ? cells.get(10) : null);
        String remark = trimToNull(cells.size() > 11 ? cells.get(11) : null);

        Integer level;
        try {
            level = levelText == null ? null : Integer.valueOf(levelText);
        } catch (NumberFormatException e) {
            return fail(lineNo, "level 须为 1/2/3 的整数：" + levelText);
        }
        LocalDate effectiveFrom;
        try {
            effectiveFrom = effectiveFromText == null ? null : LocalDate.parse(effectiveFromText);
        } catch (DateTimeParseException e) {
            return fail(lineNo, "effectiveFrom 须为 yyyy-MM-dd：" + effectiveFromText);
        }
        LocalDate effectiveTo = null;
        if (effectiveToText != null) {
            try {
                effectiveTo = LocalDate.parse(effectiveToText);
            } catch (DateTimeParseException e) {
                return fail(lineNo, "effectiveTo 须为 yyyy-MM-dd：" + effectiveToText);
            }
        }

        // 上级科目：parentCode 为空表示一级；有值则按编码查库（含本批已写入的上级行）
        Long parentId = null;
        if (parentCode != null) {
            var parent = subjectMapper.selectByCode(parentCode);
            if (parent.isEmpty()) {
                return fail(lineNo, "上级科目编码不存在：" + parentCode);
            }
            parentId = parent.get().id();
        }

        try {
            Subject subject = validateAndBuildNew(parentId, segment, name, nameEn, level, attribute,
                    balanceDirection, currency, status, effectiveFrom, effectiveTo, remark, null);
            subjectMapper.insert(subject);
            Subject persisted = requireByCode(subject.code());
            return new SubjectImportResult.Row(lineNo, true, persisted.code(), persisted.id(), null);
        } catch (DuplicateKeyException e) {
            return fail(lineNo, "科目编码已存在：" + segment);
        } catch (BizException e) {
            return fail(lineNo, e.getMessage());
        }
    }

    /**
     * 校验并构造待插入的 {@link Subject}（创建与导入共用）：
     * 有效期、状态、余额方向、级别与上级一致性、编码唯一、名称+币种唯一。
     *
     * @return 待插入科目（{@code id/rowVersion/createdAt/updatedAt} 为 null，完整编码已生成；
     *         {@code requestId} 仅创建命令携带，导入行传 null）
     */
    private Subject validateAndBuildNew(Long parentId, String segment, String name, String nameEn,
                                        Integer level, String attribute, String balanceDirection,
                                        String currency, String status, LocalDate effectiveFrom,
                                        LocalDate effectiveTo, String remark, String requestId) {
        validatePeriod(effectiveFrom, effectiveTo);
        String resolvedStatus = requireStatus(status);
        requireBalanceDirection(balanceDirection);

        String fullCode;
        if (parentId == null) {
            if (level == null || level != 1) {
                throw BizException.badRequest("MD_SUBJECT_INVALID_LEVEL", "一级科目（无上级）level 须为 1");
            }
            fullCode = segment;
        } else {
            Subject parent = requireExists(parentId);
            int expectedLevel = parent.level() + 1;
            if (level == null || level != expectedLevel) {
                throw BizException.badRequest("MD_SUBJECT_INVALID_LEVEL",
                        "级别须为上级级别 + 1：" + expectedLevel);
            }
            fullCode = parent.code() + segment;
        }
        if (segment == null || segment.isBlank()) {
            throw BizException.badRequest("MD_SUBJECT_INVALID_CODE", "code 不能为空");
        }
        if (name == null || name.isBlank()) {
            throw BizException.badRequest("MD_SUBJECT_INVALID_NAME", "name 不能为空");
        }

        if (subjectMapper.selectByCode(fullCode).isPresent()) {
            throw BizException.conflict("MD_SUBJECT_CODE_DUPLICATED", "科目编码已存在：" + fullCode);
        }
        if (subjectMapper.countByNameAndCurrency(name, currency, null) > 0) {
            throw BizException.conflict("MD_SUBJECT_NAME_CURRENCY_DUPLICATED",
                    "该科目已存在，无需增加（名称+币种重复）：" + name + "/" + currency);
        }
        return new Subject(null, parentId, fullCode, name, nameEn, level, attribute, balanceDirection,
                currency, resolvedStatus, effectiveFrom, effectiveTo, remark, requestId, null, null, null);
    }

    private static void requireUnchanged(String field, Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw BizException.badRequest("MD_SUBJECT_IMMUTABLE_FIELD", "科目" + field + "不可修改");
        }
    }

    private static void requireBalanceDirection(String balanceDirection) {
        if (balanceDirection == null || !BALANCE_DIRECTIONS.contains(balanceDirection)) {
            throw BizException.badRequest("MD_SUBJECT_INVALID_BALANCE_DIRECTION",
                    "balanceDirection 须为 DEBIT/CREDIT 之一：" + balanceDirection);
        }
    }

    private static String requireStatus(String status) {
        String resolved = status == null || status.isBlank() ? DEFAULT_STATUS : status;
        if (!STATUSES.contains(resolved)) {
            throw BizException.badRequest("MD_SUBJECT_INVALID_STATUS",
                    "status 须为 DRAFT/FROZEN/DISABLED 之一：" + resolved);
        }
        return resolved;
    }

    /**
     * 通用更新前置检查（账务红线第 5 条 + 概要设计 §5.2）：仅 DRAFT 可编辑，
     * FROZEN/DISABLED 内容不可变，一律 409。
     */
    private static void requireDraftForUpdate(String status, String code, String label) {
        if (!DEFAULT_STATUS.equals(status)) {
            throw BizException.conflict(code,
                    label + "仅 DRAFT 状态可更新（FROZEN 内容不可变），当前状态：" + status);
        }
    }

    private static void validatePeriod(LocalDate effectiveFrom, LocalDate effectiveTo) {
        if (effectiveFrom == null) {
            throw BizException.badRequest("MD_SUBJECT_INVALID_PERIOD", "effectiveFrom 不能为空");
        }
        if (effectiveTo != null && !effectiveFrom.isBefore(effectiveTo)) {
            throw BizException.badRequest("MD_SUBJECT_INVALID_PERIOD",
                    "有效期须满足 effectiveFrom < effectiveTo");
        }
    }

    private Subject requireExists(Long id) {
        return subjectMapper.selectById(id)
                .orElseThrow(() -> BizException.notFound("MD_SUBJECT_NOT_FOUND", "科目不存在：id=" + id));
    }

    private Subject requireByCode(String code) {
        return subjectMapper.selectByCode(code)
                .orElseThrow(() -> BizException.notFound("MD_SUBJECT_NOT_FOUND", "科目不存在：code=" + code));
    }

    /** 极简 CSV 行解析：支持双引号包裹字段与转义双引号（RFC 4180 子集），不处理字段内换行 */
    private static List<String> parseCsvLine(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                cells.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        cells.add(current.toString());
        return cells;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static SubjectImportResult.Row fail(int lineNo, String message) {
        return new SubjectImportResult.Row(lineNo, false, null, null, message);
    }

    private static List<SubjectTreeNode> buildTree(List<Subject> subjects) {
        Map<Long, SubjectTreeNode> nodeById = new LinkedHashMap<>();
        for (Subject subject : subjects) {
            nodeById.put(subject.id(), toTreeNode(subject));
        }
        List<SubjectTreeNode> roots = new ArrayList<>();
        for (Subject subject : subjects) {
            SubjectTreeNode node = nodeById.get(subject.id());
            Long parentId = subject.parentId();
            if (parentId != null && nodeById.containsKey(parentId)) {
                nodeById.get(parentId).children().add(node);
            } else {
                roots.add(node);
            }
        }
        return roots;
    }

    private static SubjectTreeNode toTreeNode(Subject s) {
        return new SubjectTreeNode(s.id(), s.parentId(), s.code(), s.name(), s.nameEn(), s.level(),
                s.attribute(), s.balanceDirection(), s.currency(), s.status(),
                s.effectiveFrom(), s.effectiveTo(), s.remark(), s.rowVersion(), s.createdAt(), s.updatedAt());
    }

    private static SubjectResponse toResponse(Subject s) {
        return new SubjectResponse(s.id(), s.parentId(), s.code(), s.name(), s.nameEn(), s.level(),
                s.attribute(), s.balanceDirection(), s.currency(), s.status(),
                s.effectiveFrom(), s.effectiveTo(), s.remark(), s.rowVersion(), s.createdAt(), s.updatedAt());
    }
}
