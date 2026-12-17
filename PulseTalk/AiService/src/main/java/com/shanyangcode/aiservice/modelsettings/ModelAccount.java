package com.shanyangcode.aiservice.modelsettings;

import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.security.DeviceTokens;
import com.shanyangcode.common.utils.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ModelAccount {
    private final StringRedisTemplate redis;

    /** The identity comes from a live login, never a user ID in the settings payload. */
    public long require(String accessToken) {
        var claims = JwtUtil.parse(accessToken);
        if (claims != null && claims.getSubject() != null) {
            if (DeviceTokens.deviceId(claims) != null) {
                return DeviceTokens.requireUserId(redis, accessToken);
            }
            // Older single-device sessions are stored directly under the account ID.
            if (accessToken.equals(redis.opsForValue().get(CommonConstant.ACCESS_TOKEN_PREFIX + claims.getSubject()))) {
                return Long.parseLong(claims.getSubject());
            }
        }
        throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
    }
}
