package com.fmp.accounting.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 模块边界规则（AGENTS.md「模块边界」表 → 机器强制）。
 *
 * <p>覆盖四条：
 * <ul>
 *   <li>分层依赖方向（api→service→domain/infra）：domain 纯净、api 不直达 infra、infra 不反向依赖 api/service；</li>
 *   <li>模块间依赖白名单（调用方向：配置与主数据被引擎引用、会计调用凭证投影、报表只读投影）；</li>
 *   <li>shared 不得依赖业务模块；</li>
 *   <li>reporting 只读：不得依赖 accounting/ingestion，accounting 也不得依赖 reporting。</li>
 * </ul>
 */
class ModuleBoundaryTest {

    private static final String ROOT = "com.fmp.accounting";

    private static final String[] BUSINESS_MODULES = {
            "iam", "masterdata", "ingestion", "rule", "accounting",
            "posting", "reporting", "job", "audit"
    };

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(ROOT);

    // ---------------------------------------------------------------- 分层方向

    @Test
    void domain层不得依赖任何模块的apiServiceInfra层() {
        String[] targets = layerPackages("api", "service", "infra");
        for (String module : BUSINESS_MODULES) {
            noClasses().that().resideInAPackage(pkg(module, "domain"))
                    .should().dependOnClassesThat().resideInAnyPackage(targets)
                    .as(String.format("模块 %s 的 domain 层必须保持纯净", module))
                    .check(classes);
        }
    }

    @Test
    void api层不得直达任何模块的infra层() {
        String[] targets = layerPackages("infra");
        for (String module : BUSINESS_MODULES) {
            noClasses().that().resideInAPackage(pkg(module, "api"))
                    .should().dependOnClassesThat().resideInAnyPackage(targets)
                    .as(String.format("模块 %s 的 api 层不得直接访问 infra 实现", module))
                    .check(classes);
        }
    }

    @Test
    void infra层不得反向依赖api或service层() {
        String[] targets = layerPackages("api", "service");
        for (String module : BUSINESS_MODULES) {
            noClasses().that().resideInAPackage(pkg(module, "infra"))
                    .should().dependOnClassesThat().resideInAnyPackage(targets)
                    .as(String.format("模块 %s 的 infra 层不得反向依赖 api/service", module))
                    .check(classes);
        }
    }

    // ---------------------------------------------------------------- 模块白名单

    @Test
    void 模块间依赖不得超出白名单() {
        for (String module : BUSINESS_MODULES) {
            for (String denied : deniedTargets(module)) {
                noClasses().that().resideInAPackage(pkg(module))
                        .should().dependOnClassesThat().resideInAPackage(pkg(denied))
                        .as(String.format("模块 %s 不得依赖模块 %s（违反调用方向白名单）", module, denied))
                        .check(classes);
            }
        }
    }

    @Test
    void 禁止跨模块直达他方infra层() {
        for (String module : BUSINESS_MODULES) {
            noClasses().that().resideOutsideOfPackage(pkg(module))
                    .should().dependOnClassesThat().resideInAPackage(pkg(module, "infra"))
                    .as(String.format("模块 %s 的 infra 是实现细节，仅本模块可访问", module))
                    .check(classes);
        }
    }

    // ---------------------------------------------------------------- shared 与 reporting

    @Test
    void shared不得依赖任何业务模块() {
        noClasses().that().resideInAPackage(ROOT + ".shared..")
                .should().dependOnClassesThat().resideInAnyPackage(modulePackages(BUSINESS_MODULES))
                .as("shared 是横切契约，不得依赖任何业务模块")
                .check(classes);
    }

    @Test
    void reporting只读不得依赖accounting或ingestion() {
        noClasses().that().resideInAPackage(pkg("reporting"))
                .should().dependOnClassesThat().resideInAnyPackage(pkg("accounting"), pkg("ingestion"))
                .as("reporting 模块整体只读，不得依赖 accounting/ingestion（防止反向修改账务）")
                .check(classes);
    }

    @Test
    void accounting不得依赖reporting() {
        noClasses().that().resideInAPackage(pkg("accounting"))
                .should().dependOnClassesThat().resideInAPackage(pkg("reporting"))
                .as("禁止报表反向进入会计执行链：accounting 不得依赖 reporting")
                .check(classes);
    }

    // ---------------------------------------------------------------- 工具

    /** 各模块允许依赖的业务模块集合（shared 始终允许，不在此列）。 */
    private static String[] allowedTargets(String module) {
        return switch (module) {
            case "iam" -> new String[0];
            // 数据引擎配置侧（P3-07）：发布经 rule 通用快照服务写 rule_release 快照（表所有权在 rule），
            // 字段行值集引用校验经 masterdata 只读服务，导入动作经 audit 服务/注解留痕——均只调他方 service 层
            case "ingestion" -> new String[]{"rule", "masterdata", "audit"};
            case "audit" -> new String[0];
            case "masterdata" -> new String[]{"rule"}; // 引用约束：值集删除前查 rule 引用
            case "rule" -> new String[]{"masterdata"}; // 引擎引用主数据
            case "accounting" -> new String[]{"rule", "masterdata", "posting"}; // 规则匹配 + 凭证投影
            // 凭证引用科目 + 红冲/回滚审计留痕（P4-10：AuditService 同事务 append，红线 10）
            case "posting" -> new String[]{"masterdata", "audit"};
            case "reporting" -> new String[]{"posting"}; // 只读事实与投影
            case "job" -> new String[]{"masterdata", "ingestion", "rule", "accounting", "posting", "reporting"}; // 只编排应用服务
            default -> new String[0];
        };
    }

    private static String[] deniedTargets(String module) {
        java.util.Set<String> allowed = new java.util.HashSet<>(java.util.List.of(allowedTargets(module)));
        allowed.add(module);
        return java.util.Arrays.stream(BUSINESS_MODULES)
                .filter(m -> !allowed.contains(m))
                .toArray(String[]::new);
    }

    private static String pkg(String module) {
        return ROOT + "." + module + "..";
    }

    private static String pkg(String module, String layer) {
        return ROOT + "." + module + "." + layer + "..";
    }

    private static String[] layerPackages(String... layers) {
        return java.util.Arrays.stream(BUSINESS_MODULES)
                .flatMap(m -> java.util.Arrays.stream(layers).map(l -> pkg(m, l)))
                .toArray(String[]::new);
    }

    private static String[] modulePackages(String[] modules) {
        return java.util.Arrays.stream(modules).map(ModuleBoundaryTest::pkg).toArray(String[]::new);
    }
}
