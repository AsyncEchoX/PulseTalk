package com.shanyangcode.aiservice.modelsettings;

import com.shanyangcode.aiservice.config.DashScopeModelConfig;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.utils.JwtUtil;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import com.shanyangcode.common.security.DeviceTokens;
import io.jsonwebtoken.Jwts;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelSettingsControllerTest {
    private static final String PATH = "/api/ai/model-settings";

    @Test void usesAuthenticatedActorAndOnlyReturnsMaskedHint() throws Exception {
        var settings = mock(ModelSettingsService.class);
        var accounts = mock(ModelAccount.class);
        when(accounts.require("live")).thenReturn(42L);
        var controller = new ModelSettingsController(settings, accounts, mock(DashScopeModelConfig.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        var input = new ModelSettingsService.Input("openai", "demo", "synthetic-local-test-1234");
        var profile = new ModelProfile(input.provider(), input.model(), input.apiKey());
        when(settings.save(42L, input)).thenReturn(profile);
        when(settings.find(42L)).thenReturn(java.util.Optional.of(profile));
        String body = """
                {"userId":99,"provider":"openai","model":"demo","apiKey":"synthetic-local-test-1234"}
                """;
        mvc.perform(put(PATH).header("Access-Token", "live").contentType("application/json").content(body))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.keyHint").value("•••• 1234"))
                .andExpect(content().string(not(containsString(input.apiKey()))));
        mvc.perform(get(PATH).header("Access-Token", "live"))
                .andExpect(jsonPath("$.data.configured").value(true))
                .andExpect(jsonPath("$.data.apiKey").doesNotExist())
                .andExpect(content().string(not(containsString(input.apiKey()))));
        mvc.perform(post(PATH + "/test").header("Access-Token", "live").contentType("application/json").content(body))
                .andExpect(content().string(not(containsString(input.apiKey()))));
        mvc.perform(delete(PATH).header("Access-Token", "live")).andExpect(jsonPath("$.data.configured").value(false));
        mvc.perform(put(PATH).header("Access-Token", "live").contentType("application/json")
                        .content(body.substring(0, body.lastIndexOf('}'))))
                .andExpect(jsonPath("$.code").value(40000))
                .andExpect(content().string(not(containsString(input.apiKey()))));
        verify(settings).save(42L, input);
        verify(settings).find(42L);
        verify(settings).test(42L, input);
        verify(settings).remove(42L);
        verifyNoMoreInteractions(settings);
    }

    @Test @SuppressWarnings("unchecked")
    void singleDeviceLoginsMustStillBeActive() {
        var redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        var accounts = new ModelAccount(redis);
        // Build the legacy shape explicitly, even when the login service now defaults to per-device tokens.
        String login = Jwts.builder().setSubject("42").setExpiration(new Date(System.currentTimeMillis() + 60000))
                .signWith(JwtUtil.getSignInKey()).compact();
        when(values.get(CommonConstant.ACCESS_TOKEN_PREFIX + "42")).thenReturn(login, "revoked");
        assertEquals(42L, accounts.require(login));
        assertThrows(BusinessException.class, () -> accounts.require(login));
        assertThrows(BusinessException.class, () -> accounts.require(null));
    }

    @Test @SuppressWarnings("unchecked")
    void deviceLoginsRequireTheirOwnActiveSession() {
        var redis = mock(StringRedisTemplate.class);
        var accounts = new ModelAccount(redis);
        String login = Jwts.builder().setSubject("42").claim("sid", "device-a")
                .setExpiration(new Date(System.currentTimeMillis() + 60000))
                .signWith(JwtUtil.getSignInKey()).compact();
        when(redis.execute(any(RedisScript.class), eq(List.of(DeviceTokens.key("42", "device-a"))),
                eq("access"), eq(DeviceTokens.fingerprint(login)), anyString())).thenReturn(1L, 0L);
        assertEquals(42L, accounts.require(login));
        assertThrows(BusinessException.class, () -> accounts.require(login));
        verify(redis, never()).opsForValue();
    }
}
