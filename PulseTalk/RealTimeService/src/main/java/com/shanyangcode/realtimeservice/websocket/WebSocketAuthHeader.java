package com.shanyangcode.realtimeservice.websocket;


import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.utils.JwtUtil;
import io.jsonwebtoken.Claims;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.redis.core.StringRedisTemplate;


@Slf4j
@RequiredArgsConstructor
public class WebSocketAuthHeader extends ChannelInboundHandlerAdapter {

    public static final AttributeKey<String> USER_ID_ATTR = AttributeKey.valueOf("wsUserId");
    private static final String PROTOCOL_AUTH_PREFIX = "auth.";
    private static final String SUBPROTOCOL_NAME = "pulsetalk";

    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg)  {
        if (msg instanceof FullHttpRequest request){
            String authHeader = request.headers().get("Authorization");
            if (StringUtils.isBlank(authHeader)) {
                String protocols = request.headers().get(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL);
                if (StringUtils.isNotBlank(protocols)) {
                    for (String part : protocols.split(",")) {
                        String trimmed = part.trim();
                        if (trimmed.startsWith(PROTOCOL_AUTH_PREFIX)) {
                            authHeader = trimmed.substring(PROTOCOL_AUTH_PREFIX.length()).trim();
                            break;
                        }
                    }
                    // Strip token from Sec-WebSocket-Protocol so handshake only negotiates "pulsetalk"
                    if (StringUtils.isNotBlank(authHeader)) {
                        request.headers().set(HttpHeaderNames.SEC_WEBSOCKET_PROTOCOL, SUBPROTOCOL_NAME);
                    }
                }
            }
            if (authHeader == null || authHeader.isEmpty()) {
                ReferenceCountUtil.release(msg);
                ctx.close();
                return;
            }
            try {
                Claims claims = JwtUtil.parse(authHeader);
                if (claims == null) {
                    ReferenceCountUtil.release(msg);
                    ctx.close();
                    return;
                }

                String userId = claims.getSubject();
                if (userId == null || userId.isEmpty()) {
                    ReferenceCountUtil.release(msg);
                    ctx.close();
                    return;
                }

                String storedToken = stringRedisTemplate.opsForValue().get(CommonConstant.ACCESS_TOKEN_PREFIX + userId);
                if (StringUtils.isEmpty(storedToken) || !authHeader.equals(storedToken)) {
                    ReferenceCountUtil.release(msg);
                    ctx.close();
                    return;
                }

                // 暂存鉴权通过的用户 ID，待 WebSocket 握手正式完成后再绑定到 ChannelManager
                ctx.channel().attr(USER_ID_ATTR).set(userId);

                ctx.fireChannelRead(msg);
            } catch (Exception e) {
                log.warn("WebSocket 握手鉴权失败: {}", e.getMessage());
                ReferenceCountUtil.release(msg);
                ctx.close();
            }

        } else {
            ctx.fireChannelRead(msg);
        }
    }
}