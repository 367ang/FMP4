package com.fmp.accounting.rule.service;

import com.fmp.accounting.rule.domain.Release;
import com.fmp.accounting.rule.infra.ReleaseMapper;
import com.fmp.accounting.shared.api.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 通用发布快照写入服务单元测试（P3-07，Mockito）：版本号分配、哈希计算、
 * 唯一冲突兜底与入参校验分支。
 */
@ExtendWith(MockitoExtension.class)
class ReleaseSnapshotServiceTest {

    @Mock
    private ReleaseMapper releaseMapper;

    @InjectMocks
    private ReleaseSnapshotService service;

    @Test
    void 写入快照并返回重查到的releaseId() {
        when(releaseMapper.selectMaxVersionNo("interface_def", 7L)).thenReturn(null);
        Release inserted = release(7L, 1);
        when(releaseMapper.insert(any())).thenReturn(1);
        when(releaseMapper.selectByConfig("interface_def", 7L)).thenReturn(List.of(inserted));

        Long releaseId = service.snapshot("interface_def", 7L,
                Map.of("code", "PAY_ORDER"), Map.of("valueSets", List.of()), "tester");

        assertThat(releaseId).isEqualTo(99L);
        ArgumentCaptor<Release> captor = ArgumentCaptor.forClass(Release.class);
        org.mockito.Mockito.verify(releaseMapper).insert(captor.capture());
        Release saved = captor.getValue();
        // 版本号 max+1（无历史时为 1）；哈希为规范序列化 SHA-256；操作人原样
        assertThat(saved.versionNo()).isEqualTo(1);
        assertThat(saved.contentHash())
                .isEqualTo(com.fmp.accounting.shared.support.CanonicalJson
                        .sha256Hex("{\"code\":\"PAY_ORDER\"}"));
        assertThat(saved.operator()).isEqualTo("tester");
        assertThat(saved.configType()).isEqualTo("interface_def");
        assertThat(saved.configId()).isEqualTo(7L);
    }

    @Test
    void 版本号在同配置线内递增() {
        when(releaseMapper.selectMaxVersionNo("interface_def", 7L)).thenReturn(3);
        when(releaseMapper.insert(any())).thenReturn(1);
        when(releaseMapper.selectByConfig("interface_def", 7L)).thenReturn(List.of(release(7L, 4)));

        service.snapshot("interface_def", 7L, Map.of("code", "X"), null, null);

        ArgumentCaptor<Release> captor = ArgumentCaptor.forClass(Release.class);
        org.mockito.Mockito.verify(releaseMapper).insert(captor.capture());
        assertThat(captor.getValue().versionNo()).isEqualTo(4);
    }

    @Test
    void 版本唯一冲突转语义化409() {
        when(releaseMapper.selectMaxVersionNo("interface_def", 7L)).thenReturn(null);
        when(releaseMapper.insert(any())).thenThrow(new DuplicateKeyException("uk_rule_release_version"));

        assertThatThrownBy(() -> service.snapshot("interface_def", 7L, Map.of("code", "X"), null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_VERSION_CONFLICT");
    }

    @Test
    void 空白configType与空内容被拒() {
        assertThatThrownBy(() -> service.snapshot(" ", 7L, Map.of(), null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_INVALID_CONFIG_TYPE");
        assertThatThrownBy(() -> service.snapshot("interface_def", 7L, null, null, null))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getCode())
                .isEqualTo("RULE_RELEASE_CONTENT_REQUIRED");
    }

    private static Release release(Long configId, int versionNo) {
        return new Release(99L, "interface_def", configId, versionNo,
                "{}", "hash", null, null, null, "tester", null);
    }
}
