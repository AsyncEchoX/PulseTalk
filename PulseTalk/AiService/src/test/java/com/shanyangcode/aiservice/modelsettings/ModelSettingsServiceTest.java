package com.shanyangcode.aiservice.modelsettings;

import com.shanyangcode.common.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class ModelSettingsServiceTest {
    private static final String ACCOUNT = "pulsetalk:model-settings:v1:42";
    private static final String FAKE = "synthetic-local-test-1234";
    private static final ModelSettingsService.Input INPUT = new ModelSettingsService.Input("openai", "demo-v1", FAKE);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final ModelProbe probe = mock(ModelProbe.class);
    private final ObjectMapper json = new ObjectMapper();
    private ModelSettingsService settings;
    private ModelVault vault;
    @TempDir Path home;

    @BeforeEach void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        vault = new ModelVault("", home.toString());
        settings = new ModelSettingsService(redis, vault, probe);
    }

    @Test void encryptedSettingsSurviveRestartButCannotMoveBetweenAccounts() throws Exception {
        var selected = settings.save(42, INPUT);
        var ciphertext = ArgumentCaptor.forClass(String.class);
        verify(values).set(eq(ACCOUNT), ciphertext.capture());
        String saved = ciphertext.getValue();
        assertFalse(saved.contains(FAKE));
        assertNotEquals(saved, vault.seal(ACCOUNT, selected));
        assertEquals(selected, new ModelVault("", home.toString()).open(ACCOUNT, saved));
        assertThrows(IllegalStateException.class, () -> new ModelVault("invalid", home.toString()).seal(ACCOUNT, selected));
        when(values.get(ACCOUNT)).thenReturn(saved);
        assertEquals(selected, settings.find(42).orElseThrow());
        assertTrue(settings.find(43).isEmpty());
        when(values.get(ACCOUNT + "0")).thenReturn(saved);
        assertThrows(BusinessException.class, () -> settings.find(420));
        assertFalse((INPUT.toString() + selected + json.writeValueAsString(INPUT)
                + json.writeValueAsString(selected)).contains(FAKE));
        settings.remove(42);
        verify(redis).delete(ACCOUNT);
    }

    @Test void onlySameProviderCanReuseKeyAndStaleEditsCannotRestoreIt() {
        var stored = vault.seal(ACCOUNT, new ModelProfile("openai", "demo-v1", FAKE));
        var edit = new ModelSettingsService.Input("openai", "demo-v2", "");
        assertThrows(BusinessException.class, () -> settings.save(42, edit));
        when(values.get(ACCOUNT)).thenReturn(stored);
        assertThrows(BusinessException.class, () -> settings.save(42,
                new ModelSettingsService.Input("deepseek", "demo", null)));
        when(redis.execute(any(RedisScript.class), eq(List.of(ACCOUNT)), eq(stored), anyString()))
                .thenReturn(1L, 0L);
        assertEquals(new ModelProfile("openai", "demo-v2", FAKE), settings.save(42, edit));
        assertThrows(BusinessException.class, () -> settings.save(42, edit));
        verify(values, never()).set(anyString(), anyString());
    }

    @Test void rejectsUnknownDestinationsAndInvalidInputBeforeStorage() {
        for (var bad : List.of(new ModelSettingsService.Input("https://invalid.example", "demo", FAKE),
                new ModelSettingsService.Input("deepseek", "sk-mistaken-key", FAKE),
                new ModelSettingsService.Input("dashscope", "a".repeat(129), FAKE),
                new ModelSettingsService.Input("openai", "demo", "invalid\r\nheader"),
                new ModelSettingsService.Input("openai", FAKE, FAKE),
                new ModelSettingsService.Input(null, "demo", FAKE))) {
            assertThrows(BusinessException.class, () -> settings.save(42, bad));
        }
        verifyNoInteractions(values, probe);
    }

    @Test void connectionCheckIsThrottledAndDoesNotChangeTheSavedProfile() {
        when(values.setIfAbsent(ACCOUNT + ":probe", "1", Duration.ofSeconds(3))).thenReturn(true, false);
        settings.test(42, INPUT);
        assertThrows(BusinessException.class, () -> settings.test(42, INPUT));
        verify(probe).check(new ModelProfile("openai", "demo-v1", FAKE));
        verify(values, never()).set(anyString(), anyString());
    }

    @Test void probeUsesProviderEndpointAndSuppressesErrorPayloads() throws Exception {
        var http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(http.send(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any())).thenReturn(response);
        when(response.statusCode()).thenReturn(200, 401, 429, 200);
        when(response.body()).thenReturn("{\"choices\":[{\"message\":{}}]}", FAKE);
        var client = new ModelProbe(json, http);
        var profile = new ModelProfile("deepseek", "demo", FAKE);
        client.check(profile);
        var capture = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(capture.capture(), any());
        assertEquals("https://api.deepseek.com/v1/chat/completions", capture.getValue().uri().toString());
        assertEquals("Bearer " + FAKE, capture.getValue().headers().firstValue("Authorization").orElseThrow());
        for (int i = 0; i < 3; i++) {
            var error = assertThrows(BusinessException.class, () -> client.check(profile));
            assertFalse(error.getMessage().contains(FAKE));
        }
    }
}
