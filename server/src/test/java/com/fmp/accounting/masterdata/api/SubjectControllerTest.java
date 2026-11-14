package com.fmp.accounting.masterdata.api;

import com.fmp.accounting.masterdata.service.SubjectService;
import com.fmp.accounting.shared.api.PageResponse;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 科目端点契约测试（P2-02）：分页平铺列表包裹、树形结构 children 嵌套。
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
}
