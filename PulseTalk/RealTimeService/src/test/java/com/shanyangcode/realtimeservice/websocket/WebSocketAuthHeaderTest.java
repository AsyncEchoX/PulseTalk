package com.shanyangcode.realtimeservice.websocket;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;

class WebSocketAuthHeaderTest {

    @Test
    void releasesByteBufWhenAuthFails() {
        EmbeddedChannel channel = new EmbeddedChannel(new WebSocketAuthHeader(mock(StringRedisTemplate.class)));
        DefaultFullHttpRequest request = new DefaultFullHttpRequest(
                HttpVersion.HTTP_1_1,
                HttpMethod.GET,
                "/ws/netty",
                Unpooled.copiedBuffer("payload", StandardCharsets.UTF_8));

        channel.writeInbound(request);

        assertEquals(0, request.refCnt(), "鉴权失败时必须释放 FullHttpRequest 防止堆外内存泄漏");
        assertFalse(channel.isActive());
    }
}
