package com.shanyangcode.aiservice.modelsettings;

import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.common.ErrorCode;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class ModelSettingsService {
    private static final String PREFIX = "pulsetalk:model-settings:v1:";
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    private static final Pattern KEY = Pattern.compile("[!-~]{8,512}");
    private static final DefaultRedisScript<Long> REUSE = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[2])
            return 1
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ModelVault vault;
    private final ModelProbe probe;

    public record Input(String provider, String model, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String apiKey) {
        @Override public String toString() { return "ModelSettingsInput[redacted]"; }
    }

    public Optional<ModelProfile> find(long userId) {
        String account = PREFIX + userId;
        return Optional.ofNullable(redis.opsForValue().get(account)).map(value -> read(account, value));
    }

    private ModelProfile read(String account, String value) {
        try {
            return vault.open(account, value);
        } catch (IllegalStateException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "无法解密个人模型设置，请检查服务端加密配置或重新填写密钥");
        }
    }

    ModelProfile save(long userId, Input input) {
        String account = PREFIX + userId;
        String original = blankKey(input) ? redis.opsForValue().get(account) : null;
        ModelProfile profile = resolve(input, account, original);
        String sealed;
        try {
            sealed = vault.seal(account, profile);
        } catch (IllegalStateException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "保存失败，请检查服务端加密配置");
        }
        if (original == null) {
            redis.opsForValue().set(account, sealed);
        } else {
            // A delayed model change must not restore a deleted or rotated key.
            Long applied = redis.execute(REUSE, List.of(account), original, sealed);
            if (!Long.valueOf(1).equals(applied)) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "配置已变更，请刷新后重试");
            }
        }
        return profile;
    }

    void remove(long userId) {
        redis.delete(PREFIX + userId);
    }

    void test(long userId, Input input) {
        String account = PREFIX + userId;
        var selected = resolve(input, account, blankKey(input) ? redis.opsForValue().get(account) : null);
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(account + ":probe", "1", Duration.ofSeconds(3)))) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "测试过于频繁，请稍后重试");
        }
        probe.check(selected);
    }

    private boolean blankKey(Input input) {
        return input.apiKey() == null || input.apiKey().isBlank();
    }

    private ModelProfile resolve(Input input, String account, String original) {
        String provider = input.provider();
        String model = input.model() == null ? "" : input.model().strip();
        if (!MODEL.matcher(model).matches() || model.startsWith("sk-")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请填写正确的模型 ID");
        }
        String key = input.apiKey() == null ? "" : input.apiKey().strip();
        if (key.isEmpty()) {
            if (original == null) throw new BusinessException(ErrorCode.PARAMS_ERROR, "请填写 API Key");
            ModelProfile saved = read(account, original);
            if (!saved.provider().equals(provider)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "更换服务商时需要填写新的 API Key");
            }
            key = saved.apiKey();
        }
        if (model.equals(key)) throw new BusinessException(ErrorCode.PARAMS_ERROR, "请填写正确的模型 ID");
        if (!KEY.matcher(key).matches() || "not-configured".equalsIgnoreCase(key) || "your_qwen_api_key_here".equals(key)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "API Key 需要 8 至 512 个非空白 ASCII 字符");
        }
        try {
            return new ModelProfile(provider, model, key);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请选择支持的服务商");
        }
    }
}
