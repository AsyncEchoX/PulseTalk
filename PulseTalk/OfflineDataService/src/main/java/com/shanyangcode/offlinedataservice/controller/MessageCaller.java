package com.shanyangcode.offlinedataservice.controller;

import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.utils.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MessageCaller {
    private final HttpServletRequest request;
    private final StringRedisTemplate redis;

    public long id() {
        String token = request.getHeader("Access-Token");
        var claims = token==null || token.isBlank() ? null : JwtUtil.parse(token);
        if (claims==null || !token.equals(redis.opsForValue().get(CommonConstant.ACCESS_TOKEN_PREFIX+claims.getSubject())))
            throw new BusinessException(ErrorCode.NOT_LOGIN_ERROR);
        return Long.parseLong(claims.getSubject());
    }
}
