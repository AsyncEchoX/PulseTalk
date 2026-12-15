package com.shanyangcode.realtimeservice.websocket;

import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.constant.SessionTypeConstant;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.common.utils.ImageMessageStorage;
import com.shanyangcode.realtimeservice.constant.WebSocketConstant;
import com.shanyangcode.realtimeservice.utils.SnowflakeDynamicUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import io.netty.handler.timeout.IdleStateEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.Date;
import java.util.Map;

import cn.hutool.json.JSONObject;
import java.util.Objects;


@Slf4j
public class WebSocketHandel extends SimpleChannelInboundHandler<TextWebSocketFrame> {


    private final KafkaTemplate<String, String> kafkaTemplate;


    private final StringRedisTemplate stringRedisTemplate;


    private final JdbcTemplate jdbcTemplate;
    private final String mediaEndpoint;

    public WebSocketHandel(KafkaTemplate<String, String> kafkaTemplate, StringRedisTemplate stringRedisTemplate) {
        this(kafkaTemplate, stringRedisTemplate, null, null);
    }

    public WebSocketHandel(KafkaTemplate<String, String> kafkaTemplate,
                           StringRedisTemplate stringRedisTemplate,
                           JdbcTemplate jdbcTemplate, String mediaEndpoint) {
        this.mediaEndpoint = mediaEndpoint;
        this.kafkaTemplate = kafkaTemplate;
        this.stringRedisTemplate = stringRedisTemplate;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext channelHandlerContext, TextWebSocketFrame textWebSocketFrame) {
        Channel channel = channelHandlerContext.channel();
        String msg = textWebSocketFrame.text();

        try {
            if (WebSocketConstant.HEARTBEAT_PING.equals(msg)) {
                // 心跳响应
                if (channel.isActive()) {
                    log.debug("Received heartbeat ping from {}", channel.id());
                    channel.writeAndFlush(new TextWebSocketFrame(WebSocketConstant.HEARTBEAT_PONG));
                }
            } else {
                // 业务消息
                if (channel.isActive()) {
                    sendMessageKafka(msg, channel);
                } else {
                    log.warn("Channel {} inactive, skip message", channel.id());
                }
            }

        } catch (Exception e) {
            log.error("Error handling message from {} ({})", channel.id(), e.getClass().getSimpleName());
            clearChannel(channel);
            channelHandlerContext.close();
        }
    }


