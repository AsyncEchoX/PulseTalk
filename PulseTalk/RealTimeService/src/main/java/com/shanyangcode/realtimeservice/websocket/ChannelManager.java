package com.shanyangcode.realtimeservice.websocket;

import io.netty.channel.Channel;

import java.util.concurrent.ConcurrentHashMap;

public class ChannelManager {

    private static final ConcurrentHashMap<String, Channel> USER_CHANNEL_MAP = new ConcurrentHashMap<String, Channel>();

    private static final ConcurrentHashMap<Channel, String> CHANNEL_USER_MAP = new ConcurrentHashMap<Channel, String>();

    public static void addUserChannel(String userId, Channel channel) {
        USER_CHANNEL_MAP.put(userId, channel);
    }

    public static Channel putUserChannel(String userId, Channel channel) {
        return USER_CHANNEL_MAP.put(userId, channel);
    }

    public static void addChannelUser(String userId, Channel channel) {
        CHANNEL_USER_MAP.put(channel, userId);
    }

    public static void removeChannelUser(Channel channel) {
        CHANNEL_USER_MAP.remove(channel);
    }

    public static void removeUserChannel(String userId) {
        USER_CHANNEL_MAP.remove(userId);
    }

    /**
     * 仅当当前映射仍指向该 channel 时才删除。
     * 防止旧连接断线清理时误删用户新连接的映射。
     *
     * @return true 表示本次调用实际移除了映射
     */
    public static boolean removeUserChannel(String userId, Channel channel) {
        return USER_CHANNEL_MAP.remove(userId, channel);
    }

    public static Channel getChannelByUserId(String userId) {
        return USER_CHANNEL_MAP.get(userId);
    }

    public static String getUserIdByChannel(Channel channel) {
        return CHANNEL_USER_MAP.get(channel);
    }

}