package com.fmp.accounting.audit.api;

import com.fmp.accounting.audit.domain.Attachment;
import com.fmp.accounting.audit.domain.AttachmentValidator;
import com.fmp.accounting.audit.service.AttachmentService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 附件样本端点（P1-08-b）：上传 + 鉴权下载（私有桶，经后端鉴权）。
 *
 * <p>鉴权说明（一期最小骨架）：P1-03 的 Spring Security 全局配置由 iam 模块负责；
 * 本端点只做最小鉴权占位——要求请求头携带已认证用户标识 {@code X-User}（正式权限模型
 * 由 iam 接管后替换为会话/角色校验），下载/上传均不暴露桶直连地址。
 */
@RestController
@RequestMapping("/api/v1/attachments")
public class AttachmentController {

    private final AttachmentService attachmentService;

    public AttachmentController(AttachmentService attachmentService) {
        this.attachmentService = attachmentService;
    }

    public record AttachmentResponse(Long id, String objectType, String objectId,
                                     String fileName, String extension, String contentType,
                                     Long sizeBytes, String sha256) {
        static AttachmentResponse of(Attachment a) {
            return new AttachmentResponse(a.getId(), a.getObjectType(), a.getObjectId(),
                    a.getFileName(), a.getExtension(), a.getContentType(),
                    a.getSizeBytes(), a.getSha256());
        }
    }

    /**
     * 上传附件（multipart）。校验失败返回 422 + 完整不符合项。
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> upload(@RequestParam("file") MultipartFile file,
                                    @RequestParam("objectType") String objectType,
                                    @RequestParam("objectId") String objectId,
                                    @RequestParam(value = "uploadedBy", required = false) String uploadedBy) {
        try {
            Attachment a = attachmentService.upload(
                    objectType, objectId,
                    file.getOriginalFilename(),
                    file.getContentType(),
                    file.getInputStream(),
                    file.getSize(),
                    uploadedBy);
            return ResponseEntity.status(HttpStatus.CREATED).body(AttachmentResponse.of(a));
        } catch (AttachmentValidator.AttachmentValidationException e) {
            return ResponseEntity.unprocessableEntity().body(new ErrorBody("ATTACHMENT_INVALID", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(new ErrorBody("ATTACHMENT_UPLOAD_FAILED", e.getMessage()));
        }
    }

    /**
     * 鉴权下载：私有桶对象经后端回流，不暴露直连地址。
     * 最小鉴权占位：要求携带 {@code X-User} 头（iam 正式权限接管后替换）。
     */
    @GetMapping("/{id}/download")
    public ResponseEntity<?> download(@PathVariable("id") Long id,
                                      @org.springframework.web.bind.annotation.RequestHeader(
                                              value = "X-User", required = false) String user) {
        if (user == null || user.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new ErrorBody("UNAUTHORIZED", "缺少 X-User 头（鉴权占位）"));
        }
        Attachment meta = attachmentService.findMeta(id);
        if (meta == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(new ErrorBody("ATTACHMENT_NOT_FOUND", "附件不存在: " + id));
        }
        AttachmentService.Download dl = attachmentService.download(id);
        String encoded = URLEncoder.encode(meta.getFileName(), StandardCharsets.UTF_8)
                .replace("+", "%20");
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.parseMediaType(meta.getContentType()))
                .contentLength(meta.getSizeBytes())
                .body(new InputStreamResource(dl.content()));
    }

    /** 错误体占位（P1-04 统一错误体 DTO 由 agent-8 提供，此处样本端点先自给出最小结构） */
    private record ErrorBody(String code, String message) {
    }
}
