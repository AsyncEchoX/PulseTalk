package com.shanyangcode.realtimeservice.websocket;

import io.netty.channel.Channel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 用户-Channel 映射管理测试，覆盖断线清理与重连竞态
 */
class ChannelManagerTest {

    private static final String USER_ID = "test-user-1";

    @AfterEach
    void tearDown() {
        Channel channel = ChannelManager.getChannelByUserId(USER_ID);
        if (channel != null) {
            ChannelManager.removeUserChannel(USER_ID, channel);
            ChannelManager.removeChannelUser(channel);
        }
    }

    @Test
    void staleChannelCleanupDoesNotRemoveReconnectedMapping() {
        Channel oldChannel = mock(Channel.class);
        Channel newChannel = mock(Channel.class);

        // 首次连接
        ChannelManager.addUserChannel(USER_ID, oldChannel);
        ChannelManager.addChannelUser(USER_ID, oldChannel);
        // 用户用新连接重连，映射被覆盖
        ChannelManager.addUserChannel(USER_ID, newChannel);

        // 旧连接断线清理：不得删除新连接的映射
        assertFalse(ChannelManager.removeUserChannel(USER_ID, oldChannel));
        assertSame(newChannel, ChannelManager.getChannelByUserId(USER_ID),
                "旧 channel 清理不得误删用户重连后的新 channel");

        // 新连接正常断线：映射被移除
        assertTrue(ChannelManager.removeUserChannel(USER_ID, newChannel));
        assertNull(ChannelManager.getChannelByUserId(USER_ID));
    }

    @Test
    void repeatedCleanupIsIdempotent() {
        Channel channel = mock(Channel.class);
        ChannelManager.addUserChannel(USER_ID, channel);
        ChannelManager.addChannelUser(USER_ID, channel);

        assertTrue(ChannelManager.removeUserChannel(USER_ID, channel));
        // channelInactive 与 handlerRemoved 会重复触发清理，第二次不应报错也不应影响他人
        assertFalse(ChannelManager.removeUserChannel(USER_ID, channel));
        ChannelManager.removeChannelUser(channel);
        assertNull(ChannelManager.getUserIdByChannel(channel));
    }
}