    @Override
    public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
        if (evt instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
            Channel channel = ctx.channel();
            String userId = channel.attr(WebSocketAuthHeader.USER_ID_ATTR).get();
            if (userId != null) {
                Channel oldChannel = ChannelManager.putUserChannel(userId, channel);
                ChannelManager.addChannelUser(userId, channel);
                if (oldChannel != null && oldChannel != channel && oldChannel.isActive()) {
                    ChannelManager.removeChannelUser(oldChannel);
                    oldChannel.close();
                }
            }
        } else if (evt instanceof IdleStateEvent event) {
            switch (event.state()) {
                case READER_IDLE:
                    log.warn("读空闲超时，关闭连接: {}", ctx.channel().id());
                    clearChannel(ctx.channel());
                    ctx.close();
                    break;
                case WRITER_IDLE:
                    log.debug("写空闲超时: {}", ctx.channel().id());
                    break;
                case ALL_IDLE:
                    log.debug("读写空闲超时: {}", ctx.channel().id());
                    break;
            }
        }
        super.userEventTriggered(ctx, evt);
    }


    public void sendMessageKafka(String message, Channel channel) {
        if (message == null || message.isBlank()) {
            return;
        }
        MessageRequest messageRequest;
        try {
            JSONObject frame = JSONUtil.parseObj(message);
            if (frame == null) return;
            if ("client.hello".equals(frame.getStr("event")) && Integer.valueOf(2).equals(frame.getInt("version"))) {
                MessagingProtocol.hello(channel);
                return;
            }
            if ("ai.cancel".equals(frame.getStr("event")) && MessagingProtocol.negotiated(channel)) {
                String uid = ChannelManager.getUserIdByChannel(channel);
                if (uid!=null && jdbcTemplate!=null) {
                    long id = frame.getLong("runId");
                    int attempt = frame.getInt("attempt");
                    int count=jdbcTemplate.update("UPDATE ai_run SET state='CANCELLED',lease_until=NULL WHERE user_id=? AND question_message_id=? AND attempt=? AND state IN ('QUEUED','RUNNING')",
                            uid,id,attempt);
                    if (count==1) stringRedisTemplate.opsForValue().set("ai:stop:"+id+":"+attempt,"1",java.time.Duration.ofMinutes(5));
                    if (count==1) MessagingProtocol.send(channel,Map.of("event","ai.cancelled","runId",id,"attempt",attempt,
                            "sessionId",frame.getStr("sessionId")));
                }
                return;
            }
            messageRequest = frame.toBean(MessageRequest.class);
            messageRequest.setQuestionMessageId(null);
            messageRequest.setForwardSourceId(null);
            messageRequest.setAttempt(null);
            messageRequest.setProtocolVersion(MessagingProtocol.negotiated(channel) ? 2 : null);
        } catch (Exception e) {
            log.warn("WebSocket 消息 JSON 解析失败 ({})", e.getClass().getSimpleName());
            return;
        }
        // 发送者以通过鉴权的通道为准，不能由客户端指定用户。
        String userId = ChannelManager.getUserIdByChannel(channel);
        if (userId == null) {
            return;
        }
        boolean reliable = MessagingProtocol.negotiated(channel);
        if (reliable && (messageRequest.getClientMessageId()==null ||
                !messageRequest.getClientMessageId().matches("[A-Za-z0-9._:-]{1,96}"))) {
            reject(channel,messageRequest,"请求编号无效",false);
            return;
        }
        if (messageRequest.getSessionId() == null
                || messageRequest.getSessionType() == null || messageRequest.getType() == null
                || messageRequest.getBody() == null) {
            log.warn("WebSocket 消息缺少必填字段, userId={}", userId);
            reject(channel,messageRequest,"消息类型或参数无效",false);
            return;
        }

        int msgType = messageRequest.getType();
        if (msgType != MessageTypeConstant.TEXT_MESSAGE
                && msgType != MessageTypeConstant.IMAGE_MESSAGE
                && msgType != MessageTypeConstant.EMOJI_MESSAGE) {
            log.warn("拒绝不允许通过 WebSocket 发送的消息类型: userId={}, type={}", userId, msgType);
            reject(channel,messageRequest,"消息类型或参数无效",false);
            return;
        }

        int sessionType = messageRequest.getSessionType();
        Long senderId = Long.valueOf(userId);
        Long sessionId = messageRequest.getSessionId();
        Long receiverId = messageRequest.getReceiverId();
        if (sessionType == SessionTypeConstant.SIGNAL_TYPE) {
            if (receiverId == null || Objects.equals(senderId, receiverId)) {
                log.warn("拒绝非法单聊接收者: senderId={}, receiverId={}", senderId, receiverId);
                reject(channel,messageRequest,"消息类型或参数无效",false);
                return;
            }
        } else if (sessionType == SessionTypeConstant.GROUP_TYPE) {
            if (receiverId != null) {
                log.warn("拒绝带 receiverId 的群聊消息: senderId={}, sessionId={}", senderId, sessionId);
                reject(channel,messageRequest,"消息类型或参数无效",false);
                return;
            }
        } else if (sessionType != SessionTypeConstant.ROBOT_TYPE) {
            log.warn("拒绝未知会话类型: senderId={}, sessionType={}", senderId, sessionType);
            reject(channel,messageRequest,"消息类型或参数无效",false);
            return;
        }

        if (!isAuthorizedSessionMessage(senderId, sessionId, sessionType, receiverId)) {
            reject(channel,messageRequest,"无法发送，请检查会话或好友关系",false);
            return;
        }

        String content=messageRequest.getBody().getContent();
        if (content==null || content.isBlank() || (msgType==MessageTypeConstant.IMAGE_MESSAGE &&
                ImageMessageStorage.ownedObject(mediaEndpoint,content,senderId)==null)) {
            reject(channel,messageRequest,"消息内容或图片引用无效",false);
            return;
        }
        messageRequest.setSenderId(senderId);
        messageRequest.setMessageId(SnowflakeDynamicUtil.nextId());
        messageRequest.setCreatedTime(new Date());

        String payloadJson = JSONUtil.toJsonStr(messageRequest);
        String sessionKey = sessionId.toString();

        // 消息存储, 存储只存储一次，避免重复消费
        kafkaTemplate.send(CommonConstant.KAFKA_MESSAGE_TOPIC_STORE, sessionKey, payloadJson).whenComplete((success, failure) -> {
            if (failure != null) {
                reject(channel,messageRequest,"暂未确认，请稍后重试",true);
                log.error("消息落库 Kafka 投递失败: sessionId={}, messageId={}, err={}",
                        sessionId, messageRequest.getMessageId(), failure.getMessage());
            } else {
                log.debug("消息落库 Kafka 投递成功, offset: {}", success.getRecordMetadata().offset());
            }
        });

        // V2 consumers publish a durable event only after the message transaction commits.
        if (reliable) return;
        // Legacy clients expect the old push format.
        kafkaTemplate.send(CommonConstant.KAFKA_MESSAGE_TOPIC_PUSH, sessionKey, payloadJson).whenComplete((success, failure) -> {
            if (failure != null) {
                log.error("消息推送 Kafka 投递失败: sessionId={}, messageId={}, err={}",
                        sessionId, messageRequest.getMessageId(), failure.getMessage());
            } else {
                log.debug("消息推送 Kafka 投递成功, offset: {}", success.getRecordMetadata().offset());
            }
        });
    }

    private void reject(Channel channel,MessageRequest req,String reason,boolean retryable) {
        MessagingProtocol.send(channel,Map.of("event","msg.rejected","reason",reason,
                "retryable",retryable,"sessionId",String.valueOf(req.getSessionId()),
                "clientMessageId",Objects.toString(req.getClientMessageId(),"")));
    }

    private boolean isAuthorizedSessionMessage(Long senderId, Long sessionId, int sessionType, Long receiverId) {
        if (jdbcTemplate == null) {
            return true;
        }
        Boolean isMember = jdbcTemplate.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM user_session u JOIN `session` s ON s.session_id = u.session_id " +
                        "WHERE u.session_id = ? AND u.user_id = ? AND u.status = 0 AND s.status = 0 AND s.type = ?)",
                Boolean.class, sessionId, senderId, sessionType);
        if (!Boolean.TRUE.equals(isMember)) {
            log.warn("拒绝未授权会话消息: senderId={}, sessionId={}, sessionType={}", senderId, sessionId, sessionType);
            return false;
        }
        if (sessionType == SessionTypeConstant.SIGNAL_TYPE) {
            Boolean peerInSession = jdbcTemplate.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM user_session WHERE session_id = ? AND user_id = ? AND status = 0)",
                    Boolean.class, sessionId, receiverId);
            if (!Boolean.TRUE.equals(peerInSession)) {
                log.warn("拒绝跨会话单聊消息: senderId={}, receiverId={}, sessionId={}", senderId, receiverId, sessionId);
                return false;
            }
            Integer senderToReceiverStatus = jdbcTemplate.queryForList(
                    "SELECT status FROM friend WHERE user_id = ? AND friend_id = ?",
                    Integer.class, senderId, receiverId).stream().findFirst().orElse(null);
            Integer receiverToSenderStatus = jdbcTemplate.queryForList(
                    "SELECT status FROM friend WHERE user_id = ? AND friend_id = ?",
                    Integer.class, receiverId, senderId).stream().findFirst().orElse(null);
            if (senderToReceiverStatus == null || senderToReceiverStatus == 2
                    || (receiverToSenderStatus != null && receiverToSenderStatus == 1)) {
                log.warn("拒绝非好友或被拉黑单聊消息: senderId={}, receiverId={}", senderId, receiverId);
                return false;
            }
        }
        return true;
    }


    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.error("Exception caught in channel pipeline", cause);
        ctx.close();
    }


    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        super.channelActive(ctx);

        System.out.println("channel active");
    }


    @Override
    public void channelInactive(ChannelHandlerContext ctx) throws Exception {
        // 连接关闭（含异常断线）时可靠清理映射，避免残留已关闭 channel 导致推送静默失败
        clearChannel(ctx.channel());
        super.channelInactive(ctx);
    }

    @Override
    public void handlerAdded(ChannelHandlerContext ctx) throws Exception {
        super.handlerAdded(ctx);
        System.out.println("handler added");
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
        clearChannel(ctx.channel());
        super.handlerRemoved(ctx);
        System.out.println("handler removed");
    }


    public void clearChannel(Channel channel) {
        if (channel == null) {
            return;
        }
        String userId = ChannelManager.getUserIdByChannel(channel);
        try {
            if (userId != null) {
                // 条件删除：旧连接清理时若用户已用新连接重连，不得误删新映射、误记离线时间
                boolean removed = ChannelManager.removeUserChannel(userId, channel);
                if (removed) {
                    saveOfflineTime(userId);
                }
            }
        } catch (Exception e) {
            log.error("clearChannel failed for channel: {}, userId: {}", channel.id(), userId, e);
        } finally {
            ChannelManager.removeChannelUser(channel);
            if (channel.isActive()) {
                channel.close();
            }
        }
    }


    private void saveOfflineTime(String userId) {
        String key = CommonConstant.OFFLINE_KEY_REDIS + userId;
        String timestamp = String.valueOf(System.currentTimeMillis());
        stringRedisTemplate.opsForValue().set(key, timestamp);
        log.debug("记录用户离线时间: userId={}, timestamp={}", userId, timestamp);
    }

}
