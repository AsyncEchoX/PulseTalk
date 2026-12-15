package com.shanyangcode.userservice.service;

import com.shanyangcode.common.utils.ImageMessageStorage;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.enums.UserSessionStatusEnum;
import com.shanyangcode.common.exception.ThrowUtils;
import com.shanyangcode.common.utils.JwtUtil;
import com.shanyangcode.userservice.model.dto.request.MediaReadRequest;
import com.shanyangcode.userservice.model.entity.UserSession;
import com.shanyangcode.userservice.utils.OssUtils;
import io.jsonwebtoken.Claims;
import io.minio.http.Method;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class MediaReadService {

    private static final Pattern AVATAR_OBJECT = Pattern.compile("[0-9]+_[0-9]+_.+");

    private final OssUtils ossUtils;
    private final UserSessionService userSessionService;
    private final StringRedisTemplate redis;
    private final JdbcTemplate jdbc;

    @Value("${minio.read-url-expiry-seconds:300}")
    private int expirySeconds;

    public ReadUrl resolve(String accessToken, MediaReadRequest request) {
        Claims claims = accessToken == null ? null : JwtUtil.parse(accessToken);
        ThrowUtils.throwIf(claims == null, ErrorCode.NOT_LOGIN_ERROR);
        String userId = claims.getSubject();
        String currentToken = redis.opsForValue().get(CommonConstant.ACCESS_TOKEN_PREFIX + userId);
        ThrowUtils.throwIf(!accessToken.equals(currentToken), ErrorCode.NOT_LOGIN_ERROR);

        String objectName = ossUtils.objectName(CommonConstant.BUCKET_NAME, request.reference());
        if (objectName == null || !canRead(Long.valueOf(userId), objectName, request)) {
            return null;
        }

        String url = ossUtils.signedUrl(Method.GET, CommonConstant.BUCKET_NAME, objectName, expirySeconds);
        return new ReadUrl(url, expirySeconds);
    }

    private boolean canRead(Long userId, String objectName, MediaReadRequest request) {
        if (request.sessionId() == null) {
            // 头像是所有已登录用户可见的资料，使用既有的用户 ID 和时间戳命名。
            return request.messageId() == null && AVATAR_OBJECT.matcher(objectName).matches();
        }
        boolean isMember = userSessionService.lambdaQuery()
                .eq(UserSession::getUserId, userId)
                .eq(UserSession::getSessionId, request.sessionId())
                .eq(UserSession::getStatus, UserSessionStatusEnum.NORMAL.getCode())
                .exists();
        if (!isMember) {
            return false;
        }
        // Pending uploads use a local preview. Never grant a chat URL without a live message.
        if (request.messageId() == null) return false;

        // 消息 ID 是主键。比对实际存储的引用，防止用会话内的消息 ID 签发其他对象。
        return jdbc.queryForList("SELECT content FROM message WHERE message_id = ? AND session_id = ? AND type = ? AND recalled_at IS NULL",
                        String.class, request.messageId(), request.sessionId(), MessageTypeConstant.IMAGE_MESSAGE)
                .stream().map(value -> ImageMessageStorage.decode(MessageTypeConstant.IMAGE_MESSAGE, value))
                .anyMatch(body -> request.reference().equals(body.getContent()));
    }

    public record ReadUrl(String url, int expiresInSeconds) {
    }
}
