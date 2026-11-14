package com.fmp.accounting.audit.infra;

import io.minio.MinioClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MinIO 客户端配置（P1-08-b）：S3 API，凭证附件私有桶。
 *
 * <p>凭据经环境变量外置（§12.2 密钥不写入代码库），默认 minioadmin/minioadmin 仅本地开发。
 */
@Configuration
public class MinioConfig {

    @Bean
    public MinioClient minioClient(
            @Value("${fmp.minio.endpoint:http://127.0.0.1:9000}") String endpoint,
            @Value("${fmp.minio.access-key:minioadmin}") String accessKey,
            @Value("${fmp.minio.secret-key:minioadmin}") String secretKey) {
        return MinioClient.builder()
                .endpoint(endpoint)
                .credentials(accessKey, secretKey)
                .build();
    }
}
