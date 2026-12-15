package com.shanyangcode.offlinedataservice.consumer;

import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.model.dto.MessageRequest;

import com.alibaba.fastjson2.JSON;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.offlinedataservice.service.MessageJournal;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.HashMap;

@Service
@RequiredArgsConstructor
public class ConsumerOfflineService {
    private final MessageJournal journal;
    private final KafkaTemplate<String,String> kafka;

    // A conversation is the Kafka key, so independent partitions can commit in parallel.
    @KafkaListener(topics = "store-topic", groupId = "pulse-talk-store-group",
            concurrency = "${messaging.store-concurrency:3}")
    public void consume(String message) {
        MessageRequest req = JSONUtil.toBean(message, MessageRequest.class);
        var frame = new HashMap<String,Object>();
        try {
            var receipt = journal.store(req);
            if (receipt==null || !receipt.duplicate() || req.getQuestionMessageId()!=null ||
                    !Integer.valueOf(2).equals(req.getProtocolVersion())) return;
            frame.put("event","msg.ack");
            frame.put("messageId",receipt.messageId());
            frame.put("seq",receipt.seq());
            frame.put("state","PERSISTED");
        } catch (BusinessException rejected) {
            if (!Integer.valueOf(2).equals(req.getProtocolVersion())) return;
            frame.put("event","msg.rejected");
            frame.put("reason",rejected.getMessage());
            frame.put("retryable",false);
        }
        frame.put("sessionId",req.getSessionId());
        frame.put("senderId",req.getSenderId());
        frame.put("clientMessageId",req.getClientMessageId());
        kafka.send(CommonConstant.KAFKA_MESSAGE_TOPIC_PUSH,req.getSessionId().toString(),JSON.toJSONString(frame)).join();
    }
}
