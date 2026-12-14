package com.fmp.accounting.ingestion.service;

import com.fmp.accounting.ingestion.api.InterfaceDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceDefUpdateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefCreateRequest;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefResponse;
import com.fmp.accounting.ingestion.api.InterfaceFieldDefUpdateRequest;
import com.fmp.accounting.ingestion.domain.SourceRecordKeyBuilder;
import com.fmp.accounting.ingestion.infra.InterfaceFieldDefMapper;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.support.TestDb;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 接口头行结构集成测试（P3-05，直连本地真实 PG）。
 *
 * <p>运行模式：本机无 docker，直连本地 PG（{@code jdbc:postgresql://localhost:5432/fmp_dev}，
 * 用户为当前 mac 用户、trust 无密码）。通过环境变量 {@code INTERFACE_DEF_IT_LOCAL=true} 启用。
 *
 * <p>Flyway 保持 enabled：启动时对本地库补跑 V15__interface_def.sql，
 * 迁移可执行性与 (interface_id, field_code)、业务唯一键序号唯一约束由真实库兜底。
 */
@SpringBootTest
@Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.ingestion.service.InterfaceDefServiceIT#isLocalPgEnabled",
        disabledReason = "未设置 INTERFACE_DEF_IT_LOCAL=true，跳过本地直连 PG 集成测试")
class InterfaceDefServiceIT {

