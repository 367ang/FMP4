package com.fmp.accounting.audit.api;

import com.fmp.accounting.audit.domain.Attachment;
import com.fmp.accounting.audit.domain.AttachmentValidator;
import com.fmp.accounting.audit.service.AttachmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

/**
 * 临时附件端点（P4-11 确认流第一步）：先上传临时对象（PENDING），凭证保存事务内确认绑定
 * （第二步，随账务同一提交）；未确认的超时临时对象由定时清理兜底（不拖账务行锁）。
 */
@Tag(name = "attachments", description = "附件")
@RestController
@RequestMapping("/api/v1/attachments")
public class AttachmentTempEndpoint {

    private final AttachmentService attachmentService;

    public AttachmentTempEndpoint(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    @Operation(summary = "上传临时附件",
            description = "确认流第一步：对象写入私有桶、元数据置 PENDING；凭证保存命令携带 attachmentIds，"
                    + "保存事务内确认绑定（随账务同一提交）；超时未确认（默认 24h）由定时清理兜底。")
    @PostMapping(value = "/temp", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadTemp(@RequestParam("file") MultipartFile file,
                                        @RequestParam(value = "uploadedBy", required = false) String uploadedBy) {
        try {
            Attachment a = attachmentService.uploadTemp(
                    file.getOriginalFilename(), file.getContentType(),
                    file.getInputStream(), file.getSize(), uploadedBy);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "attachmentId", a.getId(),
                    "fileName", a.getFileName(),
                    "status", "PENDING"));
        } catch (AttachmentValidator.AttachmentValidationException e) {
            return ResponseEntity.unprocessableEntity()
                    .body(Map.of("code", "ATTACHMENT_INVALID", "message", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("code", "ATTACHMENT_UPLOAD_FAILED", "message", e.getMessage()));
        }
    }
}
