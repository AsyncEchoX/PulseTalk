package com.shanyangcode.offlinedataservice.service;

import cn.hutool.crypto.digest.DigestUtil;
import com.alibaba.fastjson2.JSON;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.model.dto.MessageBody;
import com.shanyangcode.common.model.dto.MessageRequest;
import com.shanyangcode.common.utils.ImageMessageStorage;
import com.shanyangcode.common.utils.MessageRows;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.util.*;

import static com.shanyangcode.offlinedataservice.service.MessageAccess.check;

/** Serializes writes for a single conversation. A sequence number is only visible after commit. */
@Service
@RequiredArgsConstructor
public class MessageJournal {
    private final JdbcTemplate jdbc;
    private final MessageAccess access;

    @Value("${minio.url:${MINIO_URL:http://127.0.0.1:19000}}")
    private String mediaEndpoint;

    public record Receipt(long messageId, long seq, boolean duplicate) {}

    public static byte[] fingerprint(MessageRequest req) {
        var b = req.getBody();
        String content = JSON.toJSONString(Arrays.asList(req.getSessionType(), req.getReceiverId(),
                req.getType(), b.getContent(), b.getCaption(), b.getReplyId(), b.getImageContextMessageId()));
        if (req.getForwardSourceId()!=null) content = "forward:" + req.getForwardSourceId() + ":" + content;
        return DigestUtil.sha256(content);
    }

    private long lock(long sid) {
        var seqs = jdbc.queryForList("SELECT last_event_seq FROM `session` WHERE session_id=? AND status=0 FOR UPDATE",
                Long.class, sid);
        check(!seqs.isEmpty(),"会话不存在");
        return seqs.get(0);
    }

    private void event(long sid, long seq, long id, String kind, boolean legacy) {
        jdbc.update("UPDATE `session` SET last_event_seq=? WHERE session_id=?", seq, sid);
        jdbc.update("""
                INSERT INTO message_event(session_id, seq, message_id, kind, published_at)
                VALUES(?,?,?,?,IF(?,NOW(3),NULL))
                """, sid, seq, id, kind, legacy);
    }

