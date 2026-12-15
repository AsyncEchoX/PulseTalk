package com.shanyangcode.realtimeservice.consumer;

import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.constant.SessionTypeConstant;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.realtimeservice.client.AiServiceClient;
import com.shanyangcode.realtimeservice.utils.SnowflakeDynamicUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Date;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ConsumerMessageServiceTest {

    @BeforeAll
    static void initSnowflake() {
        SnowflakeDynamicUtil util = new SnowflakeDynamicUtil();
        ReflectionTestUtils.setField(util, "workerId", 2L);
        ReflectionTestUtils.setField(util, "dataCenterId", 1L);
        util.init();
    }

    @Test
    @SuppressWarnings("unchecked")
    void aiReplyUsesCurrentTimestampInsteadOfRequestTimestamp() {
        ConsumerMessageService service = new ConsumerMessageService();
        AiServiceClient aiClient = mock(AiServiceClient.class);
        KafkaTemplate<String, String> kafkaTemplate = mock(KafkaTemplate.class);
        when(aiClient.chat(any())).thenReturn("这是 AI 回复");
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        ReflectionTestUtils.setField(service, "aiServiceClient", aiClient);
        ReflectionTestUtils.setField(service, "kafkaTemplate", kafkaTemplate);

        MessageRequest req = new MessageRequest();
        req.setMessageId(100L);
        req.setSessionId(200L);
        req.setSenderId(300L);
        req.setType(MessageTypeConstant.TEXT_MESSAGE);
        req.setSessionType(SessionTypeConstant.ROBOT_TYPE);
        req.setCreatedTime(new Date(System.currentTimeMillis() - 60_000L));
        MessageBody body = new MessageBody();
        body.setContent("你好");
        req.setBody(body);

        long beforeCall = System.currentTimeMillis() - 1000L;
        service.aiSignalMessage(req);

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq(CommonConstant.KAFKA_MESSAGE_TOPIC_STORE), eq("200"), jsonCaptor.capture());
        MessageRequest stored = JSONUtil.toBean(jsonCaptor.getValue(), MessageRequest.class);
        assertEquals(CommonConstant.AI_ID, stored.getSenderId());
        assertTrue(stored.getCreatedTime().getTime() >= beforeCall, "AI 回复时间应为回复完成时间而非用户提问时间");
    }
}
