package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.SubjectService;
import com.fmp.accounting.shared.api.BizException;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 科目端点契约测试（P2-02 查询 + P2-06 新增/编辑/导入）：分页平铺列表包裹、树形 children 嵌套、
 * 新增 201、编辑乐观锁与不可改项错误映射、导入模板与批量导入结果结构。
 */
@WebMvcTest(controllers = SubjectController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class SubjectControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SubjectService subjectService;

    @Test
    void 分页列表返回平铺科目与级别字段() throws Exception {
        var item = new SubjectResponse(1L, null, "1001", "库存现金", null, 1,
                "ASSET", "DEBIT", "CNY", "DRAFT",
                LocalDate.of(2026, 1, 1), null, null, 0L,
                OffsetDateTime.now(), OffsetDateTime.now());
        when(subjectService.page(isNull(), isNull(), any()))
                .thenReturn(new PageResponse<>(1, 1, 20, List.of(item)));

        mockMvc.perform(get("/api/v1/subjects"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list[0].code").value("1001"))
                .andExpect(jsonPath("$.list[0].level").value(1))
                .andExpect(jsonPath("$.list[0].balanceDirection").value("DEBIT"));
    }

    @Test
    void 树查询返回children嵌套父子结构() throws Exception {
        var leaf = new SubjectTreeNode(3L, 2L, "10010101", "库存现金-人民币", null, 3,
                "ASSET", "DEBIT", "CNY", "DRAFT",
                LocalDate.of(2026, 1, 1), null, null, 0L,
                OffsetDateTime.now(), OffsetDateTime.now());
        var root = new SubjectTreeNode(1L, null, "1001", "库存现金", null, 1,
                "ASSET", "DEBIT", "CNY", "DRAFT",
                LocalDate.of(2026, 1, 1), null, null, 0L,
                OffsetDateTime.now(), OffsetDateTime.now(), List.of(leaf));
        when(subjectService.tree()).thenReturn(List.of(root));

        mockMvc.perform(get("/api/v1/subjects/tree"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1))
                .andExpect(jsonPath("$[0].level").value(1))
                .andExpect(jsonPath("$[0].children[0].id").value(3))
                .andExpect(jsonPath("$[0].children[0].level").value(3));
    }

    @Test
    void 新增科目返回201与生成编码() throws Exception {
        var created = new SubjectResponse(1L, null, "1001", "库存现金", null, 1,
                "ASSET", "DEBIT", "CNY", "DRAFT",
                LocalDate.of(2026, 1, 1), null, null, 0L,
                OffsetDateTime.now(), OffsetDateTime.now());
        when(subjectService.create(any())).thenReturn(created);

        mockMvc.perform(post("/api/v1/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"1001\",\"name\":\"库存现金\",\"level\":1,"
                                + "\"attribute\":\"ASSET\",\"balanceDirection\":\"DEBIT\",\"currency\":\"CNY\","
                                + "\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("1001"))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void 新增科目缺name返回统一错误体() throws Exception {
        mockMvc.perform(post("/api/v1/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"1001\",\"level\":1,\"attribute\":\"ASSET\","
                                + "\"balanceDirection\":\"DEBIT\",\"currency\":\"CNY\",\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.name").isString());
    }

    @Test
    void 新增科目名称币种重复返回409统一错误体() throws Exception {
        when(subjectService.create(any()))
                .thenThrow(BizException.conflict("MD_SUBJECT_NAME_CURRENCY_DUPLICATED",
                        "该科目已存在，无需增加（名称+币种重复）：库存现金/CNY"));

        mockMvc.perform(post("/api/v1/subjects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"1002\",\"name\":\"库存现金\",\"level\":1,"
                                + "\"attribute\":\"ASSET\",\"balanceDirection\":\"DEBIT\",\"currency\":\"CNY\","
                                + "\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MD_SUBJECT_NAME_CURRENCY_DUPLICATED"));
    }

    @Test
    void 更新科目返回200() throws Exception {
        var updated = new SubjectResponse(1L, null, "1001", "库存现金（改）", null, 1,
                "ASSET", "DEBIT", "CNY", "DRAFT",
                LocalDate.of(2026, 1, 1), null, "改说明", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
        when(subjectService.update(eq(1L), any())).thenReturn(updated);

        mockMvc.perform(put("/api/v1/subjects/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"1001\",\"name\":\"库存现金（改）\",\"level\":1,"
                                + "\"attribute\":\"ASSET\",\"balanceDirection\":\"DEBIT\",\"currency\":\"CNY\","
                                + "\"status\":\"DRAFT\",\"effectiveFrom\":\"2026-01-01\",\"remark\":\"改说明\",\"rowVersion\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("库存现金（改）"))
                .andExpect(jsonPath("$.rowVersion").value(1));
    }

    @Test
    void 更新科目缺rowVersion返回统一错误体() throws Exception {
        mockMvc.perform(put("/api/v1/subjects/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"1001\",\"name\":\"库存现金\",\"level\":1,"
                                + "\"attribute\":\"ASSET\",\"balanceDirection\":\"DEBIT\",\"currency\":\"CNY\","
                                + "\"status\":\"DRAFT\",\"effectiveFrom\":\"2026-01-01\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON_INVALID_ARGUMENT"))
                .andExpect(jsonPath("$.details.fields.rowVersion").isString());
    }

    @Test
    void 更新科目不可改项被拒绝返回400统一错误体() throws Exception {
        when(subjectService.update(eq(1L), any()))
                .thenThrow(BizException.badRequest("MD_SUBJECT_IMMUTABLE_FIELD", "科目编码不可修改"));

        mockMvc.perform(put("/api/v1/subjects/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"9999\",\"name\":\"库存现金\",\"level\":1,"
                                + "\"attribute\":\"ASSET\",\"balanceDirection\":\"DEBIT\",\"currency\":\"CNY\","
                                + "\"status\":\"DRAFT\",\"effectiveFrom\":\"2026-01-01\",\"rowVersion\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MD_SUBJECT_IMMUTABLE_FIELD"));
    }

    @Test
    void 下载导入模板返回CSV与列说明() throws Exception {
        when(subjectService.importTemplate())
                .thenReturn("# 说明行\nparentCode,code,name,nameEn,level,attribute,balanceDirection,"
                        + "currency,status,effectiveFrom,effectiveTo,remark\n");

        mockMvc.perform(get("/api/v1/subjects/import-template"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.parseMediaType("text/csv")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("parentCode,code,name")));
    }

    @Test
    void 批量导入返回行级明细结构() throws Exception {
        var result = new SubjectImportResult(2, 1, 1, List.of(
                new SubjectImportResult.Row(2, true, "1001", 1L, null),
                new SubjectImportResult.Row(3, false, null, null, "名称+币种重复：库存现金/CNY")));
        when(subjectService.importSubjects(any())).thenReturn(result);

        MockMultipartFile file = new MockMultipartFile(
                "file", "subjects.csv", "text/csv", "parentCode,code\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/subjects/import").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.successCount").value(1))
                .andExpect(jsonPath("$.failedCount").value(1))
                .andExpect(jsonPath("$.rows[0].line").value(2))
                .andExpect(jsonPath("$.rows[0].success").value(true))
                .andExpect(jsonPath("$.rows[0].code").value("1001"))
                .andExpect(jsonPath("$.rows[1].success").value(false))
                .andExpect(jsonPath("$.rows[1].message").value("名称+币种重复：库存现金/CNY"));
        verify(subjectService).importSubjects(any());
    }
}