    @Transactional
    public Receipt store(MessageRequest req) {
        check(req.getSenderId()!=null && req.getSessionId()!=null && req.getMessageId()!=null &&
                req.getType()!=null && req.getBody()!=null && req.getSessionType()!=null, "消息字段不完整");
        long sid = req.getSessionId(), sender = req.getSenderId(), id = req.getMessageId();
        long seq = lock(sid)+1;
        boolean legacy = !Integer.valueOf(2).equals(req.getProtocolVersion());
        boolean answer = !legacy && req.getQuestionMessageId()!=null;
        String key = legacy ? null : req.getClientMessageId();
        byte[] hash = legacy ? null : fingerprint(req);
        if (!legacy) {
            check(key!=null && key.matches("[A-Za-z0-9._:-]{1,96}"), "无效的请求编号");
            if (answer) {
                check(sender==CommonConstant.AI_ID && req.getSessionType()==2 && req.getType()==0, "无效的 AI 回答");
            } else {
                Long peer = access.checkSend(sender,sid,req.getSessionType());
                check(peer==null || peer.equals(req.getReceiverId()),"接收者与会话不匹配");
            }
            var existing = jdbc.query("""
                    SELECT m.message_id, m.request_hash, e.seq FROM message m
                    LEFT JOIN message_event e ON e.message_id=m.message_id AND e.kind='msg.created'
                    WHERE m.sender_id=? AND m.session_id=? AND m.client_message_id=? FOR UPDATE
                    """, (r,i)-> {
                check(Arrays.equals(hash, r.getBytes("request_hash")), "IDEMPOTENCY_CONFLICT");
                return new Receipt(r.getLong("message_id"), r.getLong("seq"), true);
            }, sender, sid, key);
            if (!existing.isEmpty()) return existing.get(0);
        } else if (!jdbc.queryForList("SELECT message_id FROM message WHERE message_id=? AND session_id=? AND sender_id=?",
                Long.class,id,sid,sender).isEmpty()) return new Receipt(id,0,true);

        MessageBody body = req.getBody();
        Long context = body.getImageContextMessageId();
        if (!legacy && !answer) {
            if (req.getType()==1) {
                check(ImageMessageStorage.ownedObject(mediaEndpoint,body.getContent(),sender)!=null, "图片引用无效");
            }
            if (body.getReplyId()!=null) {
                var original = access.require(sender,sid,body.getReplyId());
                check(original.getType()!=3, "无法引用该消息");
            }
            if (context!=null) {
                check(req.getSessionType()==2 && req.getType()==0, "只能在助手中追问图片");
                var image = access.require(sender,sid,context);
                check(image.getSenderId()==sender && image.getType()==1, "原图片已不可用，请重新上传");
            }
        }
        if (answer) {
            int finished = jdbc.update("""
                    UPDATE ai_run SET state='DONE',answer_message_id=?,lease_until=NULL
                     WHERE question_message_id=? AND session_id=? AND attempt=? AND state='RUNNING'
                    """,id,req.getQuestionMessageId(),sid,req.getAttempt());
            if (finished!=1) return null; // stopped, expired or superseded
        }
        String stored = switch(req.getType()) {
            case 1 -> ImageMessageStorage.encode(body);
            case 3 -> JSON.toJSONString(body);
            default -> body.getContent();
        };
        check(stored!=null && !stored.isBlank() && stored.getBytes(StandardCharsets.UTF_8).length<=65535,
                "消息为空或过长");
        Timestamp created = new Timestamp(legacy && req.getCreatedTime()!=null ?
                req.getCreatedTime().getTime() : System.currentTimeMillis());
        created.setNanos(0);
        jdbc.update("""
                INSERT INTO message(message_id,session_id,sender_id,type,content,reply_id,session_type,
                                    created_time,client_message_id,request_hash,image_context_id)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)
                """,id,sid,sender,req.getType(),stored,body.getReplyId(),req.getSessionType(),created,key,hash,context);
        jdbc.update("INSERT INTO message_search(message_id,session_id,created_time,type,search_text) VALUES(?,?,?,?,?)",
                id,sid,created,req.getType(),MessageRows.searchable(req.getType(),stored));
        if (!legacy && req.getSessionType()==2 && !answer) {
            Long image = req.getType()==1 ? req.getMessageId() : context;
            jdbc.update("INSERT INTO ai_run(question_message_id,session_id,user_id,image_message_id) VALUES(?,?,?,?)",
                    id,sid,sender,image);
        }
        event(sid,seq,id,"msg.created",legacy);
        return new Receipt(id,seq,false);
    }

    @Transactional
    public void recall(long user, long sid, long id) {
        long seq = lock(sid)+1;
        check(access.member(user,sid)!=2, "无法撤回已提交给助手的内容");
        int changed = jdbc.update("""
            UPDATE message SET recalled_at=NOW(3),content=NULL
            WHERE message_id=? AND session_id=? AND sender_id=? AND type IN (0,1,2)
              AND recalled_at IS NULL AND created_time>=DATE_SUB(NOW(), INTERVAL 2 MINUTE)
            """,id,sid,user);
        if (changed==0) {
            check(!jdbc.queryForList("""
                    SELECT message_id FROM message WHERE message_id=? AND session_id=?
                    AND sender_id=? AND recalled_at IS NOT NULL
                    """,Long.class,id,sid,user).isEmpty(), "仅支持撤回本人两分钟内发送的普通消息");
            return;
        }
        jdbc.update("DELETE FROM message_search WHERE message_id=?",id);
        jdbc.update("DELETE FROM message_favorite WHERE message_id=?",id);
        event(sid,seq,id,"msg.recalled",false);
    }
}