    static boolean isLocalPgEnabled() {
        return "true".equalsIgnoreCase(System.getenv("INTERFACE_DEF_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        TestDb.apply(r);
        // 保持 Flyway enabled：真实库补跑 V15，迁移可执行性由本测试兜底
    }

    @Autowired
    private InterfaceDefService interfaceDefService;

    @Autowired
    private InterfaceFieldDefMapper interfaceFieldDefMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 同一requestId重放返回首次创建结果() {
        String requestId = "it-" + UUID.randomUUID();
        String code = randomCode();
        var request = new InterfaceDefCreateRequest(code, "幂等接口", null, requestId);

        var first = interfaceDefService.create(request);
        var replayed = interfaceDefService.create(request);

        assertThat(replayed.id()).isEqualTo(first.id());
        assertThat(replayed.code()).isEqualTo(code);
        assertThat(replayed.rowVersion()).isEqualTo(0L);
    }

    @Test
    void 头CRUD全链路() {
        String code = randomCode();
        // 创建（status 缺省 DRAFT）
        var created = interfaceDefService.create(new InterfaceDefCreateRequest(
                code, "付款单接口", "付款业务上游接入接口", requestId()));
        assertThat(created.id()).isNotNull();
        assertThat(created.status()).isEqualTo("DRAFT");
        assertThat(created.rowVersion()).isEqualTo(0L);

        // 查询详情
        var fetched = interfaceDefService.get(created.id());
        assertThat(fetched.code()).isEqualTo(code);
        assertThat(fetched.name()).isEqualTo("付款单接口");
        assertThat(fetched.description()).isEqualTo("付款业务上游接入接口");

        // 更新（乐观锁 rowVersion=0）：状态不可经 update 变更，仍为 DRAFT
        var updated = interfaceDefService.update(created.id(), new InterfaceDefUpdateRequest(
                code, "付款单接口（改）", "更新后的描述", 0L));
        assertThat(updated.name()).isEqualTo("付款单接口（改）");
        assertThat(updated.status()).isEqualTo("DRAFT");
        assertThat(updated.rowVersion()).isEqualTo(1L);

        // 删除
        interfaceDefService.delete(created.id());
        assertThatThrownBy(() -> interfaceDefService.get(created.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_NOT_FOUND");
    }

    @Test
    void 删除头时级联清理字段行() {
        Long interfaceId = createInterface();
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));

        interfaceDefService.delete(interfaceId);

        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_field_def WHERE interface_id = ?", Integer.class, interfaceId);
        assertThat(count).isZero();
    }

    @Test
    void 字段行保存与读取_元数据完整() {
        Long interfaceId = createInterface();

        // 初始为空
        assertThat(interfaceDefService.listFields(interfaceId)).isEmpty();

        // 新增（全量元数据）
        var created = interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null,
                "PAY_DIRECTION", true, 1, 10, requestId()));
        assertThat(created.interfaceId()).isEqualTo(interfaceId);
        assertThat(created.fieldCode()).isEqualTo("bizNo");
        assertThat(created.fieldName()).isEqualTo("业务单号");
        assertThat(created.scope()).isEqualTo("LINE");
        assertThat(created.fieldType()).isEqualTo("CHAR");
        assertThat(created.required()).isTrue();
        assertThat(created.length()).isEqualTo(64);
        assertThat(created.precision()).isNull();
        assertThat(created.valueSetCode()).isEqualTo("PAY_DIRECTION");
        assertThat(created.uniqueKeyFlag()).isTrue();
        assertThat(created.uniqueKeyOrder()).isEqualTo(1);
        assertThat(created.displayOrder()).isEqualTo(10);
        assertThat(created.rowVersion()).isEqualTo(0L);

        // 再加一个头范围字段，读取按显示顺序返回
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "sourceSystem", "来源系统", "HEADER", "CHAR", true, 32, null, null, true, 2, 20, requestId()));
        List<InterfaceFieldDefResponse> fields = interfaceDefService.listFields(interfaceId);
        assertThat(fields).hasSize(2);
        assertThat(fields.get(0).fieldCode()).isEqualTo("bizNo");
        assertThat(fields.get(1).scope()).isEqualTo("HEADER");

        // 更新（乐观锁 rowVersion=0）：改为不参与唯一键，序号归空
        var updated = interfaceDefService.updateField(interfaceId, created.id(),
                new InterfaceFieldDefUpdateRequest(
                        "bizNo", "业务单号", "LINE", "CHAR", true, 64, null,
                        null, false, null, 10, 0L));
        assertThat(updated.uniqueKeyFlag()).isFalse();
        assertThat(updated.uniqueKeyOrder()).isNull();
        assertThat(updated.valueSetCode()).isNull();
        assertThat(updated.rowVersion()).isEqualTo(1L);

        // 删除
        interfaceDefService.deleteField(interfaceId, created.id());
        assertThat(interfaceDefService.listFields(interfaceId)).hasSize(1);
    }

    @Test
    void 组合唯一键按序号升序拼接sourceRecordKey() {
        Long interfaceId = createInterface();
        // 声明顺序故意打乱：transDate(2)、amount(不参与) 在 bizNo(1) 之前
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "transDate", "交易日期", "LINE", "DATE", true, null, null, null, true, 2, 20, requestId()));
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", true, null, 2, null, false, null, 30, requestId()));
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));

        // 直接读 domain 对象（同时覆盖 Mapper 构造器映射）
        var fields = interfaceFieldDefMapper.selectByInterfaceId(interfaceId);
        String key = SourceRecordKeyBuilder.build(fields,
                Map.of("bizNo", "PAY20261101001", "transDate", "2026-11-01", "amount", "1000.00"));

        // 按 uniqueKeyOrder 升序：bizNo|transDate（amount 不参与）
        assertThat(key).isEqualTo("PAY20261101001|2026-11-01");
    }

    @Test
    void 同接口重复字段编码返回409且数据库唯一索引兜底() {
        Long interfaceId = createInterface();
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "DUP", "首次", "LINE", "CHAR", false, 64, null, null, false, null, null, requestId()));

        assertThatThrownBy(() -> interfaceDefService.addField(interfaceId,
                new InterfaceFieldDefCreateRequest("DUP", "重复", "LINE", "CHAR", false, 64, null, null, false, null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FIELD_CODE_DUPLICATED");

        // 数据库唯一索引已生效：直接以 SQL 读回列值，并确认唯一索引存在
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM interface_field_def WHERE interface_id = ? AND field_code = 'DUP'",
                Integer.class, interfaceId);
        assertThat(count).isEqualTo(1);
        Integer indexCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'interface_field_def' "
                        + "AND indexname = 'uk_interface_field_def_code'",
                Integer.class);
        assertThat(indexCount).isEqualTo(1);
    }

    @Test
    void 业务唯一键序号重复返回409且部分唯一索引兜底() {
        Long interfaceId = createInterface();
        interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));

        assertThatThrownBy(() -> interfaceDefService.addField(interfaceId,
                new InterfaceFieldDefCreateRequest("lineNo", "行号", "LINE", "NUMBER", false, 8, null, null, true, 1, 20, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FIELD_UNIQUE_KEY_ORDER_DUPLICATED");

        // 部分唯一索引已生效：仅参与业务唯一键的行受约束
        Integer indexCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes WHERE tablename = 'interface_field_def' "
                        + "AND indexname = 'uk_interface_field_def_uk_order'",
                Integer.class);
        assertThat(indexCount).isEqualTo(1);
    }

    @Test
    void 头乐观锁过期rowVersion返回409() {
        Long interfaceId = createInterface();
        interfaceDefService.update(interfaceId, new InterfaceDefUpdateRequest(
                currentCode(interfaceId), "第一次更新", null, 0L));

        assertThatThrownBy(() -> interfaceDefService.update(interfaceId, new InterfaceDefUpdateRequest(
                currentCode(interfaceId), "过期更新", null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_VERSION_CONFLICT");
    }

    @Test
    void 字段行乐观锁过期rowVersion返回409() {
        Long interfaceId = createInterface();
        var field = interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "CAS", "版本", "LINE", "CHAR", false, 64, null, null, false, null, null, requestId()));
        interfaceDefService.updateField(interfaceId, field.id(), new InterfaceFieldDefUpdateRequest(
                "CAS", "第一次更新", "LINE", "CHAR", false, 64, null, null, false, null, null, 0L));

        assertThatThrownBy(() -> interfaceDefService.updateField(interfaceId, field.id(),
                new InterfaceFieldDefUpdateRequest("CAS", "过期更新", "LINE", "CHAR", false, 64, null, null, false, null, null, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FIELD_VERSION_CONFLICT");
    }

    @Test
    void 非法字段类型返回422完整明细() {
        Long interfaceId = createInterface();

        // service 直连路径：fieldType 不在五值枚举内（Controller 层 @Pattern 已拦请求体）
        var ex = catchInvalidField(interfaceId, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "TEXT", false, null, null, null, false, null, null, requestId()));

        assertThat(ex.getCode()).isEqualTo("ING_INTERFACE_FIELD_INVALID");
        @SuppressWarnings("unchecked")
        List<Map<String, String>> errors = (List<Map<String, String>>) ex.getDetails().get("errors");
        assertThat(errors).anySatisfy(error -> {
            assertThat(error.get("rule")).isEqualTo("FIELD_TYPE_INVALID");
            assertThat(error.get("fieldCode")).isEqualTo("amount");
        });
    }

    @Test
    void 字段元数据校验_CHAR缺长度与DECIMAL缺精度返回422() {
        Long interfaceId = createInterface();

        assertThatThrownBy(() -> interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "memo", "备注", "LINE", "CHAR", false, null, null, null, false, null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FIELD_INVALID");

        assertThatThrownBy(() -> interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", false, null, null, null, false, null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FIELD_INVALID");
    }

    @Test
    void 字段元数据校验_枚举值集仅CHAR可配置() {
        Long interfaceId = createInterface();

        var ex = catchInvalidField(interfaceId, new InterfaceFieldDefCreateRequest(
                "amount", "金额", "LINE", "DECIMAL", false, null, 2,
                "PAY_DIRECTION", false, null, null, requestId()));

        assertThat(ex.getCode()).isEqualTo("ING_INTERFACE_FIELD_INVALID");
        @SuppressWarnings("unchecked")
        List<Map<String, String>> errors = (List<Map<String, String>>) ex.getDetails().get("errors");
        assertThat(errors).anySatisfy(error ->
                assertThat(error.get("rule")).isEqualTo("VALUE_SET_CODE_TYPE_INVALID"));
    }

    @Test
    void 字段元数据校验_参与唯一键缺序号返回422() {
        Long interfaceId = createInterface();

        var ex = catchInvalidField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, null, 10, requestId()));

        assertThat(ex.getCode()).isEqualTo("ING_INTERFACE_FIELD_INVALID");
        @SuppressWarnings("unchecked")
        List<Map<String, String>> errors = (List<Map<String, String>>) ex.getDetails().get("errors");
        assertThat(errors).anySatisfy(error ->
                assertThat(error.get("rule")).isEqualTo("UNIQUE_KEY_ORDER_REQUIRED"));
    }

    @Test
    void 已发布接口拒绝编辑_头与字段行一律409() {
        Long interfaceId = createInterface();
        var field = interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "bizNo", "业务单号", "LINE", "CHAR", true, 64, null, null, true, 1, 10, requestId()));
        // 一期无发布端点（发布流转归后续票），此处直置 FROZEN 模拟已发布态
        jdbcTemplate.update(
                "UPDATE interface_def SET status = 'FROZEN', row_version = row_version + 1 WHERE id = ?",
                interfaceId);

        assertThatThrownBy(() -> interfaceDefService.update(interfaceId, new InterfaceDefUpdateRequest(
                currentCode(interfaceId), "已发布改名", null, 1L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FROZEN");
        assertThatThrownBy(() -> interfaceDefService.addField(interfaceId, new InterfaceFieldDefCreateRequest(
                "memo", "备注", "LINE", "CHAR", false, 64, null, null, false, null, null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FROZEN");
        assertThatThrownBy(() -> interfaceDefService.updateField(interfaceId, field.id(),
                new InterfaceFieldDefUpdateRequest(
                        "bizNo", "已发布改字段", "LINE", "CHAR", true, 64, null, null, true, 1, 10, 0L)))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FROZEN");
        assertThatThrownBy(() -> interfaceDefService.deleteField(interfaceId, field.id()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_FROZEN");
    }

    @Test
    void 接口编码重复返回409() {
        String code = randomCode();
        interfaceDefService.create(new InterfaceDefCreateRequest(code, "首次", null, requestId()));

        assertThatThrownBy(() -> interfaceDefService.create(new InterfaceDefCreateRequest(
                code, "重复编码", null, requestId())))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_CODE_DUPLICATED");
    }

    // ===== 列表排序契约（ADR-0010，真实 PG 排序结果断言）=====

    @Test
    void 列表排序白名单升降序与默认序() {
        String prefix = "ITS_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        String codeA = prefix + "_A";
        String codeB = prefix + "_B";
        String codeC = prefix + "_C";
        // 编码序与名称序刻意错开：编码升序 A,B,C；名称（CC,BB,AA）对应 A,B,C
        interfaceDefService.create(new InterfaceDefCreateRequest(codeA, "CC", null, requestId()));
        interfaceDefService.create(new InterfaceDefCreateRequest(codeB, "BB", null, requestId()));
        interfaceDefService.create(new InterfaceDefCreateRequest(codeC, "AA", null, requestId()));

        var pageRequest = new com.fmp.accounting.shared.api.PageRequest();
        pageRequest.setPage(1);
        pageRequest.setPageSize(50);

        // 全空 = 默认编码序（与未引入排序参数前一致）
        assertThat(interfaceDefService.page(prefix, null, null, null, pageRequest).list())
                .extracting(InterfaceDefResponse::code).containsExactly(codeA, codeB, codeC);

        // 编码升降序
        assertThat(interfaceDefService.page(prefix, null, "code", "asc", pageRequest).list())
                .extracting(InterfaceDefResponse::code).containsExactly(codeA, codeB, codeC);
        assertThat(interfaceDefService.page(prefix, null, "code", "desc", pageRequest).list())
                .extracting(InterfaceDefResponse::code).containsExactly(codeC, codeB, codeA);

        // 名称升降序（与编码序错开，证明排序确实生效）
        assertThat(interfaceDefService.page(prefix, null, "name", "asc", pageRequest).list())
                .extracting(InterfaceDefResponse::code).containsExactly(codeC, codeB, codeA);
        assertThat(interfaceDefService.page(prefix, null, "name", "desc", pageRequest).list())
                .extracting(InterfaceDefResponse::code).containsExactly(codeA, codeB, codeC);

        // 行版本：全部 0 并列，只断言有序返回
        assertThat(interfaceDefService.page(prefix, null, "rowVersion", "asc", pageRequest).list()).hasSize(3);

        // 更新时间升/降序（并列时间次序不保证，断言整体有序）
        assertThat(interfaceDefService.page(prefix, null, "updatedAt", "asc", pageRequest).list())
                .extracting(InterfaceDefResponse::updatedAt).isSorted();
        assertThat(interfaceDefService.page(prefix, null, "updatedAt", "desc", pageRequest).list())
                .extracting(InterfaceDefResponse::updatedAt)
                .isSortedAccordingTo(java.util.Comparator.reverseOrder());

        // 白名单外值（service 直调绕过 Controller 校验）失败安全：落入默认编码序
        assertThat(interfaceDefService.page(prefix, null, "bogus", "desc", pageRequest).list())
                .extracting(InterfaceDefResponse::code).containsExactly(codeA, codeB, codeC);
    }

    @Test
    void 接口不存在时字段行操作返回404() {
        assertThatThrownBy(() -> interfaceDefService.listFields(-1L))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("ING_INTERFACE_NOT_FOUND");
    }

    /** 捕获字段行校验异常并转回 BizException 类型（避免链式 extracting 泛型推断问题） */
    private BizException catchInvalidField(Long interfaceId, InterfaceFieldDefCreateRequest request) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(
                () -> interfaceDefService.addField(interfaceId, request), BizException.class);
    }

    private Long createInterface() {
        InterfaceDefResponse created = interfaceDefService.create(new InterfaceDefCreateRequest(
                randomCode(), "字段行测试接口", null, requestId()));
        return created.id();
    }

    private String currentCode(Long interfaceId) {
        return interfaceDefService.get(interfaceId).code();
    }

    private static String randomCode() {
        return "IT_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
    }

    private static String requestId() {
        return "it-" + UUID.randomUUID();
    }
}
