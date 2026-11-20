package com.fmp.accounting.ingestion.api;

import com.fmp.accounting.ingestion.service.ConfigPackageImportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * PAY_ORDER 演示配置包端点（P3-11 / issue #15 验收 4）：可重复导入的配置包入口——
 * 接口模板（07 格式）+ 数据规则 + 样本见 {@code config/pay-order/}（含版本对应关系与
 * 校验哈希）。导入单事务、幂等（code 已存在 SKIPPED 不覆盖已发布版本）、
 * contentHash 篡改拒绝（422）；导入成功自动发布，导入即可推送样本演示 HTTPS 全链路。
 */
@Tag(name = "config-packages", description = "数据配置 · PAY_ORDER 演示配置包")
@RestController
@RequestMapping("/api/v1/ingestion/config-packages")
@Validated
public class ConfigPackageController {

    private final ConfigPackageImportService configPackageImportService;

    public ConfigPackageController(ConfigPackageImportService configPackageImportService) {
        this.configPackageImportService = configPackageImportService;
    }

    /**
     * 导入配置包（幂等）：返回逐对象摘要（IMPORTED 导入并自动发布 / SKIPPED 跳过不覆盖）。
     */
    @Operation(summary = "导入 PAY_ORDER 演示配置包",
            description = "单事务导入接口模板与数据规则并自动发布；可重复导入，编码已存在一律 SKIPPED "
                    + "不覆盖已发布版本；contentHash 复算不一致按篡改拒绝（422）。")
    @PostMapping("/import")
    public ConfigPackageImportResult importPackage(@Valid @RequestBody ConfigPackageImportRequest request) {
        return configPackageImportService.importPackage(request);
    }
}
