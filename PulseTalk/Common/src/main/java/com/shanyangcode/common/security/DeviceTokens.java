package com.shanyangcode.common.security;

import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.utils.JwtUtil;
import io.jsonwebtoken.Claims;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Shared by the HTTP gateway, protected service endpoints and the WS handshake. */
public final class DeviceTokens {
    public static final String REVOKED_TOPIC = "pulsetalk:session:revoked";

    // A concurrent logout must never allow a last-activity update to recreate a session.
    private static final DefaultRedisScript<Long> VALIDATE = new DefaultRedisScript<>("""
            if redis.call('HGET', KEYS[1], ARGV[1]) ~= ARGV[2] then return 0 end
            if ARGV[1] == 'access' then redis.call('HSET', KEYS[1], 'last', ARGV[3]) end
            return 1
            """, Long.class);

    private DeviceTokens() {}

    public static String key(String userId, String deviceId) {
        return "auth:{" + userId + "}:" + deviceId;
    }

    public static String deviceId(Claims claims) {
        return claims.get("sid", String.class);
    }

    public static String fingerprint(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Claims validate(StringRedisTemplate redis, String token, String kind) {
        Claims claims = JwtUtil.parse(token);
        if (claims == null || claims.getSubject() == null || deviceId(claims) == null) return null;
        Long ok = redis.execute(VALIDATE, List.of(key(claims.getSubject(), deviceId(claims))),
                kind, fingerprint(token), Long.toString(System.currentTimeMillis()));
        return Long.valueOf(1).equals(ok) ? claims : null;
    }

    public static Claims validAccess(StringRedisTemplate redis, String token) {
        return validate(redis, token, "access");
    }

    public static Claims validRefresh(StringRedisTemplate redis, String token) {
        return validate(redis, token, "refresh");
    }

    public static Claims requireAccess(StringRedisTemplate redis, String token) {
        Claims claims = validAccess(redis, token);
        if (claims == null) throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        return claims;
    }

    public static long requireUserId(StringRedisTemplate redis, String accessToken) {
        return Long.parseLong(requireAccess(redis, accessToken).getSubject());
    }
}
