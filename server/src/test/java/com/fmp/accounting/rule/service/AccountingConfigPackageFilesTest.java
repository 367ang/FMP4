package com.fmp.accounting.rule.service;

import com.fmp.accounting.shared.support.CanonicalJson;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 配置包交付文件哈希与口径校验（P4-05BE，纯文件断言，不依赖数据库）：
 * config/pay-order/accounting-config.json 与 golden-expectations.json 的 {@code contentHash}
 * 按导入服务同源口径（除 contentHash 外整包 CanonicalJson 规范序列化 SHA-256）复算必须一致
 * ——「contentHash 可校验」DoD 的持续保障（改动文件未同步哈希即红）；黄金期望凭证集与
 * 配置包编码及 ATS 口径对齐亦在此固化。
 */
class AccountingConfigPackageFilesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Path CONFIG_DIR = Path.of("..", "config", "pay-order");

    private static Map<String, Object> loadWithoutHash(String file) throws Exception {
        var tree = JSON.readTree(Files.readString(CONFIG_DIR.resolve(file)));
        Map<String, Object> content = JSON.convertValue(tree,
                new TypeReference<LinkedHashMap<String, Object>>() {
                });
        content.remove("contentHash");
        return content;
    }

    private static String storedHash(String file) throws Exception {
        return JSON.readTree(Files.readString(CONFIG_DIR.resolve(file)))
                .get("contentHash").asText();
    }

    @Test
    void 交付文件contentHash可复算校验() throws Exception {
        for (String file : List.of("accounting-config.json", "golden-expectations.json")) {
            String recomputed = CanonicalJson.sha256Hex(CanonicalJson.serialize(loadWithoutHash(file)));
            assertThat(recomputed).as(file).isEqualTo(storedHash(file));
        }
    }

    @Test
    void 黄金期望凭证集与配置包编码及ATS口径对齐() throws Exception {
        var cfg = JSON.readTree(Files.readString(CONFIG_DIR.resolve("accounting-config.json")));
        var golden = JSON.readTree(Files.readString(CONFIG_DIR.resolve("golden-expectations.json")));

        // configRef 与配置包编码一一对应
        assertThat(golden.get("configRef").get("voucherTemplateCode").asText())
                .isEqualTo(cfg.get("voucherTemplate").get("code").asText());
        assertThat(golden.get("configRef").get("positiveEventCode").asText())
                .isEqualTo(cfg.get("positiveEvent").get("code").asText());
        assertThat(golden.get("configRef").get("reverseEventCode").asText())
                .isEqualTo(cfg.get("reverseEvent").get("code").asText());

        // ATS 场景齐备：正常 1,000 借贷平衡 / 金额缺失失败 / 跨月取消 V' 落取消月 / 回滚后重生成
        List<String> caseIds = new java.util.ArrayList<>();
        golden.get("cases").forEach(c -> caseIds.add(c.get("caseId").asText()));
        assertThat(caseIds).containsExactly("ATS-1-NORMAL", "ATS-2-AMOUNT-MISSING",
                "ATS-3-CROSS-MONTH-CANCEL", "ROLLBACK-REGENERATE");

        // ATS-1：正常 1,000 一借一贷（借 1002 / 贷 2202），SUM(AMOUNT)=0 借贷平衡（红线 1/7）
        var ats1 = golden.get("cases").get(0).get("expect").get("voucher");
        var lines = ats1.get("entryLines");
        assertThat(lines.get(0).get("value").asText()).isEqualTo("1000.00");
        assertThat(lines.get(0).get("directionField").asText()).isEqualTo("DR");
        assertThat(lines.get(0).get("subjectField").asText()).isEqualTo("1002");
        assertThat(lines.get(1).get("value").asText()).isEqualTo("-1000.00");
        assertThat(lines.get(1).get("directionField").asText()).isEqualTo("CR");
        assertThat(lines.get(1).get("subjectField").asText()).isEqualTo("2202");
        assertThat(ats1.get("balanced").asBoolean()).isTrue();

        // ATS-2：金额缺失 → GENERATED_ERROR 不写有效凭证
        var ats2 = golden.get("cases").get(1).get("expect");
        assertThat(ats2.get("targetStatus").asText()).isEqualTo("GENERATED_ERROR");
        assertThat(ats2.get("voucherCount").asInt()).isZero();

        // ATS-3：跨月取消 V' 会计日期落取消发生期间（cancel_date 所在月），11 月事实零改写
        var ats3 = golden.get("cases").get(2);
        assertThat(ats3.get("expect").get("reversalVoucher").get("accountingDate").asText())
                .isEqualTo("2026-12-15");
        assertThat(ats3.get("expect").get("reversalVoucher").get("entryKind").asText())
                .isEqualTo("REVERSAL");
        assertThat(ats3.get("expect").get("stateTransition").get("novemberFactUntouched").asBoolean())
                .isTrue();

        // 仅演示/验收用途标注保留（DoD 第 5 条）
        assertThat(golden.get("purpose").asText()).contains("仅演示/验收用途");
    }
}
