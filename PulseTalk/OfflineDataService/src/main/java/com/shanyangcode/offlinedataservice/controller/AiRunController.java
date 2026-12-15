package com.shanyangcode.offlinedataservice.controller;

import com.alibaba.fastjson2.JSON;
import com.shanyangcode.common.common.*;
import com.shanyangcode.common.model.vo.MessageResponse;
import com.shanyangcode.offlinedataservice.service.MessageAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import static com.shanyangcode.offlinedataservice.service.MessageAccess.check;

@RestController
@RequestMapping("/api/message/ai")
@RequiredArgsConstructor
public class AiRunController {
    private final MessageCaller caller;
    private final MessageAccess access;
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;

    public record Request(long sessionId, Long questionMessageId, Integer attempt) {}
    public record Run(long runId, long sessionId, String state, int attempt, String code,
                      Long answerMessageId, String text, int part, MessageResponse answer) {}

    @PostMapping("/status")
    public BaseResponse<List<Run>> status(@RequestBody Request req) {
        long uid=caller.id();
        check(access.member(uid,req.sessionId)==2,"请选择助手会话");
        String sql="""
                SELECT question_message_id,state,attempt,error_code,answer_message_id
                FROM ai_run WHERE session_id=? AND user_id=? AND
                """;
        boolean specific=req.questionMessageId!=null;
        var rows=jdbc.query(sql+(specific?" question_message_id=?":
                """
                (state IN ('QUEUED','RUNNING') OR
                  (state IN ('FAILED','CANCELLED') AND updated_at>=NOW()-INTERVAL 1 DAY))
                ORDER BY (state IN ('QUEUED','RUNNING')) DESC, created_at DESC LIMIT 20
                """),
                (r,i)->new Run(r.getLong(1),req.sessionId,r.getString(2),r.getInt(3),r.getString(4),
                r.getObject(5,Long.class),"",0,null), specific?new Object[]{req.sessionId,uid,req.questionMessageId}:
                        new Object[]{req.sessionId,uid});
        return ResultUtils.success(rows.stream().map(run->{
            String partial="RUNNING".equals(run.state)?redis.opsForValue().get("ai:partial:"+run.runId+":"+run.attempt):null;
            var snapshot=partial==null?null:JSON.parseObject(partial);
            return new Run(run.runId,run.sessionId,run.state,run.attempt,run.code,run.answerMessageId,
                    snapshot==null?"":snapshot.getString("text"),snapshot==null?0:snapshot.getIntValue("part"),
                    run.answerMessageId==null?null:access.require(uid,req.sessionId,run.answerMessageId));
        }).toList());
    }

    @PostMapping("/cancel")
    public BaseResponse<Boolean> cancel(@RequestBody Request req) {
        long uid=caller.id();
        check(access.member(uid,req.sessionId)==2,"请选择助手会话");
        boolean changed=jdbc.update("""
                UPDATE ai_run SET state='CANCELLED',lease_until=NULL WHERE user_id=? AND session_id=?
                AND question_message_id=? AND attempt=? AND state IN ('QUEUED','RUNNING')
                """,uid,req.sessionId,req.questionMessageId,req.attempt)==1;
        if (changed) redis.opsForValue().set("ai:stop:"+req.questionMessageId+":"+req.attempt,
                "1",Duration.ofMinutes(5));
        return ResultUtils.success(changed);
    }

    @PostMapping("/retry")
    public BaseResponse<Boolean> retry(@RequestBody Request req) {
        long uid=caller.id();
        check(access.member(uid,req.sessionId)==2,"请选择助手会话");
        return ResultUtils.success(jdbc.update("""
                UPDATE ai_run SET attempt=attempt+1,state='QUEUED',error_code=NULL,lease_until=NULL
                WHERE question_message_id=? AND session_id=? AND user_id=? AND attempt=?
                AND state IN ('CANCELLED','FAILED') AND answer_message_id IS NULL
                """,req.questionMessageId,req.sessionId,uid,req.attempt)==1);
    }
}
