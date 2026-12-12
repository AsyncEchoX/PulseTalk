package com.shanyangcode.offlinedataservice.client;

import com.shanyangcode.common.model.vo.MessageResponse;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Canal 同步异常场景测试：Redis 写入失败必须抛出异常，
 * 由外层 rollback + 重试，而不是吞掉异常后正常 ack 导致热数据永久丢失。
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
}
