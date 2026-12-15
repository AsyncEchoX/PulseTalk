package com.shanyangcode.common.security;

import com.shanyangcode.common.utils.JwtUtil;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class UserIdentityFilterTest {

    private final UserIdentityFilter filter = new UserIdentityFilter();

    @Test
    void prefixExtendedWhitelistPathIsStillFiltered() throws Exception {
        String token = JwtUtil.generate("1001", 10, TimeUnit.MINUTES);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/user/login/password/evil");
        request.addHeader("Access-Token", token);
        request.setParameter("userId", "2002");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(403, response.getStatus(), "前缀构造白名单路径不得绕过用户身份校验");
    }

    @Test
    void exactWhitelistPathBypassesFilter() throws Exception {
        String token = JwtUtil.generate("1001", 10, TimeUnit.MINUTES);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/user/login/password");
        request.addHeader("Access-Token", token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
        assertNotNull(chain.getRequest());
    }
}
