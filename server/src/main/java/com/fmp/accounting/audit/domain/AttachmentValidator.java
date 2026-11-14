package com.fmp.accounting.audit.domain;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 附件校验器（P1-08-b，概要设计 §11.3）：限制扩展名、MIME 与大小。
 *
 * <p>白名单制：仅放行常见凭证附件类型（pdf/png/jpg/xlsx/csv/zip）；大小上限默认 10MB。
 * 校验失败抛出 {@link AttachmentValidationException}，由 API 层映射为 400/422。
 */
public final class AttachmentValidator {

    /** 大小上限：10MB（§11.3 附件限制大小） */
    public static final long MAX_SIZE_BYTES = 10L * 1024 * 1024;

    /** 扩展名 → 允许的 MIME 集合（扩展名与 MIME 须一致，防伪装） */
    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "pdf", Set.of("application/pdf"),
            "png", Set.of("image/png"),
            "jpg", Set.of("image/jpeg"),
            "jpeg", Set.of("image/jpeg"),
            "xlsx", Set.of("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            "csv", Set.of("text/csv", "application/csv", "application/vnd.ms-excel"),
            "zip", Set.of("application/zip", "application/x-zip-compressed")
    );

    private AttachmentValidator() {
    }

    /**
     * 校验附件元数据；全部通过则静默返回，任一失败抛异常并给出完整不符合项。
     *
     * @param fileName    原始文件名（取扩展名）
     * @param contentType 声明的 MIME
     * @param sizeBytes   大小（字节）
     * @throws AttachmentValidationException 校验失败，message 含全部不符合项
     */
    public static void validate(String fileName, String contentType, long sizeBytes) {
        StringBuilder errors = new StringBuilder();
        if (fileName == null || fileName.isBlank()) {
            errors.append("文件名必输;");
        }
        String ext = extensionOf(fileName);
        if (ext == null || !ALLOWED.containsKey(ext)) {
            errors.append("扩展名不允许: ").append(ext == null ? "(无)" : ext)
                    .append(", 允许: ").append(ALLOWED.keySet()).append(";");
        }
        if (contentType == null || contentType.isBlank()) {
            errors.append("MIME 必输;");
        } else if (ext != null && ALLOWED.containsKey(ext)
                && !ALLOWED.get(ext).contains(contentType.toLowerCase(Locale.ROOT))) {
            errors.append("MIME 与扩展名不匹配: ").append(contentType)
                    .append(", 允许: ").append(ALLOWED.get(ext)).append(";");
        }
        if (sizeBytes <= 0) {
            errors.append("文件大小须大于 0;");
        } else if (sizeBytes > MAX_SIZE_BYTES) {
            errors.append("文件超过大小上限 ").append(MAX_SIZE_BYTES).append(" 字节;");
        }
        if (errors.length() > 0) {
            throw new AttachmentValidationException(errors.toString());
        }
    }

    /** 提取小写扩展名（不含点）；无扩展名返回 {@code null} */
    public static String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int idx = fileName.lastIndexOf('.');
        if (idx < 0 || idx == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(idx + 1).toLowerCase(Locale.ROOT);
    }

    /** 附件校验失败异常（message 为完整不符合项，分号分隔） */
    public static class AttachmentValidationException extends RuntimeException {
        public AttachmentValidationException(String message) {
            super(message);
        }
    }
}
