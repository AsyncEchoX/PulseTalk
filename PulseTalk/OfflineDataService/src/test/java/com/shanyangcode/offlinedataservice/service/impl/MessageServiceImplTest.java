package com.shanyangcode.offlinedataservice.service.impl;

import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.FormatDateUtil;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 离线消息排序测试：Redis 热数据（"yyyy-MM-dd HH:mm:ss"）与 MySQL 冷数据（毫秒字符串）
 * 混合格式必须按真实时间排序，而非字符串字典序。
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
}
