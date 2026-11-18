package com.fmp.accounting.iam.api;

import com.fmp.accounting.iam.service.HmacSignatureService;
import com.fmp.accounting.iam.service.NonceReplayGuard;
import com.fmp.accounting.iam.service.UpstreamClientProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.StreamUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 上游客户端 HMAC-SHA256 认证过滤器（P1-03-d；P3-08 追加最小接口权限检查）。
 *
 * <p>作用于 {@code POST /api/v1/ingestion/{interfaceCode}/records} 一类上游端点。
 * 校验顺序：clientId 存在 → 时间戳窗口 → nonce 防重放（Redis）→ body hash + 签名常数时间比对 →
 * 接口授权（clientId 的允许列表）。认证失败返回 401；授权失败返回 403；
 * 日志不记录密钥与签名值（红线 10）。
 *
 * <p>通过后向 SecurityContext 写入 {@code ROLE_UPSTREAM_CLIENT} 主体，并将请求体
 * 缓存包装传递下游（{@link CachedBodyRequest}），供端点按原始字节计算 payload_hash。
 */
public class UpstreamHmacAuthFilter extends OncePerRequestFilter {

    public static final String HEADER_CLIENT_ID = "X-Client-Id";
    public static final String HEADER_TIMESTAMP = "X-Timestamp";
    public static final String HEADER_NONCE = "X-Nonce";
    public static final String HEADER_SIGNATURE = "X-Signature";

    /** 上游接入端点路径模式：捕获 {interfaceCode} 供最小接口权限检查 */
    private static final Pattern RECORDS_PATH = Pattern.compile("^/api/v1/ingestion/([^/]+)/records$");

    private static final Logger log = LoggerFactory.getLogger(UpstreamHmacAuthFilter.class);

    private final HmacSignatureService signatureService;
    private final NonceReplayGuard nonceGuard;
    private final UpstreamClientProperties properties;
    private final ObjectMapper objectMapper;

    public UpstreamHmacAuthFilter(HmacSignatureService signatureService,
                                  NonceReplayGuard nonceGuard,
                                  UpstreamClientProperties properties,
                                  ObjectMapper objectMapper) {
        this.signatureService = signatureService;
        this.nonceGuard = nonceGuard;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // 只拦截上游接入端点：POST /api/v1/ingestion/{interfaceCode}/records
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        return !RECORDS_PATH.matcher(path).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String clientId = request.getHeader(HEADER_CLIENT_ID);
        String timestamp = request.getHeader(HEADER_TIMESTAMP);
        String nonce = request.getHeader(HEADER_NONCE);
        String signature = request.getHeader(HEADER_SIGNATURE);
        String path = request.getRequestURI();

        // 1) 必备头与客户端存在性
        if (isBlank(clientId) || isBlank(timestamp) || isBlank(nonce) || isBlank(signature)
                || !signatureService.clientExists(clientId)) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "UPSTREAM_AUTH_FAILED",
                    "上游认证失败：缺少认证头或客户端不存在");
            log.info("上游认证拒绝: clientId={}, path={}, 原因=认证头缺失或客户端不存在", clientId, path);
            return;
        }

        // 2) 时间戳窗口
        long epochSeconds;
        try {
            epochSeconds = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "UPSTREAM_AUTH_FAILED",
                    "上游认证失败：时间戳非法");
            return;
        }
        if (!signatureService.isTimestampValid(epochSeconds)) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "UPSTREAM_AUTH_FAILED",
                    "上游认证失败：时间戳超出允许窗口");
            log.info("上游认证拒绝: clientId={}, path={}, 原因=时间戳超窗", clientId, path);
            return;
        }

        // 3) nonce 防重放（Redis 占位，TTL 自动过期）
        if (!nonceGuard.tryAcquire(clientId, nonce)) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "UPSTREAM_REPLAY_REJECTED",
                    "上游认证失败：重复请求（nonce 已使用）");
            log.info("上游认证拒绝: clientId={}, path={}, 原因=nonce 重放", clientId, path);
            return;
        }

        // 4) body hash + 签名比对
        byte[] body = readBody(request);
        String bodyHash = HmacSignatureService.sha256Hex(body);
        String expected = signatureService.expectedSignature(
                clientId, timestamp, nonce, request.getMethod(), path, bodyHash);
        if (!HmacSignatureService.signatureEquals(expected, signature)) {
            // 开发诊断：仅在 debug 级输出期望值，便于核对客户端实现；生产关闭
            if (log.isDebugEnabled()) {
                log.debug("签名不匹配诊断: clientId={}, path={}, bodyHash={}, expected={}, actual={}",
                        clientId, path, bodyHash, expected, signature);
            }
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "UPSTREAM_AUTH_FAILED",
                    "上游认证失败：签名校验不通过");
            log.info("上游认证拒绝: clientId={}, path={}, 原因=签名不匹配", clientId, path);
            return;
        }

        // 5) 最小接口权限（P3-08）：clientId → 允许的 interfaceCode 列表；
        //    未配置允许列表的客户端 deny 全部（安全默认）。密钥/签名值不入日志。
        String interfaceCode = interfaceCodeOf(path);
        if (interfaceCode == null || !properties.isInterfaceAllowed(clientId, interfaceCode)) {
            reject(response, HttpServletResponse.SC_FORBIDDEN, "UPSTREAM_INTERFACE_FORBIDDEN",
                    "上游客户端无该接口的推送权限");
            log.info("上游授权拒绝: clientId={}, path={}, 原因=接口不在客户端允许列表", clientId, path);
            return;
        }

        // 通过：写入最小接口权限主体；请求体缓存包装传递下游（原始字节可重复读）
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                clientId, null, List.of(new SimpleGrantedAuthority("ROLE_UPSTREAM_CLIENT")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        chain.doFilter(new CachedBodyRequest(request, body), response);
    }

    /** 从上游接入端点路径提取 {interfaceCode}；非该模式返回 null。 */
    static String interfaceCodeOf(String path) {
        var matcher = RECORDS_PATH.matcher(path);
        return matcher.matches() ? matcher.group(1) : null;
    }

    private byte[] readBody(HttpServletRequest request) throws IOException {
        if (request instanceof ContentCachingRequestWrapper cached) {
            byte[] cachedBody = cached.getContentAsByteArray();
            if (cachedBody.length > 0) {
                return cachedBody;
            }
        }
        return StreamUtils.copyToByteArray(request.getInputStream());
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(), Map.of(
                "code", code,
                "message", message,
                "details", Map.of(),
                "traceId", ""));
    }
}
