package com.shanyangcode.common.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shanyangcode.common.utils.JwtUtil;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 校验请求声明的用户身份与 Access-Token 主体一致，防止通过篡改 userId / senderId 等参数横向越权。
 * <p>
 * 覆盖范围：
 * - 路径：/api/contact/{userId}/**
 * - 查询参数：userId
 * - JSON 请求体：userId、senderId、creatorId、inviterId
 * <p>
 * 内部服务调用（/api/internal/**）与认证白名单不做校验；无 Access-Token 的请求交由网关处理。
 */
@Slf4j
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class UserIdentityFilter extends OncePerRequestFilter {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Pattern CONTACT_USER_PATH = Pattern.compile("^/api/contact/([^/]+)(?:/.*)?$");
    private static final Set<String> BODY_USER_FIELDS = Set.of("userId", "senderId", "creatorId", "inviterId");
    private static final List<String> WHITELIST = List.of(
            "/api/user/register",
            "/api/user/login/password",
            "/api/user/refresh"
    );

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        if (path.startsWith("/actuator") || path.startsWith("/error") || path.startsWith("/api/internal/")) {
            return true;
        }
        if (WHITELIST.stream().anyMatch(path::startsWith)) {
            return true;
        }
        String token = request.getHeader("Access-Token");
        return token == null || token.isBlank();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Claims claims = JwtUtil.parse(request.getHeader("Access-Token"));
        if (claims == null || claims.getSubject() == null) {
            chain.doFilter(request, response);
            return;
        }
        String subject = claims.getSubject();
        Set<String> declaredUserIds = new HashSet<>();

        Matcher matcher = CONTACT_USER_PATH.matcher(request.getRequestURI());
        if (matcher.matches()) {
            declaredUserIds.add(matcher.group(1));
        }

        for (String field : BODY_USER_FIELDS) {
            String value = request.getParameter(field);
            if (value != null && !value.isBlank()) {
                declaredUserIds.add(value.trim());
            }
        }

        HttpServletRequest requestToUse = request;
        if (isJsonRequest(request)) {
            byte[] body = request.getInputStream().readAllBytes();
            requestToUse = new CachedBodyHttpServletRequest(request, body);
            if (body.length > 0) {
                try {
                    JsonNode root = OBJECT_MAPPER.readTree(body);
                    for (String field : BODY_USER_FIELDS) {
                        JsonNode node = root.get(field);
                        if (node != null && !node.isNull() && !node.asText().isBlank()) {
                            declaredUserIds.add(node.asText().trim());
                        }
                    }
                } catch (Exception e) {
                    log.warn("解析请求体用户身份失败: {}", e.getMessage());
                }
            }
        }

        for (String declaredUserId : declaredUserIds) {
            if (!subject.equals(declaredUserId)) {
                log.warn("用户身份不匹配，tokenSubject={}, declaredUserId={}, path={}",
                        subject, declaredUserId, request.getRequestURI());
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"code\":40300,\"message\":\"禁止访问：用户身份不匹配\",\"data\":null}");
                return;
            }
        }

        chain.doFilter(requestToUse, response);
    }

    private boolean isJsonRequest(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType == null) {
            return false;
        }
        String method = request.getMethod();
        boolean bodyMethod = "POST".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method)
                || "DELETE".equalsIgnoreCase(method);
        return bodyMethod && contentType.toLowerCase(Locale.ROOT).contains("application/json");
    }

    /**
     * 缓存请求体，保证过滤器读取后控制器仍能正常获取 @RequestBody。
     */
    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        private CachedBodyHttpServletRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return input.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    // 同步读取场景无需实现
                }
            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding != null ? Charset.forName(encoding) : StandardCharsets.UTF_8;
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
