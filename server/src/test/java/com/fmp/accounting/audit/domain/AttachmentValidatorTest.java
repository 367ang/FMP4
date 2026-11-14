package com.fmp.accounting.audit.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 附件校验器单测（P1-08-b DoD：扩展名/MIME/大小校验生效，§11.3）。
 */
class AttachmentValidatorTest {

    @ParameterizedTest(name = "合法附件: {0} / {1}")
    @CsvSource({
            "凭证.pdf, application/pdf",
            "发票扫描.png, image/png",
            "回单.jpg, image/jpeg",
            "回单.jpeg, image/jpeg",
            "汇总表.xlsx, application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "明细.csv, text/csv",
            "凭证包.zip, application/zip"
    })
    void 合法附件通过校验(String fileName, String contentType) {
        assertThatCode(() -> AttachmentValidator.validate(fileName, contentType, 1024))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "非法扩展名: {0}")
    @ValueSource(strings = {"木马.exe", "脚本.sh", "程序.bat", "网页.html", "动态库.dll"})
    void 危险扩展名被拒绝(String fileName) {
        assertThatThrownBy(() -> AttachmentValidator.validate(fileName, "application/octet-stream", 1024))
                .isInstanceOf(AttachmentValidator.AttachmentValidationException.class)
                .hasMessageContaining("扩展名不允许");
    }

    @Test
    void MIME与扩展名不匹配被拒绝() {
        // 伪装：exe 改名 pdf，但 MIME 声明不对
        assertThatThrownBy(() -> AttachmentValidator.validate("文件.pdf", "application/x-msdownload", 1024))
                .isInstanceOf(AttachmentValidator.AttachmentValidationException.class)
                .hasMessageContaining("MIME 与扩展名不匹配");
    }

    @Test
    void 超过大小上限被拒绝() {
        long overLimit = AttachmentValidator.MAX_SIZE_BYTES + 1;
        assertThatThrownBy(() -> AttachmentValidator.validate("大文件.pdf", "application/pdf", overLimit))
                .isInstanceOf(AttachmentValidator.AttachmentValidationException.class)
                .hasMessageContaining("大小上限");
    }

    @Test
    void 零或负大小被拒绝() {
        assertThatThrownBy(() -> AttachmentValidator.validate("空.pdf", "application/pdf", 0))
                .isInstanceOf(AttachmentValidator.AttachmentValidationException.class)
                .hasMessageContaining("须大于 0");
    }

    @Test
    void 校验失败一次性返回完整不符合项() {
        // 同时触发扩展名 + MIME + 大小三类错误
        assertThatThrownBy(() -> AttachmentValidator.validate("坏文件.exe", null, -5))
                .isInstanceOf(AttachmentValidator.AttachmentValidationException.class)
                .hasMessageContaining("扩展名不允许")
                .hasMessageContaining("MIME 必输")
                .hasMessageContaining("须大于 0");
    }
}
