package com.shanyangcode.offlinedataservice.service.impl;

import com.shanyangcode.common.utils.ImageMessageStorage;
import cn.hutool.core.bean.BeanUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;

import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.exception.ThrowUtils;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.FormatDateUtil;
import com.shanyangcode.offlinedataservice.client.AiServiceClient;
import com.shanyangcode.offlinedataservice.client.UserServiceClient;
import com.shanyangcode.offlinedataservice.mapper.MessageMapper;
import com.shanyangcode.offlinedataservice.model.dto.HistoryMessageRequest;
import com.shanyangcode.offlinedataservice.model.dto.OfflineMessageRequest;
import com.shanyangcode.offlinedataservice.model.dto.SessionSummaryRequest;
import com.shanyangcode.offlinedataservice.model.entity.Message;
import com.shanyangcode.offlinedataservice.service.MessageService;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;


@Service
@Slf4j
public class MessageServiceImpl extends ServiceImpl<MessageMapper, Message>
    implements MessageService{

    private static final int MAX_HISTORY_LIMIT = 100;
    private static final long RECENT_CANAL_LAG_WINDOW_MS = 60_000L;
    private static final int MAX_SUMMARY_HOURS = 168;
    private static final int MAX_SUMMARY_LOG_CHARS = 16_000;

    private static final Comparator<MessageResponse> HISTORY_ORDER = Comparator
            .comparingLong(MessageServiceImpl::historyTimestamp)
            .thenComparing(MessageResponse::getMessageId)
            .reversed();


    @Override
    public void saveMessageToMySQL(MessageRequest messageRequest) {
        if (messageRequest == null || messageRequest.getBody() == null) {
            log.warn("忽略空消息落库请求: {}", messageRequest);
            return;
        }
        Message message = new Message();
        BeanUtil.copyProperties(messageRequest, message);
        MessageBody body = messageRequest.getBody();
        Integer type = messageRequest.getType();
        // 红包消息：将整个 body 序列化为 JSON 存入 content
        if (type != null && type == MessageTypeConstant.RED_PACKET_MESSAGE) {
            message.setContent(JSON.toJSONString(body));
        } else if (type != null && type == MessageTypeConstant.IMAGE_MESSAGE) {
            message.setContent(ImageMessageStorage.encode(body));
        } else {
            message.setContent(body.getContent());
        }
        message.setReplyId(body.getReplyId());
        try {
            ThrowUtils.throwIf(!this.save(message), ErrorCode.SYSTEM_ERROR);
        } catch (DuplicateKeyException e) {
            log.info("消息已存在，幂等跳过落库: messageId={}", messageRequest.getMessageId());
        }
    }


    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private MessageMapper messageMapper;

    @Resource
    private UserServiceClient userServiceClient;


    // ==================== 离线消息查询 ====================

    @Override
    public Map<Long, List<MessageResponse>> getOfflineMessages(OfflineMessageRequest request) {
        Long userId = request.getUserId();
        Long offlineTime = request.getOfflineTime();

        if (userId == null || offlineTime == null) {
            return Collections.emptyMap();
        }

        // 1. 获取用户的所有会话
        List<Long> sessionIds = userServiceClient.getSessionIdsByUserId(userId);
        if (sessionIds == null || sessionIds.isEmpty()) {
            return Collections.emptyMap();
        }

        // 2. 遍历每个会话，获取离线后的消息
        Map<Long, List<MessageResponse>> result = new HashMap<>();
        long hotBoundary = System.currentTimeMillis() - CommonConstant.SEVEN_DAYS_MILLIS;

        for (Long sessionId : sessionIds) {
            List<MessageResponse> messages = getMessagesAfter(sessionId, offlineTime, hotBoundary);
            if (!messages.isEmpty()) {
                result.put(sessionId, messages);
            }
        }

        log.info("用户 {} 离线消息查询完成，共 {} 个会话有新消息", userId, result.size());
        return result;
    }

    @Override
    public void assertSessionMember(Long userId, Long sessionId) {
        if (userId == null || sessionId == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        List<Long> sessionIds = userServiceClient.getSessionIdsByUserId(userId);
        if (sessionIds == null || !sessionIds.contains(sessionId)) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权访问该会话消息");
        }
    }

    /**
     * 获取指定时间之后的消息（离线消息）
     */
    List<MessageResponse> getMessagesAfter(Long sessionId, long afterTime, long hotBoundary) {
        // MySQL DATETIME 精度为秒，向下取整到秒避免同秒离线时间漏掉紧随其后的消息，再按 messageId 去重
        long flooredAfterTime = (afterTime / 1000L) * 1000L;
        Map<Long, MessageResponse> merged = new LinkedHashMap<>();

        if (flooredAfterTime >= hotBoundary) {
            getMessagesFromRedisAfter(sessionId, flooredAfterTime)
                    .forEach(msg -> merged.put(msg.getMessageId(), msg));
            // 同步补查 MySQL，防止 Canal 同步延迟或未启用时丢失离线消息
            getMessagesFromMySQLAfter(sessionId, flooredAfterTime, null)
                    .forEach(msg -> merged.putIfAbsent(msg.getMessageId(), msg));
        } else {
            getMessagesFromRedisAfter(sessionId, hotBoundary)
                    .forEach(msg -> merged.put(msg.getMessageId(), msg));
            getMessagesFromMySQLAfter(sessionId, flooredAfterTime, null)
                    .forEach(msg -> merged.putIfAbsent(msg.getMessageId(), msg));
        }

        List<MessageResponse> result = new ArrayList<>(merged.values());
        // 按时间正序（旧消息在前）。createdTime 存在两种格式：Redis 热数据为
        // "yyyy-MM-dd HH:mm:ss"，MySQL 冷数据为毫秒字符串，不能直接按字符串排序，
        // 必须解析为时间戳后比较，同一时间戳按消息 ID 升序保证稳定。
        result.sort(OFFLINE_ORDER);
        return result;
    }

    static final Comparator<MessageResponse> OFFLINE_ORDER = Comparator
            .comparingLong(MessageServiceImpl::historyTimestamp)
            .thenComparing(MessageResponse::getMessageId);

    /**
     * 从 Redis 获取指定时间之后的消息
     */
    private List<MessageResponse> getMessagesFromRedisAfter(Long sessionId, long afterTime) {
        String key = CommonConstant.SESSION_KEY_REDIS + sessionId;
        Set<String> messageJsonSet = stringRedisTemplate.opsForZSet()
                .rangeByScore(key, afterTime, Double.MAX_VALUE);

        if (messageJsonSet == null || messageJsonSet.isEmpty()) {
            return Collections.emptyList();
        }

        List<MessageResponse> messages = new ArrayList<>();
        for (String json : messageJsonSet) {
            MessageResponse parsed = JSON.parseObject(json, MessageResponse.class);
            if (parsed != null && parsed.getMessageId() != null) {
                messages.add(parsed);
            }
        }
        return messages;
    }


    // ==================== 数据转换 ====================

    private List<MessageResponse> convertToResponses(List<Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return Collections.emptyList();
        }

        List<MessageResponse> responses = new ArrayList<>();
        for (Message msg : messages) {
            MessageResponse response = new MessageResponse();
            response.setMessageId(msg.getMessageId());
            response.setSessionId(msg.getSessionId());
            response.setSenderId(msg.getSenderId());
            response.setType(msg.getType());
            response.setSessionType(msg.getSessionType());
            // MySQL 的 Date 转时间戳字符串，保持和 Redis 数据格式一致
            response.setCreatedTime(msg.getCreatedTime() != null
                    ? String.valueOf(msg.getCreatedTime().getTime())
                    : "0");

            MessageBody body = ImageMessageStorage.decodeMessageBody(msg.getType(), msg.getContent());
            body.setReplyId(msg.getReplyId());
            response.setBody(body);

            responses.add(response);
        }
        return responses;
    }

    /**
     * 从 MySQL 获取指定时间之后的消息（beforeTime 可为 null 表示查到当前最新）
     */
    private List<MessageResponse> getMessagesFromMySQLAfter(Long sessionId, long afterTime, Long beforeTime) {
        QueryWrapper<Message> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("session_id", sessionId)
                .ge("created_time", new Date(afterTime));
        if (beforeTime != null) {
            queryWrapper.lt("created_time", new Date(beforeTime));
        }
        queryWrapper.orderByAsc("created_time", "message_id");

        List<Message> messages = messageMapper.selectList(queryWrapper);
        return convertToResponses(messages);
    }



    @Override
    public List<MessageResponse> getHistoryMessages(HistoryMessageRequest request) {
        if (request == null) {
            return Collections.emptyList();
        }
        Long sessionId = request.getSessionId();
        Long beforeTime = request.getBeforeTime();
        Long beforeMessageId = request.getBeforeMessageId();
        int rawLimit = request.getLimit() != null ? request.getLimit() : CommonConstant.DEFAULT_LIMIT;
        if (sessionId == null || beforeTime == null || beforeTime <= 0 || rawLimit <= 0) {
            return Collections.emptyList();
        }
        int limit = Math.min(rawLimit, MAX_HISTORY_LIMIT);

        long now = System.currentTimeMillis();
        long hotBoundary = now - CommonConstant.SEVEN_DAYS_MILLIS;
        Map<Long, MessageResponse> candidates = new HashMap<>();
        if (beforeTime > hotBoundary) {
            getMessagesFromRedisBefore(sessionId, hotBoundary, beforeTime, beforeMessageId, limit)
                    .forEach(message -> candidates.put(message.getMessageId(), message));
        }
        boolean nearPresent = beforeMessageId == null || beforeTime >= now - RECENT_CANAL_LAG_WINDOW_MS;
        if (candidates.size() < limit || nearPresent) {
            // Redis 可能尚未收到最近的 binlog，以同一游标查库并按消息 ID 去重。
            getMessagesFromMySQLBefore(sessionId, beforeTime, beforeMessageId, limit)
                    .forEach(message -> candidates.putIfAbsent(message.getMessageId(), message));
        }
        return candidates.values().stream().sorted(HISTORY_ORDER).limit(limit).toList();
    }

    private List<MessageResponse> getMessagesFromRedisBefore(Long sessionId, long hotBoundary, long beforeTime,
                                                             Long beforeMessageId, int limit) {
        String key = CommonConstant.SESSION_KEY_REDIS + sessionId;
        ZSetOperations<String, String> messages = stringRedisTemplate.opsForZSet();
        List<MessageResponse> page = new ArrayList<>();
        if (beforeMessageId != null) {
            messagesAtScore(messages, key, beforeTime).stream()
                    .filter(message -> message.getMessageId() < beforeMessageId)
                    .forEach(page::add);
        }

        int remaining = limit - page.size();
        if (remaining <= 0 || beforeTime - 1 <= hotBoundary) {
            return page;
        }
        var rows = messages.reverseRangeByScoreWithScores(key, hotBoundary + 1, beforeTime - 1, 0, remaining);
        if (rows == null || rows.isEmpty()) {
            return page;
        }
        if (rows.size() == remaining) {
            // 同分成员按 JSON 字典序排列。取完整的页尾分数，再按消息 ID 排序和截断。
            double boundaryScore = rows.stream().mapToDouble(ZSetOperations.TypedTuple::getScore).min().orElseThrow();
            rows.stream().filter(row -> row.getScore() > boundaryScore)
                    .map(row -> JSON.parseObject(row.getValue(), MessageResponse.class))
                    .forEach(page::add);
            page.addAll(messagesAtScore(messages, key, boundaryScore));
        } else {
            rows.stream().map(row -> JSON.parseObject(row.getValue(), MessageResponse.class)).forEach(page::add);
        }
        return page;
    }

    private List<MessageResponse> messagesAtScore(ZSetOperations<String, String> messages, String key, double score) {
        Set<String> rows = messages.rangeByScore(key, score, score);
        return rows == null ? List.of() : rows.stream()
                .map(row -> JSON.parseObject(row, MessageResponse.class)).toList();
    }

    private List<MessageResponse> getMessagesFromMySQLBefore(Long sessionId, long beforeTime,
                                                             Long beforeMessageId, int limit) {
        Date cursorTime = new Date(beforeTime);
        QueryWrapper<Message> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("session_id", sessionId);
        if (beforeMessageId == null) {
            queryWrapper.lt("created_time", cursorTime);
        } else {
            queryWrapper.and(older -> older.lt("created_time", cursorTime)
                    .or(tie -> tie.eq("created_time", cursorTime).lt("message_id", beforeMessageId)));
        }
        queryWrapper.orderByDesc("created_time", "message_id").last("LIMIT " + limit);
        return convertToResponses(messageMapper.selectList(queryWrapper));
    }

    private static long historyTimestamp(MessageResponse message) {
        String time = message.getCreatedTime();
        return time.indexOf('-') < 0 ? Long.parseLong(time) : FormatDateUtil.parseDateTimeToMillis(time);
    }


    @Override
    public String getSummary(SessionSummaryRequest sessionSummaryRequest) {
        ThrowUtils.throwIf(sessionSummaryRequest == null || sessionSummaryRequest.getSessionId() == null,
                ErrorCode.PARAMS_ERROR, "会话ID不能为空");
        Integer hours = sessionSummaryRequest.getHours() != null ? sessionSummaryRequest.getHours() : 24;
        ThrowUtils.throwIf(hours <= 0 || hours > MAX_SUMMARY_HOURS,
                ErrorCode.PARAMS_ERROR, "总结时间范围必须为 1~" + MAX_SUMMARY_HOURS + " 小时");
        return historyChatLog(sessionSummaryRequest.getSessionId(), hours);
    }


    @Resource
    private AiServiceClient aiServiceClient;


    public String historyChatLog(Long sessionId, Integer hours) {
        // 获取当前上海时间
        ZoneId shanghai = ZoneId.of("Asia/Shanghai");
        LocalDateTime nowShanghai = LocalDateTime.now(shanghai);
        LocalDateTime threshold = nowShanghai.minusHours(hours);
        // 格式化为 yyyy-MM-dd HH:mm:ss 字符串
        String timeThresholdStr = threshold.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));

        QueryWrapper<Message> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("session_id", sessionId)
                .ge("created_time", timeThresholdStr)
                .orderByAsc("created_time", "message_id")
                .last("LIMIT 500");

        List<Message> messages = this.list(queryWrapper);
        if (messages == null || messages.isEmpty()) {
            return "没有消息";
        }

        Map<Long, String> userNickName = null;
        try {
            userNickName = userServiceClient.getUserNickName(sessionId);
        } catch (Exception e) {
            log.warn("获取会话成员昵称失败, sessionId={}: {}", sessionId, e.getMessage());
        }

        StringBuilder chatLog = new StringBuilder();
        for (Message message : messages) {
            Long senderId = message.getSenderId();
            String senderName = (userNickName != null && userNickName.get(senderId) != null)
                    ? userNickName.get(senderId)
                    : ("用户" + senderId);
            String timeStr = message.getCreatedTime() != null
                    ? FormatDateUtil.formatDate(message.getCreatedTime())
                    : "";
            String lineContent = formatSummaryLine(message);
            String line = "[" + senderName + "] " + timeStr + "：" + lineContent + "\n";
            if (chatLog.length() + line.length() > MAX_SUMMARY_LOG_CHARS) {
                break;
            }
            chatLog.append(line);
        }

        String trimmed = chatLog.toString().trim();
        if (trimmed.isEmpty()) {
            return "没有消息";
        }
        try {
            return aiServiceClient.chatSummary(trimmed);
        } catch (Exception e) {
            log.error("调用会话总结失败, sessionId={}", sessionId, e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "调用会话总结失败");
        }
    }

    private String formatSummaryLine(Message message) {
        Integer type = message.getType();
        MessageBody decoded = ImageMessageStorage.decodeMessageBody(type, message.getContent());
        if (Integer.valueOf(MessageTypeConstant.IMAGE_MESSAGE).equals(type)) {
            return (decoded.getCaption() != null && !decoded.getCaption().isBlank())
                    ? "[图片] " + decoded.getCaption()
                    : "[图片]";
        }
        if (Integer.valueOf(MessageTypeConstant.RED_PACKET_MESSAGE).equals(type)) {
            return (decoded.getRedPacketWrapperText() != null && !decoded.getRedPacketWrapperText().isBlank())
                    ? "[红包] " + decoded.getRedPacketWrapperText()
                    : "[红包]";
        }
        return decoded.getContent() != null ? decoded.getContent() : "";
    }

}
