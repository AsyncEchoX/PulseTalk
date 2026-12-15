package com.shanyangcode.offlinedataservice.controller;

import com.shanyangcode.common.common.BaseResponse;
import com.shanyangcode.common.common.ResultUtils;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.MessageRows;
import com.shanyangcode.offlinedataservice.service.MessageAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import static com.shanyangcode.offlinedataservice.service.MessageAccess.check;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/message")
public class SyncController {
    private final MessageCaller caller;
    private final JdbcTemplate jdbc;

    public record Ticket(long sessionId, String clientMessageId) {}
    public record ReceiptBatch(List<Ticket> items) {}
    public record Receipt(long sessionId, String clientMessageId, String state, MessageResponse message) {}

    @PostMapping("/receipts")
    public BaseResponse<List<Receipt>> receipts(@RequestBody ReceiptBatch batch) {
        long user = caller.id();
        check(batch.items()!=null && batch.items().size()<=50,"一次最多确认 50 条消息");
        List<Receipt> result = new ArrayList<>();
        for (var item : batch.items()) {
            check(item!=null && item.clientMessageId()!=null, "请求编号为空");
            var rows = jdbc.query(MessageRows.SELECT+MessageAccess.VISIBLE+"""
                    WHERE m.session_id=? AND m.sender_id=? AND m.client_message_id=?
                    """, MessageRows::read,user,item.sessionId,user,item.clientMessageId);
            result.add(new Receipt(item.sessionId,item.clientMessageId,rows.isEmpty()?"UNKNOWN":"PERSISTED",
                    rows.isEmpty()?null:rows.get(0)));
        }
        return ResultUtils.success(result);
    }

    public record Cursor(long sessionId, Long afterSeq, Boolean includeRecent) {}
    public record Batch(List<Cursor> cursors, Integer limit) {}
    public record Event(long seq, String event, MessageResponse message) {}
    public record Delta(long sessionId, String status, long nextSeq, long highWatermark,
                        boolean hasMore, List<Event> events, List<MessageResponse> snapshot) {}

    @PostMapping("/sync")
    @Transactional(readOnly = true)
    public BaseResponse<List<Delta>> sync(@RequestBody Batch batch) {
        long user = caller.id();
        check(batch.cursors()!=null && batch.cursors().size()<=50, "一次最多同步 50 个会话");
        int limit = Math.min(100,Math.max(1,batch.limit()==null?100:batch.limit()));
        Map<Long,Long> marks = new HashMap<>();
        jdbc.query("""
                SELECT s.session_id,s.last_event_seq FROM `session` s JOIN user_session u ON u.session_id=s.session_id
                WHERE u.user_id=? AND u.status=0 AND s.status=0
                """, r->{marks.put(r.getLong(1),r.getLong(2));}, user);
        List<Delta> result = new ArrayList<>();
        for (Cursor cursor : batch.cursors()) {
            check(cursor!=null,"无效游标");
            long sid=cursor.sessionId;
            Long high=marks.get(sid);
            if (high==null) {
                result.add(new Delta(sid,"REMOVED",0,0,false,List.of(),List.of()));
                continue;
            }
            Long after=cursor.afterSeq;
            if (after==null) {
                // The initial preview and its high-water mark belong to the same database snapshot.
                var recent = jdbc.query(MessageRows.SELECT+"""
                        WHERE m.session_id=? ORDER BY m.created_time DESC,m.message_id DESC LIMIT ?
                        """,MessageRows::read,sid,Boolean.TRUE.equals(cursor.includeRecent) ? 30 : 1);
                result.add(new Delta(sid,"BASELINE",high,high,false,List.of(),recent));
                continue;
            }
            if (after.equals(high)) {
                result.add(new Delta(sid,"OK",high,high,false,List.of(),List.of()));
                continue;
            }
            var events = jdbc.query(MessageRows.SELECT_EVENT+"""
                    JOIN message_event e ON m.message_id=e.message_id AND m.session_id=e.session_id
                    WHERE e.session_id=? AND e.seq>? AND e.seq<=? ORDER BY e.seq LIMIT ?
                    """,(r,i)->new Event(r.getLong("seq"),r.getString("kind"),MessageRows.read(r,i)),sid,after,high,limit);
            long next=after;
            for (var event : events) {
                if (event.seq()!=next+1) break;
                next++;
            }
            if (events.isEmpty() || next!=events.get(events.size()-1).seq()) {
                var snapshot=jdbc.query(MessageRows.SELECT+"""
                        WHERE m.session_id=? ORDER BY m.created_time DESC,m.message_id DESC LIMIT 30
                        """,MessageRows::read,sid);
                result.add(new Delta(sid,"RESET",high,high,false,List.of(),snapshot));
            } else {
                result.add(new Delta(sid,"OK",next,high,next<high,events,List.of()));
            }
        }
        return ResultUtils.success(result);
    }
}
