package com.fmp.accounting.rule.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ConfigStatus 枚举语义测试（P2-01：与概要设计 §5.2 一致）。
 */
class ConfigStatusTest {

    @Test
    void 三态齐备且声明顺序与设计一致() {
        assertThat(ConfigStatus.values())
                .containsExactly(ConfigStatus.DRAFT, ConfigStatus.FROZEN, ConfigStatus.DISABLED);
    }

    @Test
    void 状态名与文档口径对齐() {
        // §5.2：DRAFT 可编辑不可被生产批次引用；FROZEN 已冻结内容不可变；DISABLED 不再被新批次选择但历史可读
        assertThat(ConfigStatus.DRAFT.name()).isEqualTo("DRAFT");
        assertThat(ConfigStatus.FROZEN.name()).isEqualTo("FROZEN");
        assertThat(ConfigStatus.DISABLED.name()).isEqualTo("DISABLED");
    }
}
