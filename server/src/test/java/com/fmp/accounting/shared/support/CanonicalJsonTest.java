package com.fmp.accounting.shared.support;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 规范 JSON 序列化与内容哈希单源单元测试（P3-07）：
 * Map 键有序、同输入同字节（哈希可复现）、SHA-256 已知向量。
 */
class CanonicalJsonTest {

    @Test
    void Map键按字典序输出_与插入顺序无关() {
        Map<String, Object> reversed = new LinkedHashMap<>();
        reversed.put("zebra", 1);
        reversed.put("alpha", 2);
        reversed.put("middle", 3);

        String json = CanonicalJson.serialize(reversed);

        assertThat(json).isEqualTo("{\"alpha\":2,\"middle\":3,\"zebra\":1}");
    }

    @Test
    void 同内容不同构造顺序哈希一致() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("code", "PAY_ORDER");
        first.put("name", "付款单接口");
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("name", "付款单接口");
        second.put("code", "PAY_ORDER");

        String hashFirst = CanonicalJson.sha256Hex(CanonicalJson.serialize(first));
        String hashSecond = CanonicalJson.sha256Hex(CanonicalJson.serialize(second));

        assertThat(hashFirst).isEqualTo(hashSecond).hasSize(64).matches("[0-9a-f]{64}");
    }

    @Test
    void null值保留且列表顺序原样输出() {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("valueSetCode", null);
        content.put("fields", List.of("bizNo", "transDate"));

        String json = CanonicalJson.serialize(content);

        assertThat(json).isEqualTo("{\"fields\":[\"bizNo\",\"transDate\"],\"valueSetCode\":null}");
        // 列表顺序由构造方保证：两次序列化同列表同字节
        Map<String, Object> same = new LinkedHashMap<>();
        same.put("valueSetCode", null);
        same.put("fields", List.of("bizNo", "transDate"));
        assertThat(CanonicalJson.serialize(content)).isEqualTo(CanonicalJson.serialize(same));
    }

    @Test
    void sha256已知向量() {
        // echo -n "abc" | shasum -a 256
        assertThat(CanonicalJson.sha256Hex("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
