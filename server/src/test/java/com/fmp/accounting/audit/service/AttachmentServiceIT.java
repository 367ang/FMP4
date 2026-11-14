package com.fmp.accounting.audit.service;

import com.fmp.accounting.audit.domain.Attachment;
import com.fmp.accounting.shared.support.TestTags;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * MinIO 附件集成测试（P1-08-b DoD：私有桶上传下载通过）。
 *
 * <p>直连本地 MinIO（127.0.0.1:9000）与本地 PG，经 {@code ATTACHMENT_IT_LOCAL=true} 启用。
 * 应用启动时 {@link AttachmentService#ensureBucket()} 自动确保私有桶存在。
 */
@SpringBootTest
@org.junit.jupiter.api.Tag(TestTags.LOCAL)
@EnabledIf(value = "com.fmp.accounting.audit.service.AttachmentServiceIT#isLocalEnabled",
        disabledReason = "未设置 ATTACHMENT_IT_LOCAL=true，跳过本地 MinIO 集成测试")
class AttachmentServiceIT {

    static boolean isLocalEnabled() {
        return "true".equalsIgnoreCase(System.getenv("ATTACHMENT_IT_LOCAL"));
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:5432/fmp_dev");
        r.add("spring.datasource.username", () -> System.getenv().getOrDefault("USER", "postgres"));
        r.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
    }

    @Autowired
    private AttachmentService attachmentService;

    @Test
    void 上传后按ID下载内容一致() throws Exception {
        String objectId = "voucher-" + UUID.randomUUID();
        byte[] content = "%PDF-1.4 it-sample".getBytes(StandardCharsets.UTF_8);

        Attachment meta = attachmentService.upload(
                "voucher", objectId, "凭证样本.pdf", "application/pdf",
                new ByteArrayInputStream(content), content.length, "it-tester");

        assertThat(meta.getId()).isNotNull();
        assertThat(meta.getBucket()).isEqualTo("fmp-attachment");
        assertThat(meta.getObjectKey()).endsWith(".pdf");
        assertThat(meta.getSha256()).hasSize(64);

        // 鉴权下载（服务层；API 层鉴权由 X-User 头占位验证）
        AttachmentService.Download dl = attachmentService.download(meta.getId());
        try (InputStream in = dl.content()) {
            byte[] downloaded = in.readAllBytes();
            assertThat(downloaded).isEqualTo(content);
        }
        assertThat(dl.meta().getFileName()).isEqualTo("凭证样本.pdf");
        assertThat(dl.meta().getContentType()).isEqualTo("application/pdf");
    }
}
