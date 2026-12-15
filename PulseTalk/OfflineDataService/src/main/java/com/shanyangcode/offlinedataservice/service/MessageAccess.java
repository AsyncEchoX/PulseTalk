package com.shanyangcode.offlinedataservice.service;

import com.shanyangcode.common.common.ErrorCode;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.MessageRows;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class MessageAccess {
    private final JdbcTemplate jdbc;

    public static final String VISIBLE = """
            JOIN user_session us ON us.session_id=m.session_id AND us.user_id=? AND us.status=0
            JOIN `session` s ON s.session_id=m.session_id AND s.status=0
            """;

    public static void check(boolean ok, String detail) {
        if (!ok) throw new BusinessException(ErrorCode.PARAMS_ERROR, detail);
    }

    public int member(Long user, Long session) {
        List<Integer> types = jdbc.queryForList("""
                SELECT s.type FROM user_session u JOIN `session` s ON u.session_id=s.session_id
                WHERE u.user_id=? AND s.session_id=? AND u.status=0 AND s.status=0
                """, Integer.class, user, session);
        if (types.isEmpty()) throw new BusinessException(ErrorCode.FORBIDDEN_ERROR, "会话已失效或你已退出该会话");
        return types.get(0);
    }

    public Long checkSend(long user, long session, int type) {
        check(member(user,session) == type, "会话类型不匹配");
        if (type != 0) return null;
        List<Long> peers = jdbc.queryForList("""
                SELECT u.user_id FROM user_session u
                JOIN friend f ON f.user_id=? AND f.friend_id=u.user_id AND f.status<>2
                LEFT JOIN friend back ON back.user_id=u.user_id AND back.friend_id=?
                WHERE u.session_id=? AND u.status=0 AND u.user_id<>? AND (back.status IS NULL OR back.status<>1)
                """, Long.class, user, user, session, user);
        check(peers.size()==1, "无法发送，请检查好友关系");
        return peers.get(0);
    }

    public MessageResponse require(long user, long session, long id) {
        var row = anchor(user,session,id);
        check(!Boolean.TRUE.equals(row.getRecalled()),"原消息已撤回");
        return row;
    }

    /** A recalled placeholder can still serve as the boundary of a context page. */
    public MessageResponse anchor(long user, long session, long id) {
        return jdbc.query(MessageRows.SELECT + VISIBLE +
                " WHERE m.session_id=? AND m.message_id=?", MessageRows::read,
                user, session, id).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND_ERROR, "原消息不可用"));
    }

    /** Keep the cache's pagination order, but never return an outdated quote or a recalled body. */
    public List<MessageResponse> refresh(long user, List<MessageResponse> page) {
        if (page.isEmpty()) return List.of();
        List<MessageResponse> result = new ArrayList<>();
        for (int start=0; start<page.size(); start+=500) {
            var batch = page.subList(start, Math.min(page.size(), start+500));
            List<Object> args = new ArrayList<>();
            args.add(user);
            batch.forEach(m -> args.add(m.getMessageId()));
            String slots = String.join(",", Collections.nCopies(batch.size(), "?"));
            var current = jdbc.query(MessageRows.SELECT + VISIBLE + " WHERE m.message_id IN (" + slots + ")",
                            MessageRows::read, args.toArray()).stream()
                    .collect(Collectors.toMap(MessageResponse::getMessageId, Function.identity()));
            for (var cached : batch) {
                var fresh = current.get(cached.getMessageId());
                if (fresh != null && Objects.equals(fresh.getSessionId(), cached.getSessionId())) result.add(fresh);
            }
        }
        return result;
    }
}
