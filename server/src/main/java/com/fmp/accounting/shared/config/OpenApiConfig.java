package com.fmp.accounting.shared.config;

import com.fmp.accounting.shared.api.ErrorResponse;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 契约配置（P1-04-a）：
 *
 * <ul>
 *   <li>仅暴露业务 API 分组（{@code /api/**}），actuator 等运维端点不进契约；</li>
 *   <li>为所有 {@code /api/**} 操作统一登记 400/404/409/500 错误响应，schema 为统一错误体
 *       {@link ErrorResponse}，保证契约即文档（概要设计 §10.1）。</li>
 * </ul>
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public GroupedOpenApi accountingApi() {
        return GroupedOpenApi.builder()
                .group("accounting")
                .pathsToMatch("/api/**")
                .addOpenApiCustomizer(errorResponsesCustomizer())
                .build();
    }

    @Bean
    public OpenApiCustomizer errorResponsesCustomizer() {
        // 统一错误体 schema 注册进 components，供各错误响应引用
        Schema<?> errorSchema = ModelConverters.getInstance()
                .read(ErrorResponse.class)
                .get("ErrorResponse");
        return openApi -> {
            if (openApi.getComponents() != null && errorSchema != null) {
                openApi.getComponents().addSchemas("ErrorResponse", errorSchema);
            }
            openApi.getPaths().values().forEach(pathItem ->
                    pathItem.readOperations().forEach(operation -> {
                        operation.getResponses().addApiResponse("400", errorResponse("请求参数校验失败"));
                        operation.getResponses().addApiResponse("404", errorResponse("资源不存在"));
                        operation.getResponses().addApiResponse("409", errorResponse("版本或状态冲突"));
                        operation.getResponses().addApiResponse("500", errorResponse("服务内部错误"));
                    }));
        };
    }

    private ApiResponse errorResponse(String description) {
        return new ApiResponse()
                .description(description + "（统一错误体 code/message/details/traceId）")
                .content(new Content().addMediaType("application/json",
                        new MediaType().schema(new Schema<ErrorResponse>().$ref("#/components/schemas/ErrorResponse"))));
    }

    @Bean
    public OpenAPI fmpOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("FMP4 会计中台 API")
                .version("v1")
                .description("""
                        通用约定（概要设计 §10.1）：分页 page/pageSize（响应包裹 total/page/pageSize/list）；
                        更新携带 version，冲突返回 409；命令携带 requestId 幂等；金额十进制字符串；
                        会计日期 yyyy-MM-dd；时间戳 ISO 8601；错误体统一 code/message/details/traceId。
                        """));
    }
}
