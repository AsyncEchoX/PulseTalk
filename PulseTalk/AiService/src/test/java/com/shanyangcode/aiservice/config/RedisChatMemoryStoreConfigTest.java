package com.shanyangcode.aiservice.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class RedisChatMemoryStoreConfigTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "example-test-value"})
    void configuresAuthenticationOnlyWhenPresent(String password) {
        var config = new RedisChatMemoryStoreConfig();
        config.setHost("127.0.0.1");
        config.setPort(6379);
        config.setTtl(3600);
        config.setPassword(password);
        assertFalse(config.toString().contains("example-test-value"));
        assertNotNull(config.redisChatMemoryStore());
    }
}
