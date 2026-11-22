package com.fmp.accounting.rule.api;

import com.fmp.accounting.rule.service.AccountingConfigPackageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * PAY_ORDER 会计侧配置包端点（P4-05BE）：可重复导入（contentHash 复算不一致按篡改 422；
 * 以正向事件编码为整包幂等锚点，已导入时全部 SKIPPED 不覆盖），导入即完成事件级冻结
 * （E成交 + E取消），供演示/验收环境一键交付（生产经正式配置流程）。
 */
@Tag(name = "accounting-config-packages", description = "数据配置 · PAY_ORDER 会计侧配置包")
@RestController
@RequestMapping("/api/v1")
@Validated
public class AccountingConfigPackageController {

    private final AccountingConfigPackageService accountingConfigPackageService;

    public AccountingConfigPackageController(AccountingConfigPackageService accountingConfigPackageService) {
        this.accountingConfigPackageService = accountingConfigPackageService;
    }

    @Operation(summary = "导入会计侧配置包",
            description = "contentHash 复算不一致按篡改拒绝（422，复算值入 details）；以正向事件编码为整包"
                    + "幂等锚点（已导入时全部对象 SKIPPED 不覆盖，含已冻结版本）；导入顺序凭证表→事件来源→"
                    + "正向事件（分类/分录取值）→事件级冻结→冲销事件（三属性）→冻结；任一步骤失败整体回滚。")
    @PostMapping("/accounting-config-packages/import")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountingConfigPackageImportResult importPackage(
            @Valid @RequestBody AccountingConfigPackageImportRequest request,
            @Parameter(description = "操作人（当前登录用户，为空时按 system）") @RequestParam(required = false) String operator) {
        return accountingConfigPackageService.importPackage(request, operator);
    }
}
