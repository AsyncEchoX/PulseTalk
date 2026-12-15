package com.shanyangcode.realtimeservice.websocket;

import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.realtimeservice.utils.SnowflakeDynamicUtil;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WebSocketHandelTest {

    @BeforeAll
    static void initSnowflake() {
        SnowflakeDynamicUtil util = new SnowflakeDynamicUtil();
        ReflectionTestUtils.setField(util, "workerId", 2L);
        ReflectionTestUtils.setField(util, "dataCenterId", 1L);
        util.init();
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsForgedRedPacketAndSystemNotificationTypes() {
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        WebSocketHandel handler = new WebSocketHandel(kafka, mock(StringRedisTemplate.class));
        EmbeddedChannel channel = new EmbeddedChannel();
        ChannelManager.addChannelUser("1001", channel);
        try {
            handler.sendMessageKafka("{\"sessionId\":10,\"sessionType\":0,\"receiverId\":1002,\"type\":3,\"body\":{\"content\":\"fake\"}}", channel);
            handler.sendMessageKafka("{\"sessionId\":10,\"sessionType\":0,\"receiverId\":1002,\"type\":101,\"body\":{\"content\":\"fake\"}}", channel);
            handler.sendMessageKafka("{\"sessionType\":0,\"receiverId\":1002,\"type\":0,\"body\":{\"content\":\"no-session\"}}", channel);

            verifyNoInteractions(kafka);

            handler.sendMessageKafka("{\"sessionId\":10,\"sessionType\":0,\"receiverId\":1002,\"type\":0,\"body\":{\"content\":\"hi\"}}", channel);
            verify(kafka, times(1)).send(eq(CommonConstant.KAFKA_MESSAGE_TOPIC_STORE), eq("10"), anyString());
            verify(kafka, times(1)).send(eq(CommonConstant.KAFKA_MESSAGE_TOPIC_PUSH), eq("10"), anyString());
        } finally {
            ChannelManager.removeChannelUser(channel);
            channel.finishAndReleaseAll();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void clearChannelRemovesChannelUserMappingEvenIfRedisFails() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        doThrow(new DataAccessResourceFailureException("redis down")).when(ops).set(anyString(), anyString());

        WebSocketHandel handler = new WebSocketHandel(mock(KafkaTemplate.class), redis);
        EmbeddedChannel channel = new EmbeddedChannel();
        ChannelManager.addUserChannel("2002", channel);
        ChannelManager.addChannelUser("2002", channel);

        handler.clearChannel(channel);

        assertNull(ChannelManager.getChannelByUserId("2002"));
        assertNull(ChannelManager.getUserIdByChannel(channel));
    }
}
