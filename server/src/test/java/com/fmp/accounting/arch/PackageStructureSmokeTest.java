package com.fmp.accounting.arch;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 包结构冒烟：验证 9 个业务模块 + shared 的四层包均可被 ArchUnit 扫描到，
 * 为后续模块边界规则（见 AGENTS.md「模块边界」表）打底。
 */
class PackageStructureSmokeTest {

    private static final String[] BUSINESS_MODULES = {
            "iam", "masterdata", "ingestion", "rule", "accounting",
            "posting", "reporting", "job", "audit"
    };

    private final JavaClasses classes = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.fmp.accounting");

    @Test
    void 根包应被扫描到() {
        assertThat(classes).isNotEmpty();
    }

    @Test
    void 每个业务模块应具备apiServiceDomainInfra四层包() {
        for (String module : BUSINESS_MODULES) {
            for (String layer : new String[]{"api", "service", "domain", "infra"}) {
                assertThat(classes.containPackage(
                        "com.fmp.accounting." + module + "." + layer))
                        .as("模块 %s 缺少 %s 层包", module, layer)
                        .isTrue();
            }
        }
    }

    @Test
    void shared应具备apiConfigSupport三层包() {
        for (String layer : new String[]{"api", "config", "support"}) {
            assertThat(classes.containPackage("com.fmp.accounting.shared." + layer))
                    .as("shared 缺少 %s 层包", layer)
                    .isTrue();
        }
    }
}
