package com.shanyangcode.offlinedataservice.controller;

import com.shanyangcode.common.common.*;
import com.shanyangcode.common.exception.BusinessException;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.common.utils.MessageRows;
import com.shanyangcode.offlinedataservice.service.MessageAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static com.shanyangcode.offlinedataservice.service.MessageAccess.check;

@RestController
@RequestMapping("/api/message")
@RequiredArgsConstructor
public class MessageSearchController {
    private final MessageCaller caller;
    private final MessageAccess access;
    private final JdbcTemplate jdbc;

    public record Search(Long sessionId, String keyword, List<Integer> types, OffsetDateTime from,
                         OffsetDateTime toExclusive, String cursor, Integer limit) {}
    public record Page(List<MessageResponse> items,String nextCursor, boolean hasMore) {}
    public record Anchor(long sessionId,long messageId,Integer before,Integer after) {}
    public record Window(List<MessageResponse> items,boolean hasBefore,boolean hasAfter) {}

    static int limit(Integer n, int fallback) {
        return n==null ? fallback : Math.min(50,Math.max(0,n));
    }

    private static void cursor(String cursor, String field, StringBuilder sql, List<Object> args) {
        if (cursor==null || cursor.isBlank()) return;
        try {
            String[] parts=cursor.split(":", -1);
            if (parts.length!=2) throw new IllegalArgumentException();
            Timestamp ts=new Timestamp(Long.parseLong(parts[0]));
            long id=Long.parseLong(parts[1]);
            sql.append(" AND (").append(field).append("<? OR (").append(field).append("=? AND m.message_id<?))");
            args.addAll(List.of(ts,ts,id));
        } catch (RuntimeException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR,"无效的分页位置");
        }
    }

    @PostMapping("/search")
    public BaseResponse<Page> search(@RequestBody Search request) {
        long user=caller.id();
        String word=Objects.toString(request.keyword(),"").strip();
        check(word.length()<=120,"搜索词最多 120 个字符");
        List<Object> args=new ArrayList<>();
        args.add(user);
        StringBuilder sql=new StringBuilder(MessageRows.SELECT+MessageAccess.VISIBLE+"""
                JOIN message_search x ON m.message_id=x.message_id AND x.session_id=m.session_id
                WHERE m.recalled_at IS NULL
                """);
        if (request.sessionId()!=null) {
            access.member(user,request.sessionId());
            sql.append(" AND m.session_id=?");
            args.add(request.sessionId());
        }
        if (request.types()!=null && !request.types().isEmpty()) {
            check(request.types().size()<=4 && request.types().stream().allMatch(t->t!=null && t>=0 && t<=3),
                    "无效的消息类型");
            sql.append(" AND m.type IN (").append(String.join(",",Collections.nCopies(request.types().size(),"?"))).append(")");
            args.addAll(request.types());
        }
        Instant start=request.from()==null?null:request.from().toInstant();
        Instant end=request.toExclusive()==null?null:request.toExclusive().toInstant();
        if (!word.isEmpty()) {
            if (word.codePointCount(0,word.length())<2) {
                check(request.sessionId()!=null,"单字搜索请先选择一个会话");
                if (end==null) end=Instant.now().plusSeconds(1);
                if (start==null) start=end.minus(Duration.ofDays(31));
                check(Duration.between(start,end).compareTo(Duration.ofDays(31))<=0,"单字搜索请选择 31 天内的日期");
            }
            // Route a Chinese phrase through the bigram index. Check literal containment too,
            // including escaped punctuation/stopwords without exposing boolean operators.
            var han=java.util.regex.Pattern.compile("[\\p{IsHan}]{2,}").matcher(word);
            if (han.find()) {
                sql.append(" AND MATCH(x.search_text) AGAINST (? IN BOOLEAN MODE)");
                args.add(han.group());
            }
            sql.append(" AND INSTR(x.search_text,?)>0");
            args.add(word);
        }
        check(start==null || end==null || start.isBefore(end),"结束日期需晚于开始日期");
        if (start!=null) { sql.append(" AND m.created_time>=?"); args.add(Timestamp.from(start)); }
        if (end!=null) { sql.append(" AND m.created_time<?"); args.add(Timestamp.from(end)); }
        cursor(request.cursor(),"m.created_time",sql,args);
        int limit=Math.max(1,limit(request.limit(),20));
        args.add(limit+1);
        var rows=jdbc.query(sql+" ORDER BY m.created_time DESC,m.message_id DESC LIMIT ?",MessageRows::read,args.toArray());
        return ResultUtils.success(page(rows,limit,null));
    }

    private static Page page(List<MessageResponse> rows,int limit,List<Long> times) {
        boolean more=rows.size()>limit;
        if (more) rows.remove(limit);
        String next=null;
        if (more) {
            var last=rows.get(limit-1);
            next=(times==null?last.getCreatedTime():times.get(limit-1))+":"+last.getMessageId();
        }
        return new Page(rows,next,more);
    }

    @PostMapping("/context")
    @Transactional(readOnly=true)
    public BaseResponse<Window> context(@RequestBody Anchor request) {
        int before=limit(request.before(),15), after=limit(request.after(),15);
        // A one-sided page can start from a placeholder. Direct jumps still require a live message.
        var target=(before==0 || after==0) ? access.anchor(caller.id(),request.sessionId(),request.messageId())
                : access.require(caller.id(),request.sessionId(),request.messageId());
        var prev=neighbors(target,before,true);
        var next=neighbors(target,after,false);
        boolean hasBefore=prev.size()>before,hasAfter=next.size()>after;
        if (hasBefore) prev.remove(before);
        if (hasAfter) next.remove(after);
        Collections.reverse(prev);
        prev.add(target);
        prev.addAll(next);
        return ResultUtils.success(new Window(prev,hasBefore,hasAfter));
    }

    private List<MessageResponse> neighbors(MessageResponse target,int limit,boolean earlier) {
        Timestamp time=new Timestamp(Long.parseLong(target.getCreatedTime()));
        String op=earlier?"<":">", order=earlier?" DESC":" ASC";
        return jdbc.query(MessageRows.SELECT+" WHERE m.session_id=? AND (m.created_time"+op+
                "? OR (m.created_time=? AND m.message_id"+op+"?)) ORDER BY m.created_time"+order+",m.message_id"+
                order+" LIMIT ?", MessageRows::read,target.getSessionId(),time,time,target.getMessageId(),limit+1);
    }

    @GetMapping("/favorites")
    public BaseResponse<Page> favorites(@RequestParam(value="cursor",required=false) String cursor) {
        List<Object> args=new ArrayList<>();
        args.add(caller.id());
        StringBuilder sql=new StringBuilder(MessageRows.SELECT_FAVORITE
                +MessageAccess.VISIBLE+"""
                JOIN message_favorite f ON m.message_id=f.message_id AND us.user_id=f.user_id
                WHERE m.recalled_at IS NULL
                """);
        cursor(cursor,"f.created_at",sql,args);
        List<Long> times = new ArrayList<>();
        var rows=jdbc.query(sql+" ORDER BY f.created_at DESC,m.message_id DESC LIMIT 21",(r,i)->{
            times.add(r.getTimestamp("saved_at").getTime());
            return MessageRows.read(r,i);
        },args.toArray());
        return ResultUtils.success(page(rows,20,times));
    }

    @GetMapping("/favorites/{id}")
    public BaseResponse<Boolean> isFavorite(@PathVariable("id") long id) {
        var rows=jdbc.queryForList("SELECT m.message_id FROM message m "+MessageAccess.VISIBLE+
                " JOIN message_favorite f ON m.message_id=f.message_id AND f.user_id=us.user_id " +
                " WHERE m.message_id=? AND m.recalled_at IS NULL",Long.class,caller.id(),id);
        return ResultUtils.success(!rows.isEmpty());
    }

    @PutMapping("/favorites/{id}")
    @Transactional
    public BaseResponse<Boolean> favorite(@PathVariable("id") long id) {
        long user=caller.id();
        var visible=jdbc.queryForList("SELECT m.message_id FROM message m "+MessageAccess.VISIBLE+
                " WHERE m.message_id=? AND m.type IN (0,1,2) AND m.recalled_at IS NULL FOR SHARE",Long.class,user,id);
        check(!visible.isEmpty(),"这条消息已不可用");
        jdbc.update("INSERT INTO message_favorite(user_id,message_id) VALUES(?,?) ON DUPLICATE KEY UPDATE message_id=VALUES(message_id)",user,id);
        return ResultUtils.success(true);
    }

    @DeleteMapping("/favorites/{id}")
    public BaseResponse<Boolean> unfavorite(@PathVariable("id") long id) {
        jdbc.update("DELETE FROM message_favorite WHERE user_id=? AND message_id=?",caller.id(),id);
        return ResultUtils.success(true);
    }
}
