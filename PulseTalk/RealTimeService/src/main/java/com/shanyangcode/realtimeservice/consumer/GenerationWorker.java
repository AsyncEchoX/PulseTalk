package com.shanyangcode.realtimeservice.consumer;

import cn.hutool.json.JSONUtil;
import com.shanyangcode.common.constant.CommonConstant;
import com.shanyangcode.common.model.dto.*;
import com.shanyangcode.common.utils.ImageMessageStorage;
import com.shanyangcode.realtimeservice.client.AiServiceClient;
import com.shanyangcode.realtimeservice.utils.SnowflakeDynamicUtil;
import com.shanyangcode.realtimeservice.websocket.MessagingProtocol;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

@Component
@RequiredArgsConstructor
@Slf4j
public class GenerationWorker {
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final AiServiceClient client;
    private final AiImageReader images;
    private final KafkaTemplate<String,String> kafka;
    private final ExecutorService workers=Executors.newFixedThreadPool(4);
    private final Semaphore available=new Semaphore(4);

    record Job(long id,long session,long user,Long image,int attempt,String question) {
        Map<String,Object> event(String type) {
            Map<String,Object> frame=new HashMap<>();
            frame.put("event",type);
            frame.put("runId",id);
            frame.put("questionMessageId",id);
            frame.put("attempt",attempt);
            frame.put("sessionId",session);
            return frame;
        }
    }

    @PreDestroy
    void stop() { workers.shutdownNow(); }

    @Scheduled(fixedDelay=300)
    public void poll() {
        if (available.availablePermits()==0) return;
        var jobs=jdbc.query("""
            SELECT a.*,m.content,m.type FROM ai_run a JOIN message m ON a.question_message_id=m.message_id
            WHERE a.state='QUEUED' AND NOT EXISTS (
               SELECT 1 FROM ai_run b WHERE b.session_id=a.session_id AND
               (b.state='RUNNING' OR (b.state='QUEUED' AND
                 (b.created_at,b.question_message_id)<(a.created_at,a.question_message_id))))
            ORDER BY a.created_at,a.question_message_id LIMIT 4
            """,(r,i)->new Job(r.getLong("question_message_id"),r.getLong("session_id"),r.getLong("user_id"),
                r.getObject("image_message_id",Long.class),r.getInt("attempt"),
                prompt(r.getInt("type"),r.getString("content"))));
        for (var job:jobs) {
            if (!available.tryAcquire()) break;
            workers.execute(()->{
                try {
                    if (jdbc.update("""
                            UPDATE ai_run SET state='RUNNING',lease_until=NOW()+INTERVAL 180 SECOND
                            WHERE question_message_id=? AND attempt=? AND state='QUEUED'
                            """,job.id,job.attempt)==1) run(job);
                } catch (Exception e) {
                    log.warn("AI 任务失败 run={} cause={}",job.id,e.getClass().getSimpleName());
                    fail(job, e instanceof IllegalArgumentException ? "IMAGE_UNAVAILABLE" : "GENERATION_FAILED");
                } finally { available.release(); }
            });
        }
    }

    @Scheduled(fixedDelay=15000)
    public void expire() {
        jdbc.update("""
                UPDATE ai_run SET state='FAILED',error_code='TIMEOUT',lease_until=NULL
                WHERE state='RUNNING' AND lease_until<NOW()
                """);
    }

    static String prompt(int type,String content) {
        if (type!=1) return content;
        String caption=ImageMessageStorage.decode(1,content).getCaption();
        return caption==null || caption.isBlank() ? "请描述这张图片，并提取图中的关键信息。" : caption;
    }

