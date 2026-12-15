package com.shanyangcode.offlinedataservice.client;

import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.model.vo.MessageResponse;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Canal 同步异常与表名/消息解码测试
 */
class CanalClientTest {

    @Test
    void redisFailurePropagatesForRetry() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        when(template.executePipelined(any(SessionCallback.class)))
                .thenThrow(new DataAccessResourceFailureException("redis connection refused"));

        CanalClient canalClient = new CanalClient(null, template);
        MessageResponse message = new MessageResponse();
        message.setSessionId(100L);
        message.setMessageId(200L);
        message.setCreatedTime("2026-12-09 10:00:00");

        assertThrows(RuntimeException.class, () -> canalClient.storeMessageToRedis(message),
                "Redis 写入失败必须向上抛出以触发 canal 回滚重试");
    }

    @Test
    void tableMatchIsCaseInsensitiveAndRedPacketBodyIsDecoded() {
        assertTrue(CanalClient.isMonitoredTable("PulseTalk", "message"));
        assertTrue(CanalClient.isMonitoredTable("pulsetalk", "MESSAGE"));
        assertFalse(CanalClient.isMonitoredTable("PulseTalk", "user"));

        CanalClient canalClient = new CanalClient(null, mock(StringRedisTemplate.class));
        MessageResponse res = canalClient.buildMessageFromMap(Map.of(
                "session_id", "1",
                "sender_id", "2",
                "message_id", "3",
                "type", String.valueOf(MessageTypeConstant.RED_PACKET_MESSAGE),
                "session_type", "0",
                "created_time", "2026-12-09 10:00:00",
                "content", "{\"redPacketId\":\"999\",\"redPacketWrapperText\":\"大吉大利\"}",
                "reply_id", ""
        ));
        assertEquals("999", res.getBody().getRedPacketId());
        assertEquals("大吉大利", res.getBody().getRedPacketWrapperText());
    }
}
