package com.shanyangcode.realtimeservice.consumer;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.constant.SessionTypeConstant;
import com.shanyangcode.common.model.dto.ChatRequest;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.FormatDateUtil;
import com.shanyangcode.realtimeservice.client.AiServiceClient;
import com.shanyangcode.realtimeservice.client.UserServiceClient;
import com.shanyangcode.realtimeservice.utils.SnowflakeDynamicUtil;
import com.shanyangcode.realtimeservice.websocket.ChannelManager;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;


@Service
@Slf4j
public class ConsumerMessageService {


    @Resource
    private UserServiceClient userServiceClient;


    @Resource
    private AiServiceClient aiServiceClient;

    @Resource
    private CommittedPush committedPush;

    @Resource
    private AiImageReader aiImageReader;

    @Resource
    private KafkaTemplate<String, String> kafkaTemplate;

    private final ExecutorService aiExecutor = new ThreadPoolExecutor(
            4, 16, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(200),
            r -> {
                Thread t = new Thread(r, "ai-push-worker");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    @PreDestroy
    public void shutdownExecutor() {
        aiExecutor.shutdown();
    }



    @KafkaListener(topics = "push-topic", groupId = "pulse-talk-push-group-0",
            concurrency = "${messaging.push-concurrency:3}")
    public void consume(String message) {
        var frame = JSONUtil.parseObj(message);
        if (frame!=null && frame.containsKey("event")) {
            committedPush.deliver(frame);
            return;
        }
        MessageRequest messageRequest = JSONUtil.toBean(message, MessageRequest.class);
        if (messageRequest == null || messageRequest.getSessionType() == null) {
            return;
        }
        Integer sessionType = messageRequest.getSessionType();
        if (Objects.equals(sessionType, SessionTypeConstant.SIGNAL_TYPE)) {
            signalMessage(messageRequest);
        } else if (Objects.equals(sessionType, SessionTypeConstant.GROUP_TYPE)) {
            groupMessage(messageRequest);
        } else if (Objects.equals(sessionType, SessionTypeConstant.ROBOT_TYPE)) {
            aiExecutor.execute(() -> {
                try {
                    aiSignalMessage(messageRequest);
                } catch (Exception e) {
                    log.error("异步处理 AI 消息异常, messageId={}", messageRequest.getMessageId(), e);
                }
            });
        }
    }


    public void aiSignalMessage(MessageRequest messageRequest) {
        if (messageRequest == null || messageRequest.getSenderId() == null) {
            return;
        }
        String answer;
        try {
            answer = askAssistant(messageRequest);
        } catch (UnauthorizedImageAccessException e) {
            log.warn("拒绝未授权 AI 图片请求, messageId={}, senderId={}",
                    messageRequest.getMessageId(), messageRequest.getSenderId());
            return;
        }

        Date replyTime = new Date();
        long replyMessageId = SnowflakeDynamicUtil.nextId();

        MessageResponse messageResponse = createMessageResponse(messageRequest);
        messageResponse.setMessageId(replyMessageId);
        messageResponse.setCreatedTime(FormatDateUtil.formatDate(replyTime));
        MessageBody reply = new MessageBody();
        reply.setContent(answer);
        messageResponse.setType(MessageTypeConstant.TEXT_MESSAGE);
        messageResponse.setBody(reply);
        messageResponse.setSenderId(CommonConstant.AI_ID);

        pushMessageToUser(messageResponse, messageRequest.getSenderId());
        MessageRequest storedReply = new MessageRequest();
        BeanUtil.copyProperties(messageRequest, storedReply);
        storedReply.setMessageId(replyMessageId);
        storedReply.setCreatedTime(replyTime);
        storedReply.setSenderId(CommonConstant.AI_ID);
        storedReply.setReceiverId(messageRequest.getSenderId());
        storedReply.setBody(reply);
        storedReply.setType(MessageTypeConstant.TEXT_MESSAGE);

        String sessionKey = messageRequest.getSessionId() != null ? messageRequest.getSessionId().toString() : null;
        kafkaTemplate.send(CommonConstant.KAFKA_MESSAGE_TOPIC_STORE, sessionKey, JSONUtil.toJsonStr(storedReply)).whenComplete((success, failure) -> {
            if (failure != null) {
                log.error("AI 回复落库 Kafka 投递失败: {}", failure.getMessage());
            } else {
                log.debug("AI 回复落库 Kafka 投递成功, offset: {}", success.getRecordMetadata().offset());
            }
        });
    }



    private String askAssistant(MessageRequest request) {
        boolean image = Integer.valueOf(MessageTypeConstant.IMAGE_MESSAGE).equals(request.getType());
        if (request.getBody() == null) {
            return image ? "图片读取失败，请确认图片不超过 10 MB，重新上传后再试。" : "AI 暂时无法回答，请稍后重试。";
        }
        ChatRequest input = new ChatRequest();
        input.setSessionId(request.getSessionId());
        input.setUserId(request.getSenderId());
        if (image) {
            try {
                input.setImage(aiImageReader.read(request));
                input.setPrompt(request.getBody().getCaption());
            } catch (IllegalArgumentException e) {
                if ("无权读取图片".equals(e.getMessage())) {
                    throw new UnauthorizedImageAccessException();
                }
                log.warn("AI 图片读取失败，消息 {}，原因 {}", request.getMessageId(), e.getClass().getSimpleName());
                return "图片读取失败，请确认图片不超过 10 MB，重新上传后再试。";
            } catch (Exception e) {
                log.warn("AI 图片读取失败，消息 {}，原因 {}", request.getMessageId(), e.getClass().getSimpleName());
                return "图片读取失败，请确认图片不超过 10 MB，重新上传后再试。";
            }
        } else {
            input.setPrompt(request.getBody().getContent());
        }
        try {
            String answer = aiServiceClient.chat(input);
            if (answer != null && !answer.isBlank()) return answer;
        } catch (Exception e) {
            log.warn("AI 请求失败，消息 {}，原因 {}", request.getMessageId(), e.getClass().getSimpleName());
        }
        return image ? "图片分析失败，请检查图片格式或稍后重试。" : "AI 暂时无法回答，请稍后重试。";
    }

    private static final class UnauthorizedImageAccessException extends RuntimeException {}

    public void signalMessage(MessageRequest messageRequest) {
        MessageResponse messageResponse = createMessageResponse(messageRequest);
        pushMessageToUser(messageResponse, messageRequest.getSenderId());
        pushMessageToUser(messageResponse, messageRequest.getReceiverId());
        log.info(messageRequest.getSenderId() + " " + messageRequest.getReceiverId());

    }

    public void groupMessage(MessageRequest messageRequest) {
        List<Long> receiveUserIds = userServiceClient.getUserIdBySessionId(messageRequest.getSessionId());
        if (receiveUserIds == null || receiveUserIds.isEmpty()) {
            return;
        }
        MessageResponse messageResponse = createMessageResponse(messageRequest);
        for (Long receiveUserId : receiveUserIds) {
            pushMessageToUser(messageResponse, receiveUserId);
        }
    }

    public MessageResponse createMessageResponse(MessageRequest messageRequest) {
        MessageResponse messageResponse = new MessageResponse();
        BeanUtil.copyProperties(messageRequest, messageResponse);
        Date createdTime = messageRequest.getCreatedTime() != null ? messageRequest.getCreatedTime() : new Date();
        messageResponse.setCreatedTime(FormatDateUtil.formatDate(createdTime));
        return messageResponse;
    }

    public void pushMessageToUser(MessageResponse messageResponse, Long receiverId) {
        if (receiverId == null) {
            return;
        }
        Channel channel = ChannelManager.getChannelByUserId(receiverId.toString());
        if (channel != null && channel.isActive()) {
            TextWebSocketFrame frame = new TextWebSocketFrame(JSONUtil.toJsonStr(messageResponse));
            channel.writeAndFlush(frame).addListener((ChannelFutureListener) future -> {
                if (future.isSuccess()) {
                    log.debug("消息发送成功: {}", messageResponse.getMessageId());
                } else {
                    log.info("消息发送失败: {}", future.cause() != null ? future.cause().getMessage() : "未知错误");
                }
            });
        } else {
            log.debug("channel 不存在或已关闭, receiverId={}", receiverId);
        }
    }

}