    private AiGeneration request(Job job) throws Exception {
        boolean member=Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM user_session u JOIN `session` s ON s.session_id=u.session_id
                WHERE u.user_id=? AND u.session_id=? AND u.status=0 AND s.status=0 AND s.type=2)
                """,Boolean.class,job.user,job.session));
        if (!member) throw new IllegalStateException("会话不可用");
        ChatRequest input=new ChatRequest();
        input.setSessionId(job.session);
        input.setUserId(job.user);
        input.setPrompt(job.question);
        if (job.image!=null) {
            var ref=jdbc.queryForList("""
                SELECT content FROM message WHERE message_id=? AND session_id=? AND sender_id=?
                AND type=1 AND recalled_at IS NULL
                """,String.class,job.image,job.session,job.user);
            if (ref.isEmpty()) throw new IllegalArgumentException("原图已不可用");
            MessageRequest image=new MessageRequest();
            image.setSenderId(job.user);
            image.setSessionId(job.session);
            image.setBody(ImageMessageStorage.decode(1,ref.get(0)));
            try { input.setImage(images.read(image)); }
            catch(Exception e) { throw new IllegalArgumentException("原图已不可用",e); }
        }
        // Only committed pairs, so cancellations and failed tool runs cannot pollute memory.
        var history=jdbc.query("""
            SELECT q.type,q.content,r.content FROM ai_run a
              JOIN message q ON q.message_id=a.question_message_id JOIN message r ON r.message_id=a.answer_message_id
            WHERE a.session_id=? AND a.user_id=? AND a.state='DONE' AND q.recalled_at IS NULL AND r.recalled_at IS NULL
            ORDER BY a.created_at DESC,a.question_message_id DESC LIMIT 10
            """,(row,i)->new AiGeneration.Turn((row.getInt(1)==1?"[图片] ":"")+prompt(row.getInt(1),
                row.getString(2)),row.getString(3)),job.session,job.user);
        Collections.reverse(history);
        return new AiGeneration(job.id,job.attempt,input,history);
    }

    private void run(Job job) throws Exception {
        MessagingProtocol.user(job.user,job.event("ai.start"));
        AiGeneration gen=request(job);
        String grant=UUID.randomUUID().toString();
        redis.opsForValue().set("ai:grant:"+grant,gen.grant(),Duration.ofSeconds(60));
        StringBuilder answer=new StringBuilder();
        int part=0;
        boolean complete=false;
        if (Boolean.TRUE.equals(redis.hasKey(gen.cancelKey()))) return;
        try (var response=client.stream(grant,gen)) {
            if (response.status()!=200 || response.body()==null) throw new IllegalStateException("AI 服务不可用");
            try (var stream=new BufferedReader(new InputStreamReader(response.body().asInputStream(),StandardCharsets.UTF_8))) {
                for (String line;(line=stream.readLine())!=null;) {
                    if (!line.startsWith("data:")) continue;
                    var chunk=JSONUtil.parseObj(line.substring(5).strip());
                    if (Boolean.TRUE.equals(chunk.getBool("done"))) { complete=true; break; }
                    if (Boolean.TRUE.equals(chunk.getBool("error"))) break;
                    if (Boolean.TRUE.equals(redis.hasKey(gen.cancelKey()))) return;
                    String text=chunk.getStr("text");
                    if (text==null || text.isEmpty()) continue;
                    answer.append(text);
                    if (answer.length()>65535) break;
                    var frame=job.event("ai.delta");
                    frame.put("part",++part);
                    frame.put("text",text);
                    redis.opsForValue().set("ai:partial:"+job.id+":"+job.attempt,
                            JSONUtil.toJsonStr(Map.of("part",part,"text",answer.toString())),Duration.ofMinutes(10));
                    MessagingProtocol.user(job.user,frame);
                }
            }
        }
        if (!complete || answer.toString().isBlank()) throw new IllegalStateException("流式响应未完成");
        if (answer.toString().getBytes(StandardCharsets.UTF_8).length>65535) {
            fail(job,"ANSWER_TOO_LONG");
            return;
        }
        MessageRequest reply=new MessageRequest();
        reply.setMessageId(SnowflakeDynamicUtil.nextId());
        reply.setSessionType(2);
        reply.setProtocolVersion(2);
        reply.setSenderId(CommonConstant.AI_ID);
        reply.setReceiverId(job.user);
        reply.setSessionId(job.session);
        reply.setType(0);
        reply.setQuestionMessageId(job.id);
        reply.setAttempt(job.attempt);
        reply.setClientMessageId("ai_"+job.id);
        MessageBody body=new MessageBody();
        body.setContent(answer.toString());
        reply.setBody(body);
        kafka.send(CommonConstant.KAFKA_MESSAGE_TOPIC_STORE,String.valueOf(job.session),JSONUtil.toJsonStr(reply))
                .get(15,TimeUnit.SECONDS);
        // The journal atomically completes the run and writes the answer. A stale attempt cannot win.
    }

    private void fail(Job job,String code) {
        if (jdbc.update("""
                UPDATE ai_run SET state='FAILED',error_code=?,lease_until=NULL
                WHERE question_message_id=? AND attempt=? AND state='RUNNING'
                """,code,job.id,job.attempt)==1) {
            var frame=job.event("ai.error");
            frame.put("code",code);
            MessagingProtocol.user(job.user,frame);
        }
    }
}
