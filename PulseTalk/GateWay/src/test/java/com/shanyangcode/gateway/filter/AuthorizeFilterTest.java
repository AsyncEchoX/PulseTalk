package com.shanyangcode.gateway.filter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import reactor.core.publisher.Mono;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 网关鉴权过滤器白名单测试：精确匹配放行，前缀构造路径不得绕过鉴权
 */
class AuthorizeFilterTest {

    private AuthorizeFilter authorizeFilter;

    @BeforeEach
    void setUp() {
        authorizeFilter = new AuthorizeFilter();
        ReflectionTestUtils.setField(authorizeFilter, "stringRedisTemplate", mock(StringRedisTemplate.class));
    }

    private ServerWebExchange filter(String path, AtomicBoolean chainCalled) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get(path).build());
        GatewayFilterChain chain = webExchange -> {
            chainCalled.set(true);
            return Mono.empty();
        };
        authorizeFilter.filter(exchange, chain).block();
        return exchange;
    }

    @Test
    void exactWhitelistPathsPassThrough() {
        for (String path : new String[]{"/api/user/register", "/api/user/login/password", "/api/user/refresh"}) {
            AtomicBoolean chainCalled = new AtomicBoolean(false);
            filter(path, chainCalled);
            assertTrue(chainCalled.get(), "白名单精确路径应直接放行: " + path);
        }
    }

    @Test
    void prefixExtendedWhitelistPathsAreRejected() {
        // 修复前 startsWith 会让这些路径绕过鉴权
        for (String path : new String[]{
                "/api/user/login/password/admin",
                "/api/user/login/password.evil",
                "/api/user/register/anything",
                "/api/user/refreshToken"}) {
            AtomicBoolean chainCalled = new AtomicBoolean(false);
            ServerWebExchange exchange = filter(path, chainCalled);
            assertFalse(chainCalled.get(), "前缀构造路径不得绕过鉴权: " + path);
            assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
        }
    }

    @Test
    void protectedPathWithoutTokenIsRejected() {
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        ServerWebExchange exchange = filter("/api/message/history", chainCalled);
        assertFalse(chainCalled.get());
        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
    }
}
