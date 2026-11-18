package com.fmp.accounting.shared.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 规范 JSON 序列化与内容哈希单源（P3-07）。
 *
 * <p>规范序列化：启用 Map 键排序（{@link SerializationFeature#ORDER_MAP_ENTRIES_BY_KEYS}），
 * 配合调用方以 {@link java.util.LinkedHashMap} 固定键顺序、以稳定顺序构造列表，
 * 保证同一内容序列化字节可复现；哈希为序列化结果 UTF-8 字节的 SHA-256 十六进制 64 字符（小写）。
 *
 * <p>单一来源约束（概要设计 §5.2）：{@code rule_release.content_hash}、
 * {@code interface_version.content_hash} 与配置模板导出 {@code contentHash} 全部走本工具，
 * 消除多处序列化规范漂移（P2-14 私有实现重构收敛于此，行为不变）。
 */
public final class CanonicalJson {

    /**
     * 规范 JSON 序列化器：启用 Map 键排序；列表顺序由调用方构造时保证稳定。
     */
    private static final ObjectMapper CANONICAL_JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private CanonicalJson() {
    }

    /**
     * 规范序列化：Map 键排序 + 稳定列表顺序，同一内容产出同一字节串。
     *
     * @throws IllegalStateException 序列化失败（调用方内容不可序列化时终止，属编程错误）
     */
    public static String serialize(Object value) {
        try {
            return CANONICAL_JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("规范 JSON 序列化失败", e);
        }
    }

    /**
     * SHA-256 十六进制 64 字符（小写），对 UTF-8 字节计算。
     */
    public static String sha256Hex(String value) {
        return sha256Hex(value.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * SHA-256 十六进制 64 字符（小写），对原始字节计算（P3-08）。
     *
     * <p>供上游 HTTPS 接入 {@code ingest_request.payload_hash} 使用：请求体原始字节
     * 字节级哈希，不做 JSON 规范化（同键同报文判定依据，概要设计 §8.2）。
     * 算法与 {@code HmacSignatureService.sha256Hex(byte[])} 一致（MessageDigest + HexFormat 小写）；
     * 放置 shared 因模块边界（ArchUnit）ingestion 不得依赖 iam。
     */
    public static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }
}
