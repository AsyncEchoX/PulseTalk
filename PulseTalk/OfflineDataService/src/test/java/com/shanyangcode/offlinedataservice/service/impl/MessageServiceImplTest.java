package com.shanyangcode.offlinedataservice.service.impl;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.constant.MessageTypeConstant;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.FormatDateUtil;
import com.shanyangcode.offlinedataservice.client.AiServiceClient;
import com.shanyangcode.offlinedataservice.client.UserServiceClient;
import com.shanyangcode.offlinedataservice.mapper.MessageMapper;
import com.shanyangcode.offlinedataservice.model.dto.HistoryMessageRequest;
import com.shanyangcode.offlinedataservice.model.dto.SessionSummaryRequest;
import com.shanyangcode.offlinedataservice.model.entity.Message;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 离线消息与历史查询核心回归测试
 */
class MessageServiceImplTest {

    private MessageResponse message(long id, String createdTime) {
        MessageResponse response = new MessageResponse();
        response.setMessageId(id);
        response.setCreatedTime(createdTime);
        return response;
    }

    @Test
    void mixedTimeFormatsSortByRealTimestamp() {
        // 冷数据（MySQL，毫秒字符串）：09:00；热数据（Redis，日期字符串）：10:00
        long coldMillis = FormatDateUtil.parseDateTimeToMillis("2026-12-09 09:00:00");
        MessageResponse hot = message(2L, "2026-12-09 10:00:00");
        MessageResponse cold = message(1L, String.valueOf(coldMillis));

        List<MessageResponse> messages = new ArrayList<>(List.of(hot, cold));
        messages.sort(MessageServiceImpl.OFFLINE_ORDER);

        // 字典序排序会把 "2026-..." 排在 "173..." 之前，导致热数据错误地排在冷数据前面
        assertEquals(1L, messages.get(0).getMessageId(), "较早的冷数据必须排在前面");
        assertEquals(2L, messages.get(1).getMessageId());
    }

    @Test
    void sameTimestampSortsByMessageIdAscending() {
        long millis = FormatDateUtil.parseDateTimeToMillis("2026-12-09 09:00:00");
        MessageResponse later = message(20L, String.valueOf(millis));
        MessageResponse earlier = message(10L, "2026-12-09 09:00:00");

        List<MessageResponse> messages = new ArrayList<>(List.of(later, earlier));
        messages.sort(MessageServiceImpl.OFFLINE_ORDER);

        assertEquals(10L, messages.get(0).getMessageId(), "同一时间戳按消息 ID 升序保证稳定顺序");
        assertEquals(20L, messages.get(1).getMessageId());
    }

    @Test
    void multipleColdAndHotMessagesKeepGlobalOrder() {
        MessageResponse cold1 = message(1L, String.valueOf(FormatDateUtil.parseDateTimeToMillis("2026-12-08 08:00:00")));
        MessageResponse cold2 = message(2L, String.valueOf(FormatDateUtil.parseDateTimeToMillis("2026-12-08 09:00:00")));
        MessageResponse hot1 = message(3L, "2026-12-09 08:00:00");
        MessageResponse hot2 = message(4L, "2026-12-09 09:00:00");

        List<MessageResponse> messages = new ArrayList<>(List.of(hot2, cold2, hot1, cold1));
        messages.sort(MessageServiceImpl.OFFLINE_ORDER);

        assertEquals(List.of(1L, 2L, 3L, 4L),
                messages.stream().map(MessageResponse::getMessageId).toList());
    }

