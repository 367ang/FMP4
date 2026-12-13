package com.fmp.accounting.posting.api;

import com.fmp.accounting.posting.service.VoucherQueryService;
import com.fmp.accounting.shared.api.PageResponse;
import com.fmp.accounting.shared.support.XlsxExportSupport;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 凭证列表端点契约测试（B3a 排序契约，ADR-0010）：分页包裹、排序白名单透传与非法 400 统一错误体。
 */
// 排除 MyBatis 自动配置（切片测试无 SqlSessionFactory）；关闭安全过滤器（认证授权由专门测试覆盖）
@WebMvcTest(controllers = VoucherQueryController.class, excludeAutoConfiguration = MybatisAutoConfiguration.class)
@AutoConfigureMockMvc(addFilters = false)
class VoucherQueryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private VoucherQueryService voucherQueryService;

    @MockitoBean
    private XlsxExportSupport exportSupport;

    @Test
    void 分页响应包裹totalPagePageSizeList() throws Exception {
        when(voucherQueryService.page(isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), eq(1), eq(20)))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/vouchers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.pageSize").value(20))
                .andExpect(jsonPath("$.list").isEmpty());
    }

    // ===== 列表排序契约（ADR-0010）=====

    @Test
    void 排序参数命中白名单透传service_仅sortField默认升序() throws Exception {
        when(voucherQueryService.page(any(), any(), any(), any(), any(), any(), any(), any(), any(),
                anyInt(), anyInt()))
                .thenReturn(new PageResponse<>(0, 1, 20, List.of()));

        mockMvc.perform(get("/api/v1/vouchers")
                        .param("sortField", "voucherNo").param("sortOrder", "desc"))
                .andExpect(status().isOk());
        verify(voucherQueryService).page(isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("voucherNo"), eq("desc"), eq(1), eq(20));

        mockMvc.perform(get("/api/v1/vouchers").param("sortField", "accountingDate"))
                .andExpect(status().isOk());
        verify(voucherQueryService).page(isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("accountingDate"), eq("asc"), eq(1), eq(20));
    }

    @Test
    void 非法sortField返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/vouchers").param("sortField", "bogus"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 仅sortOrder缺失sortField返回400() throws Exception {
        mockMvc.perform(get("/api/v1/vouchers").param("sortOrder", "asc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_SORT_FIELD_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 非法sortOrder返回400统一错误体() throws Exception {
        mockMvc.perform(get("/api/v1/vouchers")
                        .param("sortField", "voucherNo").param("sortOrder", "sideways"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("POST_SORT_ORDER_INVALID"))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void 排序白名单与OpenAPI枚举一致() {
        // 契约兜底：@Schema(allowableValues) 枚举与运行时白名单（Controller 常量）一致
        var allowableValues = new ArrayList<List<String>>();
        for (var p : VoucherQueryController.class.getDeclaredMethods()) {
            for (var param : p.getParameters()) {
                var anno = param.getAnnotation(io.swagger.v3.oas.annotations.Parameter.class);
                if (anno != null && anno.schema() != null
                        && anno.schema().allowableValues() != null && anno.schema().allowableValues().length > 0) {
                    allowableValues.add(List.of(anno.schema().allowableValues()));
                }
            }
        }
        assertThat(allowableValues).contains(
                VoucherQueryController.VOUCHER_SORT_FIELDS,
                List.of("asc", "desc"));
    }
}
