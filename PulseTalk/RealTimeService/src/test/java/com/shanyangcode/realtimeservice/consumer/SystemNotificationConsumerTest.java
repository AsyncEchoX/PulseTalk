package com.shanyangcode.realtimeservice.consumer;

import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.realtimeservice.websocket.ChannelManager;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SystemNotificationConsumerTest {

    @AfterEach
    void cleanup() {
        ChannelManager.removeUserChannel("888");
    }

    @Test
    @SuppressWarnings("unchecked")
    void offlineUserPersistsNotificationWithoutNpe() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        when(kafkaTemplate.send(anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        SystemNotificationConsumer consumer = new SystemNotificationConsumer(kafkaTemplate, mock(StringRedisTemplate.class));

        String json = "{\"messageId\":\"m1\",\"receiverId\":888,\"type\":101}";
        assertDoesNotThrow(() -> consumer.consumeSystemNotification(json));

        verify(kafkaTemplate, times(1))
                .send(eq(CommonConstant.KAFKA_STORE_NOTIFICATION_TOPIC), eq(json));
    }

    @Test
    @SuppressWarnings("unchecked")
    void onlineActiveUserReceivesPushWithoutDuplicateOfflinePersistence() {
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        SystemNotificationConsumer consumer = new SystemNotificationConsumer(kafkaTemplate, mock(StringRedisTemplate.class));

        EmbeddedChannel channel = new EmbeddedChannel();
        ChannelManager.addUserChannel("888", channel);
        try {
            String json = "{\"messageId\":\"m2\",\"receiverId\":888,\"type\":102}";
            consumer.consumeSystemNotification(json);
            channel.runPendingTasks();

            verify(kafkaTemplate, never())
                    .send(eq(CommonConstant.KAFKA_STORE_NOTIFICATION_TOPIC), anyString());
            assertNotNull(channel.readOutbound());
        } finally {
            channel.finishAndReleaseAll();
        }
    }
}
