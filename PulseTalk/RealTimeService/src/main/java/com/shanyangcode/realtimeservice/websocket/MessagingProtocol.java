package com.shanyangcode.realtimeservice.websocket;

import cn.hutool.json.JSONUtil;
import io.netty.channel.Channel;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.util.AttributeKey;
import java.util.Map;

public final class MessagingProtocol {
    private MessagingProtocol() {}
    private static final AttributeKey<Boolean> V2 = AttributeKey.valueOf("pulsetalk.v2");

    public static boolean negotiated(Channel channel) {
        return channel!=null && Boolean.TRUE.equals(channel.attr(V2).get());
    }

    public static void hello(Channel channel) {
        channel.attr(V2).set(true);
        send(channel, Map.of("event","server.hello","version",2));
    }

    public static void send(Channel channel, Object event) {
        if (negotiated(channel) && channel.isActive())
            channel.writeAndFlush(new TextWebSocketFrame(JSONUtil.toJsonStr(event)));
    }

    public static void user(long userId,Object event) {
        send(ChannelManager.getChannelByUserId(Long.toString(userId)),event);
    }
}
