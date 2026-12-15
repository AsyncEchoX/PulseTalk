package com.shanyangcode.realtimeservice.consumer;

import cn.hutool.json.JSONUtil;
import cn.hutool.json.JSONObject;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.utils.MessageRows;
import com.shanyangcode.realtimeservice.websocket.ChannelManager;
import com.shanyangcode.realtimeservice.websocket.MessagingProtocol;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
@RequiredArgsConstructor
public class CommittedPush {
    private final JdbcTemplate jdbc;

    public void deliver(JSONObject frame) {
        String kind=frame.getStr("event");
        if ("msg.ack".equals(kind) || "msg.rejected".equals(kind)) {
            MessagingProtocol.user(frame.getLong("senderId"),frame);
            return;
        }
        if (!"msg.created".equals(kind) && !"msg.recalled".equals(kind)) return;
        long sid=frame.getLong("sessionId"), id=frame.getLong("messageId"), seq=frame.getLong("seq");
        var rows=jdbc.query(MessageRows.SELECT+" WHERE m.session_id=? AND m.message_id=?",MessageRows::read,sid,id);
        if (rows.isEmpty()) return;
        var msg=rows.get(0);
        var users=jdbc.queryForList("""
                SELECT us.user_id FROM user_session us JOIN `session` s ON us.session_id=s.session_id
                WHERE us.session_id=? AND us.status=0 AND s.status=0
                """,Long.class,sid);
        var update=Map.of("event",kind,"seq",seq,"sessionId",sid,"messageId",id,"message",msg);
        for (Long user : users) {
            if (user.equals(CommonConstant.AI_ID)) continue;
            var channel=ChannelManager.getChannelByUserId(user.toString());
            if (channel==null || !channel.isActive()) continue;
            if (!MessagingProtocol.negotiated(channel)) {
                JSONObject legacy = JSONUtil.parseObj(msg);
                if (Boolean.TRUE.equals(msg.getRecalled())) {
                    legacy.set("body", Map.of("content", "消息已撤回"));
                    legacy.set("type", 0);
                }
                channel.writeAndFlush(new TextWebSocketFrame(legacy.toString()));
                continue;
            }
            if (user.equals(msg.getSenderId()) && msg.getClientMessageId()!=null && "msg.created".equals(kind)) {
                MessagingProtocol.send(channel,Map.of("event","msg.ack","state","PERSISTED","seq",seq,
                        "sessionId",sid,"clientMessageId",msg.getClientMessageId(),"messageId",id));
            }
            MessagingProtocol.send(channel,update);
            if (msg.getQuestionMessageId()!=null) {
                MessagingProtocol.send(channel,Map.of("event","ai.done","sessionId",sid,
                        "runId",msg.getQuestionMessageId(),"answerMessageId",id));
            }
        }
    }
}