    @Test
    @SuppressWarnings("unchecked")
    void historyLimitIsClampedAndMergesMysqlOnCanalLag() {
        MessageServiceImpl service = new MessageServiceImpl();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        MessageMapper mapper = mock(MessageMapper.class);
        when(redis.opsForZSet()).thenReturn(zset);
        when(zset.reverseRangeByScoreWithScores(anyString(), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(Set.of());
        when(mapper.selectList(any())).thenReturn(List.of());

        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);
        ReflectionTestUtils.setField(service, "messageMapper", mapper);

        HistoryMessageRequest req = new HistoryMessageRequest();
        req.setSessionId(100L);
        req.setBeforeTime(System.currentTimeMillis());
        req.setLimit(Integer.MAX_VALUE);

        service.getHistoryMessages(req);

        verify(zset).reverseRangeByScoreWithScores(anyString(), anyDouble(), anyDouble(), eq(0L), eq(100L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void offlineMessagesFloorSecondAndDeduplicateRedisAndMysqlWithRedPacketDecode() {
        MessageServiceImpl service = new MessageServiceImpl();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ZSetOperations<String, String> zset = mock(ZSetOperations.class);
        MessageMapper mapper = mock(MessageMapper.class);
        when(redis.opsForZSet()).thenReturn(zset);

        long baseSec = (System.currentTimeMillis() / 1000L - 10) * 1000L;
        MessageResponse redisMsg = message(1L, FormatDateUtil.formatDate(new Date(baseSec)));
        MessageBody rb = new MessageBody();
        rb.setRedPacketId("777");
        rb.setRedPacketWrapperText("发财");
        redisMsg.setBody(rb);
        redisMsg.setType(MessageTypeConstant.RED_PACKET_MESSAGE);

        when(zset.rangeByScore(anyString(), eq((double) baseSec), eq(Double.MAX_VALUE)))
                .thenReturn(Set.of(JSON.toJSONString(redisMsg)));

        Message mysqlDup = new Message();
        mysqlDup.setMessageId(1L);
        mysqlDup.setSessionId(100L);
        mysqlDup.setSenderId(10L);
        mysqlDup.setType(MessageTypeConstant.RED_PACKET_MESSAGE);
        mysqlDup.setContent("{\"redPacketId\":\"777\",\"redPacketWrapperText\":\"发财\"}");
        mysqlDup.setCreatedTime(new Date(baseSec));

        Message mysqlFresh = new Message();
        mysqlFresh.setMessageId(2L);
        mysqlFresh.setSessionId(100L);
        mysqlFresh.setSenderId(10L);
        mysqlFresh.setType(MessageTypeConstant.RED_PACKET_MESSAGE);
        mysqlFresh.setContent("{\"redPacketId\":\"888\",\"redPacketWrapperText\":\"新红包\"}");
        mysqlFresh.setCreatedTime(new Date(baseSec + 2000L));

        when(mapper.selectList(any())).thenReturn(List.of(mysqlDup, mysqlFresh));

        ReflectionTestUtils.setField(service, "stringRedisTemplate", redis);
        ReflectionTestUtils.setField(service, "messageMapper", mapper);

        List<MessageResponse> res = service.getMessagesAfter(100L, baseSec + 350L, baseSec - 600_000L);
        assertEquals(List.of(1L, 2L), res.stream().map(MessageResponse::getMessageId).toList());
        assertEquals("888", res.get(1).getBody().getRedPacketId());
        assertEquals("新红包", res.get(1).getBody().getRedPacketWrapperText());
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptySummaryReturnsNoMessagesWithoutCallingAiAndAssertsMembership() {
        MessageServiceImpl service = spy(new MessageServiceImpl());
        AiServiceClient aiClient = mock(AiServiceClient.class);
        UserServiceClient userClient = mock(UserServiceClient.class);
        ReflectionTestUtils.setField(service, "aiServiceClient", aiClient);
        ReflectionTestUtils.setField(service, "userServiceClient", userClient);

        doReturn(List.of()).when(service).list(any(Wrapper.class));

        SessionSummaryRequest req = new SessionSummaryRequest();
        req.setSessionId(100L);
        req.setHours(24);
        assertEquals("没有消息", service.getSummary(req));
        verifyNoInteractions(aiClient);

        when(userClient.getSessionIdsByUserId(1L)).thenReturn(List.of(999L));
        BusinessException ex = assertThrows(BusinessException.class, () -> service.assertSessionMember(1L, 100L));
        assertEquals(ErrorCode.NO_AUTH_ERROR.getCode(), ex.getCode());
    }
}
